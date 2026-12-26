package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.repositories.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static gr.hua.dit.dras.model.enums.ListingStatus.APPROVED;

@Service
@Transactional
public class ListingService {

    /* Newest changes first, then id. */
    private static final Sort LISTING_ORDER = Sort.by(
            Sort.Order.desc("updatedAt"),
            Sort.Order.desc("id")
    );

    /* Largest page the API will serve. */
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 20;

    /* Sort fields a client may use. Anything else falls back to LISTING_ORDER. */
    private static final Set<String> SORTABLE_PROPERTIES = Set.of(
            "id", "title", "price", "bedrooms", "bathrooms", "floor", "yearBuilt",
            "propertyType", "status", "createdAt", "updatedAt"
    );

    private final ListingRepository listingRepository;
    private final OwnerService ownerService;
    private final TenantService tenantService;
    private final ImageStorageService imageStorageService;

    public ListingService(
            ListingRepository listingRepository,
            OwnerService ownerService,
            TenantService tenantService,
            ImageStorageService imageStorageService
    ) {
        this.listingRepository = listingRepository;
        this.ownerService = ownerService;
        this.tenantService = tenantService;
        this.imageStorageService = imageStorageService;
    }

    /**
     * Returns the public catalog. Only approved listings are exposed; pending and
     * rejected listings stay private to their owner and admins.
     */
    @Transactional(readOnly = true)
    public List<Listing> getListings() {
        return listingRepository.findAll(approvedListings(), LISTING_ORDER);
    }

    @Transactional(readOnly = true)
    public List<Listing> getLocalListings() {
        Specification<Listing> spec = approvedListings()
                .and((root, query, cb) -> cb.isFalse(root.get("external")));
        return listingRepository.findAll(spec, LISTING_ORDER);
    }

    private Specification<Listing> approvedListings() {
        return (root, query, cb) -> cb.equal(root.get("status"), APPROVED);
    }

    @Transactional(readOnly = true)
    public List<Listing> getListingsByOwner(Owner owner) {
        return listingRepository.findByOwner(owner);
    }

