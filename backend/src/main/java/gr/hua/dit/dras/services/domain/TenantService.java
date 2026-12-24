package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.enums.RentalStatus;
import gr.hua.dit.dras.model.validation.ProfileValidation;
import gr.hua.dit.dras.repositories.TenantRepository;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.ListingApplicationRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import static gr.hua.dit.dras.model.enums.ListingStatus.APPROVED;

@Service
@Transactional
public class TenantService {

    private static final String EXTERNAL_LISTING_RENTAL_ERROR =
            "This listing is imported from an external source and cannot be rented through the platform.";

    private final TenantRepository tenantRepository;
    private final ListingRepository listingRepository;
    private final ListingApplicationRepository listingApplicationRepository;
    private final UserService userService;
    private final RoleRepository roleRepository;
    private final ListingImagePolicy imagePolicy;

    public TenantService(
            TenantRepository tenantRepository,
            ListingRepository listingRepository,
            ListingApplicationRepository listingApplicationRepository,
            UserService userService,
            RoleRepository roleRepository,
            ListingImagePolicy imagePolicy
    ) {
        this.tenantRepository = tenantRepository;
        this.listingRepository = listingRepository;
        this.listingApplicationRepository = listingApplicationRepository;
        this.userService = userService;
        this.roleRepository = roleRepository;
        this.imagePolicy = imagePolicy;
    }

    @Transactional(readOnly = true)
    public List<Tenant> getTenants() {
        return tenantRepository.findAll();
    }

    @Transactional(readOnly = true)
    public Optional<Tenant> findTenantByUserId(Integer userId) {
        return tenantRepository.findByUserId(userId);
    }

    @Transactional
    public void saveTenant(Tenant tenant) {
        tenantRepository.save(tenant);
    }

    @Transactional(readOnly = true)
    public Tenant getTenant(Integer tenantId) {

        if (tenantId != null) {
            return tenantRepository.findById(tenantId)
                    .orElseThrow(() ->
                            new IllegalStateException("Tenant not found with id: " + tenantId)
                    );
        }

        Integer currentUserId = userService.getCurrentUserId();

        return tenantRepository.findByUserId(currentUserId)
                .orElseThrow(() ->
                        new IllegalStateException("Tenant profile not found for current user")
                );
    }

    @Transactional
    public Tenant createTenantForUser(
            Integer userId,
            String firstName,
            String lastName,
            String phoneNumber
    ) {

        User user = userService.getUser(userId); // fetches user by ID

        Optional<Tenant> existingTenant = tenantRepository.findByUserId(userId);
        if (existingTenant.isPresent()) {
            boolean hasTenantRole = user.getRoles().stream()
                    .anyMatch(role -> "TENANT".equals(role.getName()));
            if (!hasTenantRole) {
                throw new IllegalStateException(
                        "Your TENANT role was removed by an administrator. Contact an administrator to restore it."
                );
            }
            throw new IllegalStateException(
                    "User already has a Tenant profile"
            );
        }

        Tenant tenant = new Tenant();
        Owner owner = user.getOwner();
        tenant.setFirstName(ProfileValidation.isBlank(firstName) && owner != null ? owner.getFirstName() : firstName);
        tenant.setLastName(ProfileValidation.isBlank(lastName) && owner != null ? owner.getLastName() : lastName);
        tenant.setPhoneNumber(ProfileValidation.isBlank(phoneNumber) && owner != null ? owner.getPhoneNumber() : phoneNumber);
        tenant.setRentalStatus(RentalStatus.APPLIED);
        tenant.setUser(user); // associates tenant with the user

        Tenant savedTenant = tenantRepository.save(tenant);

        assignTenantRole(user); // assigns role 'TENANT'

        return savedTenant;
    }

    @Transactional
    public void createTenantForCurrentUser(
            String firstName,
            String lastName,
            String phoneNumber
    ) {
        Integer userId = userService.getCurrentUserId();
        createTenantForUser(userId, firstName, lastName, phoneNumber);
    }

