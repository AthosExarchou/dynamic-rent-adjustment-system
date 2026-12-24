package gr.hua.dit.dras.controllers.owner;

/* imports */
import gr.hua.dit.dras.dto.OwnerCreateRequest;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.validation.ProfileValidation;
import gr.hua.dit.dras.services.application.ListingApplicationService;
import gr.hua.dit.dras.services.domain.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@RestController
@RequestMapping("owner")
public class OwnerController {

    private final OwnerService ownerService;
    private final UserService userService;
    private final ListingApplicationService listingApplicationService;

    public OwnerController(
            OwnerService ownerService,
            UserService userService,
            ListingApplicationService listingApplicationService
    ) {
        this.ownerService = ownerService;
        this.userService = userService;
        this.listingApplicationService = listingApplicationService;
    }

    @PostMapping("/new")
    @PreAuthorize("hasAuthority('ADMIN') or hasAuthority('USER')")
    public ResponseEntity<?> createOwner(
            @Valid @RequestBody OwnerCreateRequest request,
            BindingResult bindingResult
    ) {
        boolean hasErrors = bindingResult.hasErrors();
        if (request.getUserId() == null) {
            return validationFailed(bindingResult);
        }

        String firstName = ProfileValidation.trim(request.getFirstName());
        String lastName = ProfileValidation.trim(request.getLastName());
        String phoneNumber = ProfileValidation.trim(request.getPhoneNumber());

        // Regular USERs are always forced to use their own ID to prevent IDOR
        boolean isAdmin = userService.currentUserHasRole("ADMIN");
        Integer userId = isAdmin ? request.getUserId() : userService.getCurrentUserId();

        if (hasErrors) {
            if (!ProfileValidation.isValidNameOrBlank(firstName)
                    || !ProfileValidation.isValidNameOrBlank(lastName)
                    || !ProfileValidation.isValidPhoneOrBlank(phoneNumber)) {
                return validationFailed(bindingResult);
            }

            boolean missingFields = ProfileValidation.isBlank(firstName)
                    || ProfileValidation.isBlank(lastName)
                    || ProfileValidation.isBlank(phoneNumber);
            if (!missingFields) {
                return validationFailed(bindingResult);
            }

            /* An existing tenant profile can supply missing owner profile details */
            User targetUser;
            try {
                targetUser = userService.getUser(userId);
            } catch (NoSuchElementException e) {
                return validationFailed(bindingResult);
            }
            Tenant tenant = targetUser.getTenant();
            if (tenant == null) {
                return validationFailed(bindingResult);
            }
        }

        ownerService.createOwnerForUser(
                userId,
                firstName,
                lastName,
                phoneNumber
        );

        return ResponseEntity.ok().build();
    }

    private ResponseEntity<?> validationFailed(BindingResult bindingResult) {
        return ResponseEntity.badRequest().body(Map.of(
                "error", "Validation failed",
                "details", bindingResult.getAllErrors()
                        .stream()
                        .map(e -> e.getDefaultMessage())
                        .toList()
        ));
    }

    @GetMapping("/{id}/listings")
    @PreAuthorize("hasAuthority('OWNER') or hasAuthority('ADMIN')")
    public ResponseEntity<?> showListings(@PathVariable Integer id) {

        Owner owner = ownerService.getOwner(id);

        Integer currentUserId = userService.getCurrentUserId();
        boolean isAdmin = userService.currentUserHasRole("ADMIN");

        if (!isAdmin && !owner.getUser().getId().equals(currentUserId)) {
            return ResponseEntity.status(403).body(Map.of("error", "You are not authorized to view these listings."));
        }

        /* Protects system owner from direct UI access */
        if (owner.isSystemOwner()) {
            return ResponseEntity.status(403).body(Map.of("error", "System owner listings cannot be viewed."));
        }

        List<Map<String, Object>> visibleListings = owner.getListings()
                .stream()
                .filter(l -> !l.isExternal() && l.getStatus() == ListingStatus.APPROVED)
                .map(l -> {
                    Map<String, Object> map = new java.util.HashMap<>();
                    map.put("id", l.getId());
                    map.put("title", l.getTitle());
                    map.put("status", l.getStatus().name());
                    return map;
                })
                .collect(Collectors.toList());

        return ResponseEntity.ok(visibleListings);
    }

    /* Owner approves tenant's application */
    @Secured("OWNER")
    @PostMapping("/listings/{listingId}/approveApplicant/{tenantId}")
    public ResponseEntity<?> approveTenantApplication(
            @PathVariable Integer listingId,
            @PathVariable Integer tenantId
    ) {
        listingApplicationService.approveTenantApplication(listingId, tenantId);
        return ResponseEntity.ok().build();
    }

    /* Owner rejects tenant's application */
    @Secured("OWNER")
    @PostMapping("/listings/{listingId}/rejectApplicant/{tenantId}")
    public ResponseEntity<?> rejectTenantApplication(
            @PathVariable Integer listingId,
            @PathVariable Integer tenantId
    ) {
        listingApplicationService.rejectTenantApplication(listingId, tenantId);
        return ResponseEntity.ok().build();
    }
}
