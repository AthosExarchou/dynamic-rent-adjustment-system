package gr.hua.dit.dras.services.application;

/* imports */
import gr.hua.dit.dras.dto.ListingCreateDTO;
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.validation.ProfileValidation;
import gr.hua.dit.dras.repositories.*;
import gr.hua.dit.dras.services.domain.ImageStorageService;
import gr.hua.dit.dras.services.domain.ListingImagePolicy;
import gr.hua.dit.dras.services.domain.ListingService;
import gr.hua.dit.dras.services.domain.OwnerService;
import gr.hua.dit.dras.services.domain.TenantService;
import gr.hua.dit.dras.services.domain.UserService;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Application service responsible for orchestrating listing-related workflows.
 *
 * This service coordinates interactions between Listing, Owner, Tenant,
 * and User domain services to execute use cases such as:
 *
 * - Creating and deleting listings
 * - Assigning owners and tenants
 * - Approving or rejecting tenant applications
 * - Managing listing approval workflows
 *
 * The service operates at the application layer and does not contain
 * core domain business logic. Domain rules are delegated to the
 * corresponding domain services.
 *
 * Email notifications may be triggered as side effects, but failures
 * in notification delivery do not affect the main business transaction.
 */
@Service
@Transactional
public class ListingApplicationService {

    private final ListingService listingService;
    private final OwnerService ownerService;
    private final TenantService tenantService;
    private final UserService userService;
    private final EmailService emailService;
    private final ListingApplicationRepository listingApplicationRepository;
    private final ListingImagePolicy imagePolicy;
    private final ImageStorageService imageStorageService;

    public ListingApplicationService(
            ListingService listingService,
            OwnerService ownerService,
            TenantService tenantService,
            UserService userService,
            EmailService emailService,
            ListingApplicationRepository listingApplicationRepository,
            ListingImagePolicy imagePolicy,
            ImageStorageService imageStorageService
    ) {
        this.listingService = listingService;
        this.ownerService = ownerService;
        this.tenantService = tenantService;
        this.userService = userService;
        this.emailService = emailService;
        this.listingApplicationRepository = listingApplicationRepository;
        this.imagePolicy = imagePolicy;
        this.imageStorageService = imageStorageService;
    }

    /* Security / Helper methods */

    private User requireUser() {
        return userService.getCurrentUserOptional()
                .orElseThrow(() ->
                        new IllegalStateException("Authentication required"));
    }

    private Listing requireListing(Integer id) {
        return listingService.getListing(id);
    }

    private void validateModificationRights(Listing listing, User user) {
        listingService.validateListingModificationRights(listing, user);
    }

    /**
     * Rejects a request based on a listing that another user changed after the client loaded it.
     * A null version skips the check.
     */
    private void requireCurrentVersion(Listing listing, Integer loadedVersion) {
        int currentVersion = listing.getVersion() != null ? listing.getVersion() : 0;
        if (loadedVersion != null && loadedVersion != currentVersion) {
            throw new OptimisticLockingFailureException(
                    "This listing was modified by another user. Reload the page and try again.");
        }
    }

    private void trySendEmail(Runnable emailAction) {
        try {
            emailAction.run();
        } catch (Exception ignored) {
            // email failure does not break business flow
        }
    }

    @Transactional(readOnly = true)
    public List<Listing> getOwnerListingsForCurrentUser(ListingFilterDTO filter) {
        try {
            Owner owner = ownerService.getOwner(null);
            return listingService.filterOwnerListings(owner, filter);
        } catch (IllegalStateException e) {
            return java.util.Collections.emptyList();
        }
    }