    @Transactional(readOnly = true)
    public Integer getTenantIdForCurrentUser() {

        Integer userId = userService.getCurrentUserId();

        return tenantRepository.findByUserId(userId)
                .map(Tenant::getId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Tenant profile not found for current user"
                        )
                );
    }

    @Transactional(readOnly = true)
    public boolean isUserTenant() {

        Integer userId = userService.getCurrentUserId();
        User user = userService.getUser(userId); // fetches user by ID

        return user.getRoles().stream()
                .anyMatch(role -> "TENANT".equals(role.getName()));
    }

    @Transactional
    public boolean submitApplication(Integer listingId) {
        return submitApplication(listingId, null);
    }

    @Transactional
    public boolean submitApplication(Integer listingId, String notes) {

        Integer userId = userService.getCurrentUserId();

        Tenant tenant = tenantRepository.findByUserId(userId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Current user is not a tenant"
                        )
                );

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Listing not found"
                        )
                );

        if (listing.isExternal()) {
            throw new IllegalStateException(EXTERNAL_LISTING_RENTAL_ERROR);
        }

        if (listingApplicationRepository.existsByListingIdAndTenantId(listingId, tenant.getId()) || listing.getApplicants().contains(tenant)) {
            return true; // already applied
        }

        if (tenant.getListing() != null) {
            throw new IllegalStateException(
                    "Tenant is already renting a listing"
            );
        }

        if (notes != null && notes.trim().length() > 500) {
            throw new IllegalArgumentException("Rental notes cannot exceed 500 characters");
        }

        tenant.setRentalStatus(RentalStatus.APPLIED);

        ListingApplication application = tenant.applyToListing(listing, notes);

        if (application != null) {
            listingApplicationRepository.save(application);
        }

        /* Ensures persistence */
        tenantRepository.save(tenant);
        listingRepository.save(listing);

        return false;
    }

    /* Assigns role 'TENANT' if renting for the first time */
    private void assignTenantRole(User user) {

        Role tenantRole = roleRepository.findByName("TENANT")
                .orElseThrow(() ->
                        new IllegalStateException(
                                "TENANT role not found"
                        )
                );

        if (!user.getRoles().contains(tenantRole)) {
            user.getRoles().add(tenantRole);
            userService.updateUser(user);
            userService.refreshAuthenticationRoles(user);
        }
    }

    @Transactional
    public void unassignTenantFromListing(Integer listingId, Integer tenantId) {

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Listing not found"));
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Tenant not found"));

        if (!tenant.equals(listing.getTenant())) {
            throw new IllegalStateException("Tenant not assigned to this listing");
        }

        listing.setTenant(null); // unlinks tenant from listing
        listing.setStatus(APPROVED);
        tenant.setListing(null);
        tenant.setRentalStatus(RentalStatus.CANCELED);

        tenantRepository.save(tenant);
        listingRepository.save(listing);
    }

    public void validateRentalApplicationRights(User user, Listing listing) {
        if (user == null)
            throw new AccessDeniedException("Unauthenticated");

        if (userService.currentUserHasRole("ADMIN"))
            throw new AccessDeniedException("Admins cannot rent listings");

        if (listing.isExternal())
            throw new IllegalStateException(EXTERNAL_LISTING_RENTAL_ERROR);

        if (listing.isRented())
            throw new IllegalStateException("Listing already rented");

        if (!listing.isApproved())
            throw new IllegalStateException("Listing not available for rental");

        if (listing.getOwner() != null &&
                listing.getOwner().getUser().getId().equals(user.getId()))
            throw new AccessDeniedException("Owners cannot rent their own listings");
    }

    @Transactional
    public void prepareTenantForDeletion(Tenant tenant) {

        /* If actively renting, unassign them */
        if (tenant.getListing() != null) {
            unassignTenantFromListing(tenant.getListing().getId(), tenant.getId());
        }

        /* Clear pending applications */
        List<Listing> appliedListings = new ArrayList<>(tenant.getAppliedListings());
        for (Listing listing : appliedListings) {
            listing.getApplicants().remove(tenant);
            listingRepository.save(listing);
        }
        if (tenant.getId() != null) {
            listingApplicationRepository.deleteByTenantId(tenant.getId());
        }
        tenant.getApplications().clear();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTenantApplicationsInfo() {
        if (!userService.currentUserHasRole("TENANT")) {
            throw new AccessDeniedException("Tenant access has been revoked.");
        }
        Integer currentUserId = userService.getCurrentUserId();
        Optional<Tenant> tenantOpt = tenantRepository.findByUserId(currentUserId);
        Map<String, Object> response = new HashMap<>();
        if (tenantOpt.isEmpty()) {
            response.put("appliedListingIds", Collections.emptyList());
            response.put("rentingListingId", null);
            response.put("rentingListing", null);
            response.put("applications", Collections.emptyList());
            response.put("rentalStatus", "NONE");
            return response;
        }
        Tenant tenant = tenantOpt.get();
        Listing rentedListing = tenant.getListing();
        Integer rentingListingId = rentedListing != null ? rentedListing.getId() : null;
        List<ListingApplication> tenantApplications = tenant.getId() != null
                ? listingApplicationRepository.findByTenantId(tenant.getId())
                : null;

        List<Integer> appliedListingIds = (tenantApplications != null && !tenantApplications.isEmpty())
                ? tenantApplications.stream().map(app -> app.getListing().getId()).collect(Collectors.toList())
                : tenant.getAppliedListings().stream().map(Listing::getId).collect(Collectors.toList());

        List<Map<String, Object>> applications = (tenantApplications != null && !tenantApplications.isEmpty())
                ? tenantApplications.stream()
                    .filter(app -> app.getListing() != null)
                    .filter(app -> !Objects.equals(app.getListing().getId(), rentingListingId))
                    .sorted(Comparator.comparing(
                            ListingApplication::getAppliedAt,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .map(this::toApplicationSummary)
                    .collect(Collectors.toList())
                : tenant.getAppliedListings().stream()
                    .filter(listing -> listing != null && !Objects.equals(listing.getId(), rentingListingId))
                    .map(this::toListingSummary)
                    .collect(Collectors.toList());

        response.put("appliedListingIds", appliedListingIds);
        response.put("rentingListingId", rentingListingId);
        response.put("rentingListing", rentedListing != null ? toListingSummary(rentedListing) : null);
        response.put("applications", applications);
        response.put("rentalStatus", tenant.getRentalStatus() != null ? tenant.getRentalStatus().name() : "NONE");
        return response;
    }

    private Map<String, Object> toApplicationSummary(ListingApplication application) {
        Map<String, Object> summary = toListingSummary(application.getListing());
        summary.put("applicationId", application.getId());
        summary.put("appliedAt", application.getAppliedAt());
        summary.put("notes", application.getNotes());
        return summary;
    }

    private Map<String, Object> toListingSummary(Listing listing) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("listingId", listing.getId());
        summary.put("title", listing.getTitle());
        summary.put("subtitle", listing.getSubtitle());
        summary.put("address", listing.getAddress());
        summary.put("price", listing.getPrice());
        summary.put("propertyType", listing.getPropertyType() != null ? listing.getPropertyType().name() : null);
        summary.put("sizeM2", listing.getSizeM2());
        summary.put("bedrooms", listing.getBedrooms());
        summary.put("bathrooms", listing.getBathrooms());
        summary.put("status", listing.getStatus() != null ? listing.getStatus().name() : null);
        summary.put("external", listing.isExternal());
        List<String> images = imagePolicy.forListing(listing);
        summary.put("image", images.isEmpty() ? null : images.get(0));
        return summary;
    }

}
