package gr.hua.dit.dras.controllers.listing;

/* imports */
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.dto.ListingCreateDTO;
import gr.hua.dit.dras.dto.ListingFilterPageResponse;
import gr.hua.dit.dras.dto.PriceSuggestionDTO;
import gr.hua.dit.dras.dto.PriceSuggestionRequestDTO;
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.services.domain.*;
import gr.hua.dit.dras.services.application.ListingApplicationService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("listings")
public class ListingController {

    private static final Logger log = LoggerFactory.getLogger(ListingController.class);
    private static final int MAX_IMAGES_PER_LISTING = 10;

    private final UserService userService;
    private final TenantService tenantService;
    private final ListingService listingService;
    private final OwnerService ownerService;
    private final ListingApplicationService listingApplicationService;
    private final PriceSuggestionService priceSuggestionService;
    private final ImageStorageService imageStorageService;
    private final ListingImagePolicy imagePolicy;
    private final ListingResponseMapper listingMapper;

    public ListingController(
            UserService userService,
            ListingService listingService,
            OwnerService ownerService,
            TenantService tenantService,
            ListingApplicationService listingApplicationService,
            PriceSuggestionService priceSuggestionService,
            ImageStorageService imageStorageService,
            ListingImagePolicy imagePolicy,
            ListingResponseMapper listingMapper
    ) {
        this.userService = userService;
        this.listingService = listingService;
        this.ownerService = ownerService;
        this.tenantService = tenantService;
        this.listingApplicationService = listingApplicationService;
        this.priceSuggestionService = priceSuggestionService;
        this.imageStorageService = imageStorageService;
        this.imagePolicy = imagePolicy;
        this.listingMapper = listingMapper;
    }

    /* Public listings */
    @GetMapping({"", "/"})
    public ResponseEntity<?> showListings() {
        List<Map<String, Object>> res = listingService.getListings().stream().map(this.listingMapper::map).collect(Collectors.toList());
        return ResponseEntity.ok(res);
    }

    @GetMapping("/local")
    public ResponseEntity<?> showLocalListings() {
        List<Map<String, Object>> res = listingService.getLocalListings().stream().map(this.listingMapper::map).collect(Collectors.toList());
        return ResponseEntity.ok(res);
    }