    /* Create Listing*/
    public void createListing(
            Listing listing,
            String firstName,
            String lastName,
            String phoneNumber
    ) {
        User user = requireUser();

        if (user.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName()))) {
            throw new AccessDeniedException("Administrators are not permitted to create listings.");
        }

        Owner owner;
        if (!userService.isUserOwner()) {

            if (Stream.of(firstName, lastName, phoneNumber)
                    .anyMatch(v -> v == null || v.isBlank())) {
                throw new IllegalStateException(
                        "First name, last name, and phone number are required for new owner.");
            }

            if (!ProfileValidation.isValidPhoneOrBlank(phoneNumber)) {
                throw new IllegalStateException("Invalid phone number format.");
            }

            owner = ownerService.createOwnerForCurrentUser(
                    firstName.trim(),
                    lastName.trim(),
                    phoneNumber.trim()
            );

            if (owner == null) {
                throw new IllegalStateException(
                        "Your OWNER role has been revoked by the Administrator.");
            }

        } else {
            /* Ownership always comes from the authenticated user. */
            owner = ownerService.getOwner(null);
            if (owner == null) {
                throw new IllegalStateException("Owner not found.");
            }
        }

        /* Initializes listing state */
        listing.setStatus(ListingStatus.PENDING);
        listing.setTenant(null);
        listing.setExternal(false);

        listingService.saveListing(listing);
        ownerService.assignOwnerToListing(listing.getId(), owner);

        Owner finalOwner = owner;
        trySendEmail(() ->
                emailService.sendEmailNotification(
                        finalOwner.getUser().getEmail(),
                        finalOwner.getFirstName() + " " + finalOwner.getLastName(),
                        listing,
                        "ownerCreated"
                )
        );
    }

    /**
     * Updates a listing from the submitted form.
     *
     * @param newImages paths of the files stored for this request. Paths in the form
     *                  itself come from the client and are only used to keep photos.
     */
    public Listing editListing(Integer listingId, ListingCreateDTO dto, List<String> newImages) {
        User user = requireUser();
        Listing listing = requireListing(listingId);

        validateModificationRights(listing, user);

        /* External listings are read-only for every role. Only the import updates them. */
        if (listing.isExternal()) {
            throw new IllegalStateException(
                    "This listing is imported from an external source and cannot be edited."
            );
        }

        requireCurrentVersion(listing, dto.getVersion());

        List<String> previousImages = listing.getImages() == null
                ? List.of()
                : new ArrayList<>(listing.getImages());

        boolean wasRejected = listing.getStatus() == ListingStatus.REJECTED;
        boolean wasApproved = listing.getStatus() == ListingStatus.APPROVED;
        boolean wasDisabled = listing.getStatus() == ListingStatus.DISABLED;
        boolean isAdmin = user.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName()));

        listing.setTitle(dto.getTitle());
        listing.setSubtitle(dto.getSubtitle());
        listing.setDescription(dto.getDescription());
        listing.setPrice(dto.getPrice());
        listing.setPricePerM2(dto.getPricePerM2());
        listing.setAddress(dto.getAddress());
        listing.setPropertyType(dto.getPropertyType());
        listing.setRentalDuration(dto.getRentalDuration());
        listing.setYearBuilt(dto.getYearBuilt());
        listing.setSizeM2(dto.getSizeM2());
        listing.setFloor(dto.getFloor());
        listing.setBedrooms(dto.getBedrooms());
        listing.setBathrooms(dto.getBathrooms());
        if (dto.getImages() != null) {
            /* Drop paths that are not already on this listing. */
            List<String> images = new ArrayList<>(imagePolicy.filterImages(dto.getImages()));
            images.retainAll(previousImages);
            images.addAll(newImages);
            listing.setImages(images);
        }

        /*
         * Reset status to PENDING for admin review if an owner edits an APPROVED, REJECTED or DISABLED listing.
         * Enabling a DISABLED listing publishes it directly, so its edits need review too.
         */
        if (!isAdmin && (wasRejected || wasApproved || wasDisabled)) {
            listing.setStatus(ListingStatus.PENDING);
            if (wasRejected) {
                listing.setRejectionReason(null);
            }
        }

        Listing updated = listingService.updateListing(listing);

        List<String> currentImages = updated.getImages() == null
                ? List.of()
                : updated.getImages();
        List<String> removedImages = previousImages.stream()
                .filter(image -> !currentImages.contains(image))
                .toList();
        deleteImagesAfterCommit(removedImages);

        if (wasRejected && !isAdmin) {
            notifyAdminsOfResubmittedListing(updated);
        }

        return updated;
    }

    private void deleteImagesAfterCommit(List<String> images) {
        if (images == null || images.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    imageStorageService.deleteImages(images);
                }
            });
        } else {
            imageStorageService.deleteImages(images);
        }
    }

    private void notifyAdminsOfResubmittedListing(Listing listing) {
        List<User> admins = userService.getAdminUsers();
        if (admins == null || admins.isEmpty()) {
            trySendEmail(() -> emailService.sendEmailNotification(
                    "admin@gmail.com",
                    "Administrator",
                    listing,
                    "listingResubmittedAdmin"
            ));
            return;
        }

        for (User admin : admins) {
            if (admin.getEmail() != null && !admin.getEmail().isBlank()) {
                String adminName = admin.getUsername() != null ? admin.getUsername() : "Administrator";
                trySendEmail(() -> emailService.sendEmailNotification(
                        admin.getEmail(),
                        adminName,
                        listing,
                        "listingResubmittedAdmin"
                ));
            }
        }
    }

    /* Delete Listing */
    public void deleteListing(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);

        listingService.validateListingDeletionRights(listing, user); // rejects rented listings

        String ownerEmail = listing.getOwner().getUser().getEmail();

        trySendEmail(() ->
                emailService.sendListingDeletionEmail(ownerEmail, listing)
        );

        /* Clean up application records */
        listingApplicationRepository.deleteByListingId(listingId);

        /* Delegates deletion to domain service */
        listingService.deleteListing(listingId);
    }

    /* Approval Workflows */

    /**
     * @param version the version the admin reviewed, so an edit made since then is not published unseen
     */
    public void approveListing(Integer listingId, Integer version) {

        Listing listing = requireListing(listingId);
        requireCurrentVersion(listing, version);
        listingService.approveListing(listingId);

        Owner owner = listing.getOwner();
        if (owner != null && owner.getUser() != null) {
            trySendEmail(() ->
                    emailService.sendEmailNotification(
                            owner.getUser().getEmail(),
                            owner.getFirstName() + " " + owner.getLastName(),
                            listing,
                            "adminApproved"
                    )
            );
        }
    }

    public void rejectListing(Integer listingId, String reason) {

        if (reason == null || reason.trim().isBlank()) {
            throw new IllegalArgumentException("Rejection reason is required");
        }
        if (reason.trim().length() > 500) {
            throw new IllegalArgumentException("Rejection reason cannot exceed 500 characters");
        }

        Listing listing = listingService.rejectListing(listingId, reason.trim());

        Owner owner = listing.getOwner();
        if (owner != null && owner.getUser() != null) {
            trySendEmail(() ->
                    emailService.sendEmailNotification(
                            owner.getUser().getEmail(),
                            owner.getFirstName() + " " + owner.getLastName(),
                            listing,
                            "adminRejected"
                    )
            );
        }
    }

    public void rejectListing(Integer listingId) {
        rejectListing(listingId, "Listing does not meet publication criteria");
    }

    /* Disable / Enable Workflows */

    public void disableListing(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        validateModificationRights(listing, user);

        listingService.disableListing(listingId);
    }

    public void enableListing(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        validateModificationRights(listing, user);

        listingService.enableListing(listingId);
    }

    public void toggleListingStatus(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        validateModificationRights(listing, user);

        if (listing.getStatus() == ListingStatus.DISABLED) {
            listingService.enableListing(listingId);
        } else if (listing.getStatus() == ListingStatus.APPROVED) {
            listingService.disableListing(listingId);
        } else {
            throw new IllegalStateException("Only approved or disabled listings can have their status toggled.");
        }
    }

    /* Owner Assignment */

    public void assignOwner(Integer listingId, Integer ownerId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        validateModificationRights(listing, user);

        Owner owner = ownerService.getOwner(ownerId);
        ownerService.assignOwnerToListing(listingId, owner);
    }

    public void unassignOwner(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        validateModificationRights(listing, user);

        if (listing.getTenant() != null) {
            throw new IllegalStateException("Cannot unassign owner from a rented listing.");
        }

        ownerService.unassignOwnerFromListing(listingId);
    }

    /* Tenant Unassignment */
    public void unassignTenant(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);

        listingService.validateListingOwnership(listing, user); // validates permissions

        Tenant tenant = listing.getTenant();
        if (tenant == null) {
            throw new IllegalStateException("This listing has no tenant assigned.");
        }
        tenantService.unassignTenantFromListing(listingId, tenant.getId());

        /* Send Email */
        if (tenant.getUser() != null) {
            trySendEmail(() -> emailService.sendEmailNotification(
                    tenant.getUser().getEmail(),
                    tenant.getFirstName() + " " + tenant.getLastName(),
                    listing,
                    "rentalEndedByOwner"
            ));
        }
    }

    /* Application Workflows */

    @Transactional
    public void approveTenantApplication(Integer listingId, Integer tenantId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        Tenant tenant = tenantService.getTenant(tenantId);

        validateModificationRights(listing, user); // validates permissions

        if (listing.isExternal()) {
            throw new IllegalStateException(
                    "This listing is imported from an external source and cannot be rented through the platform."
            );
        }

        if (!listingApplicationRepository.existsByListingIdAndTenantId(listingId, tenantId)
                && !listing.getApplicants().contains(tenant)) {
            throw new IllegalStateException("This tenant did not apply for this listing.");
        }

        performTenantAssignment(listing, tenant);

        /* Send Email */
        User tenantUser = tenant.getUser();
        if (tenantUser != null) {
            trySendEmail(() -> emailService.sendEmailNotification(
                    tenantUser.getEmail(),
                    tenant.getFirstName() + " " + tenant.getLastName(),
                    listing,
                    "tenantApproval"
            ));
        }
    }

    private void performTenantAssignment(Listing listing, Tenant approvedTenant) {

        User tenantUser = approvedTenant.getUser();
        if (tenantUser == null || !AccountAccess.hasAccess(tenantUser)) {
            throw new IllegalStateException(AccountAccess.REVOKED_MESSAGE);
        }
        if (tenantUser.getRoles() == null
                || tenantUser.getRoles().stream().noneMatch(role -> "TENANT".equals(role.getName()))) {
            throw new IllegalStateException(
                    "Applicant's TENANT role was removed by an administrator.");
        }

        /* Execute Domain Behavior */
        List<Tenant> rejectedApplicants = listing.rentTo(approvedTenant);

        /* Process Rejections */
        for (Tenant applicant : rejectedApplicants) {

            /* Updates the Tenant's domain state and removes DB join records */
            applicant.processRejection(listing);

            /* Send Email */
            if (applicant.getUser() != null) {
                trySendEmail(() -> emailService.sendEmailNotification(
                        applicant.getUser().getEmail(),
                        applicant.getFirstName() + " " + applicant.getLastName(),
                        listing,
                        "listingRentedToSomeoneElse"
                ));
            }
        }
    }

    @Transactional
    public void rejectTenantApplication(Integer listingId, Integer tenantId) {

        User currentUser = requireUser();
        Listing listing = requireListing(listingId);
        Tenant tenant = tenantService.getTenant(tenantId);

        validateModificationRights(listing, currentUser); // validates permissions

        listingApplicationRepository.deleteByListingIdAndTenantId(listingId, tenantId);
        listingService.rejectApplicant(listing, tenant); // executes domain logic

        /* Send Email */
        if (tenant.getUser() != null) {
            trySendEmail(() -> emailService.sendEmailNotification(
                    tenant.getUser().getEmail(),
                    tenant.getFirstName() + " " + tenant.getLastName(),
                    listing,
                    "ownerRejectedApplication"
            ));
        }
    }

    /* Application View */
    @Transactional(readOnly = true)
    public Listing viewApplications(Integer listingId) {

        User user = requireUser();
        Listing listing = requireListing(listingId);
        listingService.validateListingOwnership(listing, user);
        return listing;
    }

    @Transactional(readOnly = true)
    public List<ListingApplication> getApplicationsForListing(Integer listingId) {
        User user = requireUser();
        Listing listing = requireListing(listingId);
        listingService.validateListingOwnership(listing, user);
        return listingApplicationRepository.findByListingIdOrderByAppliedAtDesc(listingId);
    }
}
