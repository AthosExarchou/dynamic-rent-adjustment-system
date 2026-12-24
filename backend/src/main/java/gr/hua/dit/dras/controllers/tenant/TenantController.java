package gr.hua.dit.dras.controllers.tenant;

/* imports */
import gr.hua.dit.dras.dto.TenantCreateRequest;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.validation.ProfileValidation;
import gr.hua.dit.dras.services.domain.ListingService;
import gr.hua.dit.dras.services.domain.TenantService;
import gr.hua.dit.dras.services.domain.UserService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("tenant")
public class TenantController {

    private final TenantService tenantService;
    private final UserService userService;
    private final ListingService listingService;

    public TenantController(
            TenantService tenantService,
            UserService userService,
            ListingService listingService
    ) {
        this.tenantService = tenantService;
        this.userService = userService;
        this.listingService = listingService;
    }

    /* Tenant applies for a listing */
    @Secured("USER")
    @PostMapping("/rent/{listingId}")
    public ResponseEntity<?> rentListing(
            @PathVariable Integer listingId,
            @RequestBody(required = false) Map<String, String> payload
    ) {
        Integer currentUserId = userService.getCurrentUserId();
        User currentUser = userService.getUser(currentUserId);
        Listing listing = listingService.getListing(listingId);

        tenantService.validateRentalApplicationRights(currentUser, listing);

        boolean isAlreadyTenant = tenantService.isUserTenant();

        /* Pre-validate existing tenants before any state changes */
        if (isAlreadyTenant) {
            Tenant existingTenant = tenantService.getTenant(null);

            if (existingTenant.getListing() != null) {
                return ResponseEntity.badRequest().body(Map.of("error", "You already rent a listing."));
            }
            if (listing.getApplicants().contains(existingTenant)) {
                return ResponseEntity.badRequest().body(Map.of("error", "You have already applied for this listing."));
            }
        }

        String notes = payload != null ? payload.get("notes") : null;
        if (notes != null && notes.trim().length() > 500) {
            return ResponseEntity.badRequest().body(Map.of("error", "Rental notes cannot exceed 500 characters."));
        }

        /* If not a tenant, validates the form fields and creates the profile */
        if (!isAlreadyTenant) {
            Owner owner = currentUser.getOwner();
            if (owner != null) {
                String firstName = ProfileValidation.trim(payload != null ? payload.get("firstName") : null);
                String lastName = ProfileValidation.trim(payload != null ? payload.get("lastName") : null);
                String phoneNumber = ProfileValidation.trim(payload != null ? payload.get("phoneNumber") : null);

                if (!ProfileValidation.isValidNameOrBlank(firstName)
                        || !ProfileValidation.isValidNameOrBlank(lastName)
                        || !ProfileValidation.isValidPhoneOrBlank(phoneNumber)) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Invalid form data."));
                }

                tenantService.createTenantForCurrentUser(firstName, lastName, phoneNumber);
            } else {
                if (payload == null) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Missing profile data."));
                }

                String firstName = payload.get("firstName");
                String lastName = payload.get("lastName");
                String phoneNumber = payload.get("phoneNumber");

                if (firstName == null || firstName.isBlank() ||
                    lastName == null || lastName.isBlank() ||
                    phoneNumber == null || phoneNumber.isBlank()) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Invalid form data. All fields are required."));
                }

                if (!ProfileValidation.isValidNameOrBlank(firstName.trim())
                        || !ProfileValidation.isValidNameOrBlank(lastName.trim())) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Invalid form data."));
                }

                if (!ProfileValidation.isValidPhoneOrBlank(phoneNumber.trim())) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Invalid phone number format."));
                }

                tenantService.createTenantForCurrentUser(
                        firstName.trim(),
                        lastName.trim(),
                        phoneNumber.trim()
                );
            }
        }

        /* All preconditions validated - submit application */
        if (notes != null && !notes.isBlank()) {
            tenantService.submitApplication(listingId, notes.trim());
        } else {
            tenantService.submitApplication(listingId);
        }

        return ResponseEntity.ok().build();
    }

    /* Admin creates a tenant for a user */
    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/new")
    public ResponseEntity<?> createTenant(
            @Valid @RequestBody TenantCreateRequest request,
            BindingResult bindingResult
    ) {
        boolean hasErrors = bindingResult.hasErrors();
        if (request.getUserId() == null) {
            return tenantValidationFailed(bindingResult);
        }

        String firstName = ProfileValidation.trim(request.getFirstName());
        String lastName = ProfileValidation.trim(request.getLastName());
        String phoneNumber = ProfileValidation.trim(request.getPhoneNumber());

        if (hasErrors) {
            if (!ProfileValidation.isValidNameOrBlank(firstName)
                    || !ProfileValidation.isValidNameOrBlank(lastName)
                    || !ProfileValidation.isValidPhoneOrBlank(phoneNumber)) {
                return tenantValidationFailed(bindingResult);
            }

            boolean missingFields = ProfileValidation.isBlank(firstName)
                    || ProfileValidation.isBlank(lastName)
                    || ProfileValidation.isBlank(phoneNumber);
            if (!missingFields) {
                return tenantValidationFailed(bindingResult);
            }

            /* An existing owner profile can supply missing tenant profile details */
            User targetUser;
            try {
                targetUser = userService.getUser(request.getUserId());
            } catch (NoSuchElementException e) {
                return tenantValidationFailed(bindingResult);
            }
            Owner owner = targetUser.getOwner();
            if (owner == null) {
                return tenantValidationFailed(bindingResult);
            }
        }

        Tenant tenant = tenantService.createTenantForUser(
                request.getUserId(),
                firstName,
                lastName,
                phoneNumber
        );

        if (tenant == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Tenant role revoked or creation failed."));
        }

        return ResponseEntity.ok().build();
    }

    private ResponseEntity<?> tenantValidationFailed(BindingResult bindingResult) {
        return ResponseEntity.badRequest().body(Map.of(
                "error", "Validation failed",
                "details", bindingResult.getAllErrors()
        ));
    }

    /* Tenant gets their active applications and rental status */
    @Secured("TENANT")
    @GetMapping("/applications")
    public ResponseEntity<?> getTenantApplications() {
        return ResponseEntity.ok(tenantService.getTenantApplicationsInfo());
    }

}