    /* Price suggestion based on ARIMA forecast and scraped real estate benchmarks */
    @GetMapping("/price-suggestion")
    public ResponseEntity<?> getPriceSuggestion(@Valid @ModelAttribute PriceSuggestionRequestDTO request, BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Validation failed",
                    "details", bindingResult.getAllErrors().stream().map(e -> e.getDefaultMessage()).toList()
            ));
        }
        PriceSuggestionDTO suggestion = priceSuggestionService.suggestPrice(request);
        return ResponseEntity.ok(suggestion);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> showListing(@PathVariable Integer id) {
        Listing l = listingService.getListing(id);
        if (l.getStatus() != ListingStatus.APPROVED && !canViewUnapproved(l)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(this.listingMapper.map(l));
    }

    /**
     * Non-approved listings are visible only to admins, the owner who created them,
     * and the tenant assigned to a rented listing.
     */
    private boolean canViewUnapproved(Listing listing) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return false;
        }
        if (auth.getAuthorities().stream().anyMatch(a -> "ADMIN".equals(a.getAuthority()))) {
            return true;
        }
        return userService.getCurrentUserOptional()
                .map(user -> isOwner(user, listing) || isAssignedTenant(user, listing))
                .orElse(false);
    }

    private boolean isOwner(User user, Listing listing) {
        return listing.getOwner() != null
                && listing.getOwner().getUser() != null
                && user.getId().equals(listing.getOwner().getUser().getId());
    }

    private boolean isAssignedTenant(User user, Listing listing) {
        return listing.getTenant() != null
                && listing.getTenant().getUser() != null
                && user.getId().equals(listing.getTenant().getUser().getId());
    }

    @GetMapping("/filter")
    public ResponseEntity<ListingFilterPageResponse<Map<String, Object>>> filterListings(
            @Valid @ModelAttribute ListingFilterDTO filter, Pageable pageable) {
        var page = listingService.filterListings(filter, pageable);
        Double avgPricePerM2 = null;
        try {
            avgPricePerM2 = listingService.getApprovedAveragePricePerM2();
        } catch (RuntimeException ex) {
            log.warn("Failed to compute approved listings average price per m2; returning listings without market average", ex);
        }
        return ResponseEntity.ok(ListingFilterPageResponse.from(page, this.listingMapper::map, avgPricePerM2));
    }

    /* Owner listings */
    @Secured("OWNER")
    @GetMapping("/mylisting")
    public ResponseEntity<?> myListings(@Valid @ModelAttribute ListingFilterDTO filter) {
        List<Listing> listings = listingApplicationService.getOwnerListingsForCurrentUser(filter);
        List<Map<String, Object>> res = listings.stream().map(this.listingMapper::map).collect(Collectors.toList());
        return ResponseEntity.ok(res);
    }

    /* Save new listing */
    @PreAuthorize("hasAuthority('USER') and !hasAuthority('ADMIN')")
    @PostMapping("/new")
    public ResponseEntity<?> saveListing(@Valid @ModelAttribute ListingCreateDTO listingDTO,
                              BindingResult bindingResult,
                              @RequestParam(value = "firstName", required = false) String firstName,
                              @RequestParam(value = "lastName", required = false) String lastName,
                              @RequestParam(value = "phoneNumber", required = false) String phoneNumber
    ) {
        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Validation failed",
                    "details", bindingResult.getAllErrors().stream().map(e -> e.getDefaultMessage()).toList()
            ));
        }

        Listing listing = new Listing();
        listing.setTitle(listingDTO.getTitle());
        listing.setSubtitle(listingDTO.getSubtitle());
        listing.setDescription(listingDTO.getDescription());
        listing.setPrice(listingDTO.getPrice());
        listing.setPricePerM2(listingDTO.getPricePerM2());
        listing.setAddress(listingDTO.getAddress());
        listing.setPropertyType(listingDTO.getPropertyType());
        listing.setRentalDuration(listingDTO.getRentalDuration());
        listing.setYearBuilt(listingDTO.getYearBuilt());
        listing.setSizeM2(listingDTO.getSizeM2());
        listing.setFloor(listingDTO.getFloor());
        listing.setBedrooms(listingDTO.getBedrooms());
        listing.setBathrooms(listingDTO.getBathrooms());

        List<String> combinedImages = new java.util.ArrayList<>();
        combinedImages.addAll(imagePolicy.filterImages(listingDTO.getImages()));

        int listingSlots = Math.max(0, MAX_IMAGES_PER_LISTING - combinedImages.size());
        List<String> newImages = List.of();
        if (listingDTO.getImageFiles() != null && !listingDTO.getImageFiles().isEmpty()) {
            newImages = imageStorageService.storeImages(
                    listingDTO.getImageFiles(), listingSlots);
            combinedImages.addAll(newImages);
        }
        if (combinedImages.size() > MAX_IMAGES_PER_LISTING) {
            combinedImages = new java.util.ArrayList<>(
                    combinedImages.subList(0, MAX_IMAGES_PER_LISTING));
        }
        listing.setImages(combinedImages);
        listingDTO.setImages(combinedImages);

        try {
            listingApplicationService.createListing(
                    listing, firstName, lastName, phoneNumber
            );
        } catch (RuntimeException e) {
            /* The transaction was rolled back, so no listing uses these files. */
            imageStorageService.deleteImages(newImages);
            throw e;
        }
        return ResponseEntity.ok().build();
    }

    /* Edit listing */
    @PreAuthorize("hasAnyAuthority('OWNER', 'ADMIN')")
    @PostMapping("/edit/{id}")
    public ResponseEntity<?> editListing(
            @PathVariable Integer id,
            @Valid @ModelAttribute ListingCreateDTO listingDTO,
            BindingResult bindingResult
    ) {
        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Validation failed",
                    "details", bindingResult.getAllErrors().stream().map(e -> e.getDefaultMessage()).toList()
            ));
        }

        List<String> combinedImages = new java.util.ArrayList<>();
        combinedImages.addAll(imagePolicy.filterImages(listingDTO.getImages()));

        int listingSlots = Math.max(0, MAX_IMAGES_PER_LISTING - combinedImages.size());
        List<String> newImages = List.of();
        if (listingDTO.getImageFiles() != null && !listingDTO.getImageFiles().isEmpty()) {
            newImages = imageStorageService.storeImages(
                    listingDTO.getImageFiles(), listingSlots);
            combinedImages.addAll(newImages);
        }
        if (combinedImages.size() > MAX_IMAGES_PER_LISTING) {
            combinedImages = new java.util.ArrayList<>(
                    combinedImages.subList(0, MAX_IMAGES_PER_LISTING));
        }
        listingDTO.setImages(combinedImages);

        Listing updated;
        try {
            updated = listingApplicationService.editListing(id, listingDTO);
        } catch (RuntimeException e) {
            /* Delete only the new files. The saved listing still uses the others. */
            imageStorageService.deleteImages(newImages);
            throw e;
        }
        return ResponseEntity.ok(this.listingMapper.map(updated));
    }

    /* Delete listing */
    @Secured("OWNER")
    @PostMapping("/delete/{id}")
    public ResponseEntity<?> deleteListing(@PathVariable Integer id) {
        listingApplicationService.deleteListing(id);
        return ResponseEntity.ok().build();
    }

    /* Disable / Enable listing */
    @Secured("OWNER")
    @PostMapping("/disable/{id}")
    public ResponseEntity<?> disableListing(@PathVariable Integer id) {
        listingApplicationService.disableListing(id);
        return ResponseEntity.ok(Map.of("message", "Listing disabled successfully"));
    }

    @Secured("OWNER")
    @PostMapping("/enable/{id}")
    public ResponseEntity<?> enableListing(@PathVariable Integer id) {
        listingApplicationService.enableListing(id);
        return ResponseEntity.ok(Map.of("message", "Listing enabled successfully"));
    }

    @Secured("OWNER")
    @PostMapping("/toggle-status/{id}")
    public ResponseEntity<?> toggleListingStatus(@PathVariable Integer id) {
        listingApplicationService.toggleListingStatus(id);
        return ResponseEntity.ok(Map.of("message", "Listing status toggled successfully"));
    }

    /* Approve listings (admin) */
    @Secured("ADMIN")
    @GetMapping("/forapproval")
    public ResponseEntity<?> listingsForApproval(@Valid @ModelAttribute ListingFilterDTO filter) {
        List<Listing> listings = listingService.filterPendingListings(filter);
        List<Map<String, Object>> res = listings.stream().map(this.listingMapper::map).collect(Collectors.toList());
        return ResponseEntity.ok(res);
    }

    @Secured("ADMIN")
    @PostMapping("/approve/{id}")
    public ResponseEntity<?> approveListing(@PathVariable Integer id) {
        listingApplicationService.approveListing(id);
        return ResponseEntity.ok().build();
    }

    /* Reject listings (admin) */
    @Secured("ADMIN")
    @PostMapping("/reject/{id}")
    public ResponseEntity<?> rejectListing(
            @PathVariable Integer id,
            @RequestParam(value = "reason", required = false) String reasonParam,
            @RequestBody(required = false) Map<String, String> body
    ) {
        String reason = null;
        if (reasonParam != null && !reasonParam.trim().isBlank()) {
            reason = reasonParam.trim();
        } else if (body != null && body.containsKey("reason") && body.get("reason") != null && !body.get("reason").trim().isBlank()) {
            reason = body.get("reason").trim();
        }

        if (reason == null || reason.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Rejection reason is required"));
        }
        if (reason.length() > 500) {
            return ResponseEntity.badRequest().body(Map.of("error", "Rejection reason cannot exceed 500 characters"));
        }

        listingApplicationService.rejectListing(id, reason);
        return ResponseEntity.ok(Map.of("message", "Listing rejected successfully"));
    }

    /* Assign/Unassign Owner */
    @Secured("ADMIN")
    @PostMapping("/assign/{id}")
    public ResponseEntity<?> assignOwnerToListing(
            @PathVariable Integer id,
            @RequestParam(value = "owner_id") Integer ownerId
    ) {
        listingApplicationService.assignOwner(id, ownerId);
        return ResponseEntity.ok().build();
    }

    @Secured("ADMIN")
    @PostMapping("/unassign/owner/{id}")
    public ResponseEntity<?> unassignOwnerFromListing(@PathVariable Integer id) {
        listingApplicationService.unassignOwner(id);
        return ResponseEntity.ok().build();
    }

    /* Assign/Unassign Tenant */
    @Secured("OWNER")
    @PostMapping("/unassign/tenant/{id}")
    public ResponseEntity<?> unassignTenantFromListing(@PathVariable Integer id) {
        listingApplicationService.unassignTenant(id);
        return ResponseEntity.ok().build();
    }

    /* Applications View */
    @Secured("OWNER")
    @GetMapping("/{id}/applications")
    public ResponseEntity<?> viewApplications(@PathVariable Integer id) {
        Listing listing = listingApplicationService.viewApplications(id);
        List<ListingApplication> applications = listingApplicationService.getApplicationsForListing(id);
        if (applications == null || applications.isEmpty()) {
            applications = new java.util.ArrayList<>(listing.getApplications());
        }

        List<Map<String, Object>> applicants = applications.stream()
            .map(app -> {
                Tenant t = app.getTenant();
                Map<String, Object> map = new java.util.HashMap<>();
                map.put("id", t != null ? t.getId() : null);
                map.put("applicationId", app.getId());
                map.put("firstName", t != null ? t.getFirstName() : "");
                map.put("lastName", t != null ? t.getLastName() : "");
                map.put("phoneNumber", t != null ? t.getPhoneNumber() : "");
                map.put("email", (t != null && t.getUser() != null) ? t.getUser().getEmail() : "");
                map.put("status", (t != null && t.getRentalStatus() != null) ? t.getRentalStatus().name() : "APPLIED");
                map.put("notes", app.getNotes());
                map.put("appliedAt", app.getAppliedAt() != null ? app.getAppliedAt().toString() : null);
                boolean hasTenantUser = t != null && t.getUser() != null;
                boolean accountDisabled = hasTenantUser && !AccountAccess.hasAccess(t.getUser());
                boolean tenantRoleRevoked = hasTenantUser
                        && !AccountAccess.roleNames(t.getUser()).contains("TENANT");
                map.put("accountDisabled", accountDisabled);
                map.put("tenantRoleRevoked", tenantRoleRevoked);
                map.put("canApprove", hasTenantUser && !accountDisabled && !tenantRoleRevoked);
                return map;
            })
            .collect(Collectors.toList());

        Map<String, Object> response = new java.util.HashMap<>();
        response.put("listing", this.listingMapper.map(listing));
        response.put("applicants", applicants);

        if (listing.getTenant() != null) {
            Tenant t = listing.getTenant();
            Map<String, Object> tenantMap = new java.util.HashMap<>();
            tenantMap.put("id", t.getId());
            tenantMap.put("firstName", t.getFirstName());
            tenantMap.put("lastName", t.getLastName());
            tenantMap.put("phoneNumber", t.getPhoneNumber());
            tenantMap.put("email", t.getUser() != null ? t.getUser().getEmail() : "");
            tenantMap.put("status", t.getRentalStatus() != null ? t.getRentalStatus().name() : "RENTING");
            response.put("tenant", tenantMap);
        }

        return ResponseEntity.ok(response);
    }
}