    @Transactional(readOnly = true)
    public Listing getListing(Integer listingId) {

        return listingRepository.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Listing with id " + listingId + " not found"
                ));
    }

    @Transactional
    public void saveListing(Listing listing) {
        /* Enforces required fields for external listings */
        if (listing.isExternal() && listing.getDateScraped() == null) {
            listing.setDateScraped(Instant.now());
        } else if (!listing.isExternal()) {
            listing.setDateScraped(null); // local listing
        }

        listingRepository.save(listing);
    }

    @Transactional
    public Listing updateListing(Listing listing) {
        return listingRepository.save(listing);
    }

    @Transactional
    public void deleteListing(Integer listingId) {

        Listing listing = getListing(listingId);

        /* External listings cannot be deleted manually */
        if (listing.isExternal()) {
            throw new IllegalStateException(
                    "External listings cannot be deleted manually. Use scheduled cleanup.");
        }

        /* Unassign tenant */
        Tenant tenant = listing.getTenant();
        if (tenant != null) {
            tenantService.unassignTenantFromListing(listingId, tenant.getId());
        }

        /* Unassign owner */
        Owner owner = listing.getOwner();
        if (owner != null) {
            if (owner.getListings() != null) {
                owner.getListings().remove(listing);
            }
            ownerService.unassignOwnerFromListing(listingId);
        }

        /* Remove favourite associations */
        listingRepository.deleteFavouritesByListingId(listingId);

        List<String> images = listing.getImages() == null
                ? List.of()
                : new ArrayList<>(listing.getImages());

        listingRepository.delete(listing);
        deleteImagesAfterCommit(images);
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

    @Transactional
    public void deleteAllListingsForOwner(Owner owner) {
        /* Create a copy of the list to prevent ConcurrentModificationException during deletion */
        List<Listing> listings = new ArrayList<>(owner.getListings());

        for (Listing listing : listings) {
            if (!listing.isExternal()) {
                deleteListing(listing.getId());
            }
        }
    }

    @Transactional(readOnly = true)
    public boolean isFirstListing(Owner owner) {

        /* Checks if the owner already has listings */
        List<Listing> listings = getListingsByOwner(owner);
        return listings.isEmpty(); // if no listings found, it's the first one
    }

    /**
     * Returns approved listings matching the filter for the public marketplace.
     */
    @Transactional(readOnly = true)
    public Page<Listing> filterListings(ListingFilterDTO filter, Pageable pageable) {
        Specification<Listing> spec = buildFilterSpecification(filter);
        spec = spec.and((root, query, cb) ->
                cb.equal(root.get("status"), APPROVED));
        return findAllPage(spec, pageable);
    }

    /**
     * Computes the market average price per square meter across all approved listings.
     * Uses the same area-weighted formula as the frontend, with a simple mean fallback.
     */
    @Transactional(readOnly = true)
    public Double getApprovedAveragePricePerM2() {
        ListingRepository.ApprovedPriceStats stats = listingRepository.findApprovedPriceStats();
        if (stats == null || stats.getListingCount() == null || stats.getListingCount() == 0) {
            return null;
        }

        double totalArea = stats.getTotalArea() == null ? 0 : stats.getTotalArea().doubleValue();
        double totalWeighted = stats.getTotalWeighted() == null ? 0 : stats.getTotalWeighted().doubleValue();
        double totalPrice = stats.getTotalPrice() == null ? 0 : stats.getTotalPrice().doubleValue();
        long count = stats.getListingCount();

        if (totalArea > 0) {
            return totalWeighted / totalArea;
        }
        return totalPrice / count;
    }

    /**
     * Returns listings owned by the given owner. The status comes from the filter so owners
     * can review approved, pending, rejected, disabled, and rented properties.
     */
    @Transactional(readOnly = true)
    public List<Listing> filterOwnerListings(Owner owner, ListingFilterDTO filter) {
        if (owner == null) {
            throw new IllegalArgumentException("Owner is required to filter listings.");
        }

        Specification<Listing> spec = buildFilterSpecification(filter);
        spec = spec.and((root, query, cb) -> cb.equal(root.get("owner"), owner));
        if (filter.getStatus() != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), filter.getStatus()));
        }
        return listingRepository.findAll(spec, LISTING_ORDER);
    }

    /**
     * Returns pending listings for admin review. The status is fixed here so a query
     * parameter cannot expose listings in other states.
     */
    @Transactional(readOnly = true)
    public List<Listing> filterPendingListings(ListingFilterDTO filter) {
        Specification<Listing> spec = buildFilterSpecification(filter);
        spec = spec.and((root, query, cb) ->
                cb.equal(root.get("status"), ListingStatus.PENDING));
        return listingRepository.findAll(spec, LISTING_ORDER);
    }

    /**
     * Runs a specification query as a page. The page number and size are clamped and the
     * sort is restricted to {@link #SORTABLE_PROPERTIES}.
     */
    private Page<Listing> findAllPage(Specification<Listing> spec, Pageable pageable) {
        Sort sort = sanitizeSort(pageable == null ? Sort.unsorted() : pageable.getSort());
        if (pageable == null || pageable.isUnpaged()) {
            return listingRepository.findAll(spec, PageRequest.of(0, MAX_PAGE_SIZE, sort));
        }
        int page = Math.max(0, pageable.getPageNumber());
        int requestedSize = pageable.getPageSize();
        int size = requestedSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(requestedSize, MAX_PAGE_SIZE);
        return listingRepository.findAll(spec, PageRequest.of(page, size, sort));
    }

    private Sort sanitizeSort(Sort requested) {
        if (requested == null || requested.isUnsorted()) {
            return LISTING_ORDER;
        }
        List<Sort.Order> allowed = requested.stream()
                .filter(order -> SORTABLE_PROPERTIES.contains(order.getProperty()))
                .collect(Collectors.toList());
        if (allowed.isEmpty()) {
            return LISTING_ORDER;
        }
        boolean hasId = allowed.stream().anyMatch(order -> "id".equals(order.getProperty()));
        if (!hasId) {
            allowed.add(Sort.Order.desc("id"));
        }
        return Sort.by(allowed);
    }

    private static final int MAX_SEARCH_TOKENS = 10;

    private Specification<Listing> applySearchTokens(Specification<Listing> spec, String value, boolean includeDescription) {
        String[] tokens = value.trim().toLowerCase().split("\\s+");
        int count = 0;
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (count >= MAX_SEARCH_TOKENS) {
                break;
            }
            String pattern = "%" + escapeLike(token) + "%";
            spec = spec.and((root, query, cb) -> {
                var titleLike = cb.like(cb.lower(root.get("title")), pattern, '\\');
                var subtitleLike = cb.and(cb.isNotNull(root.get("subtitle")), cb.like(cb.lower(root.get("subtitle")), pattern, '\\'));
                var addressLike = cb.and(cb.isNotNull(root.get("address")), cb.like(cb.lower(root.get("address")), pattern, '\\'));
                if (includeDescription) {
                    var descriptionLike = cb.and(cb.isNotNull(root.get("description")), cb.like(cb.lower(root.get("description")), pattern, '\\'));
                    return cb.or(titleLike, subtitleLike, addressLike, descriptionLike);
                }
                return cb.or(titleLike, subtitleLike, addressLike);
            });
            count++;
        }
        return spec;
    }

    private static String escapeLike(String token) {
        return token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * Builds the criteria shared by public listings, owner listings, and pending approvals.
     */
    private Specification<Listing> buildFilterSpecification(ListingFilterDTO filter) {
        /* Validates numeric and date ranges before building the query */
        validateRanges(filter);

        Specification<Listing> spec = Specification.allOf(); // starts with an empty specification

        /* Exact listing id, used by the admin approval and owner listing searches */
        if (filter.getId() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.equal(root.get("id"), filter.getId()));
        }

        /* Keyword search matching title, subtitle, address, or description */
        if (hasText(filter.getSearch())) {
            spec = applySearchTokens(spec, filter.getSearch(), true);
        } else if (hasText(filter.getTitle())) {
            /* Case-insensitive partial match on title, subtitle, or address */
            spec = applySearchTokens(spec, filter.getTitle(), false);
        }

        /* Price range filters */
        if (filter.getMinPrice() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get("price"),
                            filter.getMinPrice()));
        }

        if (filter.getMaxPrice() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get("price"),
                            filter.getMaxPrice()));
        }

        /* Exact match filters */
        if (filter.getType() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.equal(root.get("propertyType"), filter.getType()));
        }

        /* Case-insensitive partial match on address (municipality) */
        if (hasText(filter.getMunicipality())) {
            String term = "%" + escapeLike(filter.getMunicipality().trim().toLowerCase()) + "%";
            spec = spec.and((root, query, cb) ->
                    cb.like(cb.lower(root.get("address")), term, '\\'));
        }

        /* Case-insensitive partial match on district (address or subtitle) */
        if (hasText(filter.getDistrict())) {
            String term = "%" + escapeLike(filter.getDistrict().trim().toLowerCase()) + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("address")), term, '\\'),
                    cb.and(cb.isNotNull(root.get("subtitle")), cb.like(cb.lower(root.get("subtitle")), term, '\\'))
            ));
        }

        /* Bedroom range filters */
        if (filter.getMinBedrooms() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get("bedrooms"),
                            filter.getMinBedrooms()));
        }

        if (filter.getMaxBedrooms() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get("bedrooms"),
                            filter.getMaxBedrooms()));
        }

        /* Bathroom range filters */
        if (filter.getMinBathrooms() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get("bathrooms"),
                            filter.getMinBathrooms()));
        }

        if (filter.getMaxBathrooms() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get("bathrooms"),
                            filter.getMaxBathrooms()));
        }

        /* Year built range filters */
        if (filter.getMinYear() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get("yearBuilt"),
                            filter.getMinYear()));
        }

        if (filter.getMaxYear() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get("yearBuilt"),
                            filter.getMaxYear()));
        }

        /* Last updated date range filters */
        if (filter.getUpdatedAfter() != null) {
            Instant from = filter.getUpdatedAfter()
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant();
            spec = spec.and((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get("updatedAt"), from));
        }

        if (filter.getUpdatedBefore() != null) {
            Instant to = filter.getUpdatedBefore()
                    .plusDays(1)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant();
            spec = spec.and((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get("updatedAt"), to));
        }

        /* Filter by origin (externally scraped vs directly posted) */
        if (filter.getExternalOnly() != null) {
            spec = spec.and((root, query, cb) ->
                    cb.equal(root.get("external"), filter.getExternalOnly()));
        }

        return spec;
    }

    /**
     * Returns true if the string is non-null and contains non-whitespace text.
     */
    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Validates that provided numeric and date ranges are logically correct and adhere to listing constraints.
     * Throws IllegalArgumentException if a range or constraint is violated.
     */
    private void validateRanges(ListingFilterDTO filter) {
        LocalDate today = LocalDate.now();
        int maxYear = Year.now().getValue() + 5;

        // Price constraints
        if (filter.getMinPrice() != null && (filter.getMinPrice() < 0 || filter.getMinPrice() > 20000)) {
            throw new IllegalArgumentException("Minimum price must be between 0 and 20000.");
        }
        if (filter.getMaxPrice() != null && (filter.getMaxPrice() < 0 || filter.getMaxPrice() > 20000)) {
            throw new IllegalArgumentException("Maximum price must be between 0 and 20000.");
        }
        if (filter.getMinPrice() != null &&
                filter.getMaxPrice() != null &&
                filter.getMinPrice() > filter.getMaxPrice()) {
            throw new IllegalArgumentException("Invalid price range.");
        }

        // Bedroom constraints
        if (filter.getMinBedrooms() != null && (filter.getMinBedrooms() < 0 || filter.getMinBedrooms() > 10)) {
            throw new IllegalArgumentException("Bedrooms must be between 0 and 10.");
        }
        if (filter.getMaxBedrooms() != null && (filter.getMaxBedrooms() < 0 || filter.getMaxBedrooms() > 10)) {
            throw new IllegalArgumentException("Bedrooms must be between 0 and 10.");
        }
        if (filter.getMinBedrooms() != null &&
                filter.getMaxBedrooms() != null &&
                filter.getMinBedrooms() > filter.getMaxBedrooms()) {
            throw new IllegalArgumentException("Invalid bedroom range.");
        }

        // Bathroom constraints (0 - 5)
        if (filter.getMinBathrooms() != null && (filter.getMinBathrooms() < 0 || filter.getMinBathrooms() > 5)) {
            throw new IllegalArgumentException("Bathrooms must be between 0 and 5.");
        }
        if (filter.getMaxBathrooms() != null && (filter.getMaxBathrooms() < 0 || filter.getMaxBathrooms() > 5)) {
            throw new IllegalArgumentException("Bathrooms must be between 0 and 5.");
        }
        if (filter.getMinBathrooms() != null &&
                filter.getMaxBathrooms() != null &&
                filter.getMinBathrooms() > filter.getMaxBathrooms()) {
            throw new IllegalArgumentException("Invalid bathroom range.");
        }

        // Year built constraints (1800 - currentYear + 5)
        if (filter.getMinYear() != null && (filter.getMinYear() < 1800 || filter.getMinYear() > maxYear)) {
            throw new IllegalArgumentException("Year built must be between 1800 and " + maxYear + ".");
        }
        if (filter.getMaxYear() != null && (filter.getMaxYear() < 1800 || filter.getMaxYear() > maxYear)) {
            throw new IllegalArgumentException("Year built must be between 1800 and " + maxYear + ".");
        }
        if (filter.getMinYear() != null &&
                filter.getMaxYear() != null &&
                filter.getMinYear() > filter.getMaxYear()) {
            throw new IllegalArgumentException("Invalid year built range.");
        }

        // Date constraints (cannot be in future, and updatedAfter must be before updatedBefore)
        if (filter.getUpdatedAfter() != null && filter.getUpdatedAfter().isAfter(today)) {
            throw new IllegalArgumentException("Updated After date cannot be in the future.");
        }
        if (filter.getUpdatedBefore() != null && filter.getUpdatedBefore().isAfter(today)) {
            throw new IllegalArgumentException("Updated Before date cannot be in the future.");
        }
        if (filter.getUpdatedAfter() != null &&
                filter.getUpdatedBefore() != null &&
                !filter.getUpdatedAfter().isBefore(filter.getUpdatedBefore())) {
            throw new IllegalArgumentException("Invalid date range: Updated After must be earlier than Updated Before.");
        }
    }

    @Transactional
    public void approveListing(Integer listingId) {

        Listing listing = getListing(listingId);
        listing.approve();

        listingRepository.save(listing);
    }

    @Transactional
    public Listing rejectListing(Integer listingId, String reason) {

        Listing listing = getListing(listingId);
        listing.reject(reason);

        return listingRepository.save(listing);
    }

    @Transactional
    public Listing rejectListing(Integer listingId) {
        return rejectListing(listingId, "Listing does not meet publication criteria");
    }

    @Transactional
    public void disableListing(Integer listingId) {

        Listing listing = getListing(listingId);

        /* Enabling always restores APPROVED, so a listing that was never approved must not be disabled. */
        if (!listing.isApproved()) {
            throw new IllegalStateException("Only approved listings can be disabled");
        }
        listing.disable();

        listingRepository.save(listing);
    }

    @Transactional
    public void enableListing(Integer listingId) {

        Listing listing = getListing(listingId);
        listing.enable();

        listingRepository.save(listing);
    }

    public void validateListingOwnership(Listing listing, User currentUser) {

        if (currentUser == null) {
            throw new AccessDeniedException("Unauthenticated");
        }

        Set<String> roleNames = currentUser.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toSet());

        if (roleNames.contains("ADMIN")) {
            return; // admins bypass all checks
        }

        if (!roleNames.contains("OWNER")) {
            throw new AccessDeniedException("Not an owner");
        }

        Owner owner = listing.getOwner();
        if (owner == null || owner.getUser() == null ||
                !owner.getUser().getId().equals(currentUser.getId())) {
            throw new AccessDeniedException("Not owner of this listing");
        }
    }

    public void validateListingModificationRights(Listing listing, User currentUser) {

        validateListingOwnership(listing, currentUser);

        /* Prevents modification if listing is rented */
        if (listing.isRented()) {
            throw new IllegalStateException("Cannot modify a rented listing");
        }
    }

    /**
     * Checks that the user may delete the listing. The tenant of a rented listing must be unassigned first.
     */
    public void validateListingDeletionRights(Listing listing, User currentUser) {

        validateListingOwnership(listing, currentUser);

        if (listing.isRented()) {
            throw new IllegalStateException("You cannot delete the listing " + describe(listing)
                    + " while it is rented. Unassign its tenant from the listing's Applications page first.");
        }
    }

    /**
     * Prevents users from deleting their own account while any of their listings is rented.
     * The message names every rented listing, so the owner knows which tenants to unassign.
     */
    @Transactional(readOnly = true)
    public void validateNoRentedListings(User user) {

        if (user.getOwner() == null) {
            return;
        }

        String rentedListings = getListingsByOwner(user.getOwner()).stream()
                .filter(Listing::isRented)
                .sorted(Comparator.comparing(Listing::getId))
                .map(this::describe)
                .collect(Collectors.joining(", "));
        if (rentedListings.isEmpty()) {
            return;
        }

        /* Only users with the OWNER role can unassign a tenant */
        boolean canUnassignTenant = user.getRoles().stream()
                .anyMatch(role -> "OWNER".equals(role.getName()));
        String nextStep = canUnassignTenant
                ? "Unassign the tenant from each listing's Applications page first."
                : "Your OWNER role has been revoked, so contact an administrator.";

        throw new IllegalStateException("You cannot delete your account while you have rented listings: "
                + rentedListings + ". " + nextStep);
    }

    /* Titles are not unique, so the id is included. */
    private String describe(Listing listing) {
        return "\"" + listing.getTitle() + "\" (ID " + listing.getId() + ")";
    }

    @Transactional
    public void rejectApplicant(Listing listing, Tenant tenant) {
        if (!listing.getApplicants().contains(tenant)) {
            throw new IllegalStateException("Tenant did not apply for this listing");
        }

        listing.removeApplicant(tenant);

        /* Makes sure this tenant was not assigned as the renter */
        if (listing.getTenant() != null && listing.getTenant().equals(tenant)) {
            listing.setTenant(null);
            listing.setStatus(APPROVED); // listing becomes available again
        }

        listingRepository.save(listing);
    }

}
