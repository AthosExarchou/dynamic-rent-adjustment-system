package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.ListingApplication;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.RentalStatus;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.ListingApplicationRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.repositories.TenantRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.junit.jupiter.api.DisplayName;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;

import static gr.hua.dit.dras.model.enums.ListingStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TenantServiceTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private ListingRepository listingRepository;

    @Mock
    private ListingApplicationRepository listingApplicationRepository;

    @Mock
    private UserService userService;

    @Mock
    private RoleRepository roleRepository;

    @Spy
    private ListingImagePolicy imagePolicy = new ListingImagePolicy(false, "target/test-images");

    @InjectMocks
    private TenantService tenantService;

    @Test
    void getTenant_withId_shouldReturnTenant() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);
        when(tenantRepository.findById(1)).thenReturn(Optional.of(tenant));

        Tenant result = tenantService.getTenant(1);

        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1);
        verify(tenantRepository).findById(1);
    }

    @Test
    void getTenant_withoutId_shouldReturnTenantForCurrentUser() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 2);
        when(userService.getCurrentUserId()).thenReturn(10);
        when(tenantRepository.findByUserId(10)).thenReturn(Optional.of(tenant));

        Tenant result = tenantService.getTenant(null);

        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(2);
        verify(userService).getCurrentUserId();
        verify(tenantRepository).findByUserId(10);
    }

    @Test
    void createTenantForUser_shouldCreateAndReturnTenant() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setRoles(new HashSet<>());

        Role role = new Role();
        role.setName("TENANT");

        when(userService.getUser(1)).thenReturn(user);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.empty());
        when(roleRepository.findByName("TENANT")).thenReturn(Optional.of(role));
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(invocation -> {
            Tenant t = invocation.getArgument(0);
            ReflectionTestUtils.setField(t, "id", 100);
            return t;
        });

        Tenant result = tenantService.createTenantForUser(
                1, "John", "Doe", "1234567890");

        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(100);
        assertThat(result.getFirstName()).isEqualTo("John");
        assertThat(result.getLastName()).isEqualTo("Doe");
        assertThat(result.getPhoneNumber()).isEqualTo("1234567890");
        assertThat(result.getRentalStatus()).isEqualTo(RentalStatus.APPLIED);
        assertThat(result.getUser()).isEqualTo(user);

        verify(tenantRepository).save(any(Tenant.class));
        verify(userService).updateUser(user);
        assertThat(user.getRoles()).contains(role);
    }

    @Test
    void createTenantForUser_blankFieldsReuseOwnerDetails() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setRoles(new HashSet<>());
        user.setOwner(new Owner("Jane", "Doe", "0987654321", false));

        Role role = new Role();
        role.setName("TENANT");

        when(userService.getUser(1)).thenReturn(user);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.empty());
        when(roleRepository.findByName("TENANT")).thenReturn(Optional.of(role));
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(i -> i.getArgument(0));

        Tenant result = tenantService.createTenantForUser(1, null, " ", "");

        assertThat(result.getFirstName()).isEqualTo("Jane");
        assertThat(result.getLastName()).isEqualTo("Doe");
        assertThat(result.getPhoneNumber()).isEqualTo("0987654321");
    }

    @Test
    void createTenantForUser_explicitFieldsOverrideOwnerDetails() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setRoles(new HashSet<>());
        user.setOwner(new Owner("Jane", "Doe", "0987654321", false));

        Role role = new Role();
        role.setName("TENANT");

        when(userService.getUser(1)).thenReturn(user);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.empty());
        when(roleRepository.findByName("TENANT")).thenReturn(Optional.of(role));
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(i -> i.getArgument(0));

        Tenant result = tenantService.createTenantForUser(1, "John", "Smith", "1234567890");

        assertThat(result.getFirstName()).isEqualTo("John");
        assertThat(result.getLastName()).isEqualTo("Smith");
        assertThat(result.getPhoneNumber()).isEqualTo("1234567890");
    }

    @Test
    void submitApplication_shouldApplyToListing() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);
        tenant.setListing(null);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setApplicants(new HashSet<>());

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        boolean result = tenantService.submitApplication(10);

        assertThat(result).isFalse();
        assertThat(tenant.getRentalStatus()).isEqualTo(RentalStatus.APPLIED);
        assertThat(tenant.getAppliedListings()).containsExactly(listing);
        assertThat(listing.getApplicants()).containsExactly(tenant);
        verify(tenantRepository).save(tenant);
        verify(listingRepository).save(listing);
    }

    @Test
    void submitApplication_withNotes_shouldApplyToListingAndStoreNotes() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);
        tenant.setListing(null);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setApplicants(new HashSet<>());

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        boolean result = tenantService.submitApplication(10, "Quiet professional working remotely");

        assertThat(result).isFalse();
        assertThat(tenant.getRentalStatus()).isEqualTo(RentalStatus.APPLIED);
        assertThat(tenant.getAppliedListings()).containsExactly(listing);
        ListingApplication app = tenant.getApplications().iterator().next();
        assertThat(app.getNotes()).isEqualTo("Quiet professional working remotely");
        verify(tenantRepository).save(tenant);
        verify(listingRepository).save(listing);
    }

    @Test
    void submitApplication_withNotesExceeding500Chars_shouldThrow() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);
        tenant.setListing(null);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setApplicants(new HashSet<>());

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        String longNotes = "a".repeat(501);

        assertThatThrownBy(() -> tenantService.submitApplication(10, longNotes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Rental notes cannot exceed 500 characters");
    }

    @Test
    void unassignTenantFromListing_shouldUnassign() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setStatus(RENTED);
        listing.setTenant(tenant);

        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));
        when(tenantRepository.findById(1)).thenReturn(Optional.of(tenant));

        tenantService.unassignTenantFromListing(10, 1);

        assertThat(listing.getTenant()).isNull();
        assertThat(listing.getStatus()).isEqualTo(APPROVED);
        assertThat(tenant.getRentalStatus()).isEqualTo(RentalStatus.CANCELED);
        assertThat(tenant.getListing()).isNull();
    }

    @Test
    void prepareTenantForDeletion_shouldRemoveTenantApplicationFromListing() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);

        tenant.applyToListing(listing);

        tenantService.prepareTenantForDeletion(tenant);

        assertThat(listing.getApplications()).isEmpty();
        assertThat(tenant.getApplications()).isEmpty();
        verify(listingApplicationRepository).deleteByTenantId(1);
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenUserIsNull() {
        Listing listing = new Listing();
        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(null, listing))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Unauthenticated");
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenUserIsAdmin() {
        User user = new User();
        Listing listing = new Listing();
        when(userService.currentUserHasRole("ADMIN")).thenReturn(true);

        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(user, listing))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Admins cannot rent listings");
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenListingNotApproved() {
        User user = new User();
        Listing listing = new Listing();
        listing.setStatus(PENDING);
        when(userService.currentUserHasRole("ADMIN")).thenReturn(false);

        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(user, listing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Listing not available for rental");
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenListingIsRented() {
        User user = new User();
        Listing listing = new Listing();
        listing.setStatus(RENTED);
        when(userService.currentUserHasRole("ADMIN")).thenReturn(false);

        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(user, listing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Listing already rented");
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenUserIsOwner() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        Listing listing = new Listing();
        listing.setStatus(APPROVED);
        Owner owner = new Owner();
        owner.setUser(user);
        listing.setOwner(owner);
        when(userService.currentUserHasRole("ADMIN")).thenReturn(false);

        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(user, listing))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Owners cannot rent their own listings");
    }

    @Test
    void validateRentalApplicationRights_shouldThrowWhenListingIsExternal() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        Listing listing = new Listing();
        listing.setStatus(APPROVED);
        listing.setExternal(true);
        when(userService.currentUserHasRole("ADMIN")).thenReturn(false);

        assertThatThrownBy(() -> tenantService.validateRentalApplicationRights(user, listing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This listing is imported from an external source and cannot be rented through the platform.");
        verifyNoInteractions(tenantRepository, listingRepository, listingApplicationRepository);
    }

    @Test
    void submitApplication_shouldThrowWhenListingIsExternal() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setStatus(APPROVED);
        listing.setExternal(true);
        listing.setApplicants(Set.of(tenant));

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> tenantService.submitApplication(10))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This listing is imported from an external source and cannot be rented through the platform.");
        verify(tenantRepository, never()).save(any());
        verify(listingRepository, never()).save(any());
        verify(listingApplicationRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalStateException when creating duplicate tenant profile for active tenant")
    void shouldThrowWhenCreatingDuplicateTenantProfile() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setRoles(new HashSet<>(Set.of(new Role("TENANT"))));
        when(userService.getUser(1)).thenReturn(user);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.of(new Tenant()));

        assertThatThrownBy(() -> tenantService.createTenantForUser(
                1, "John", "Doe", "1234567890"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("User already has a Tenant profile");
    }

    @Test
    @DisplayName("Should reject reuse of existing tenant profile after TENANT role was removed")
    void shouldRejectExistingProfileWhenTenantRoleWasRemoved() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setRoles(new HashSet<>());

        Tenant existing = new Tenant("Jane", "Doe", "0987654321");
        ReflectionTestUtils.setField(existing, "id", 7);

        when(userService.getUser(1)).thenReturn(user);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> tenantService.createTenantForUser(
                1, "John", "Smith", "1234567890"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TENANT role was removed by an administrator");

        assertThat(user.getRoles()).isEmpty();
        verify(tenantRepository, never()).save(any());
        verify(userService, never()).updateUser(any());
    }

    @Test
    @DisplayName("Should return true when tenant already applied for listing")
    void shouldReturnTrueWhenTenantAlreadyApplied() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);

        Set<Tenant> applicants = new HashSet<>();
        applicants.add(tenant);
        listing.setApplicants(applicants);

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        boolean result = tenantService.submitApplication(10);

        assertThat(result).isTrue();
        verify(tenantRepository, never()).save(any());
        verify(listingRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalStateException when tenant already renting on submit application")
    void shouldThrowWhenTenantAlreadyRentingOnSubmitApplication() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);
        tenant.setListing(new Listing()); // already renting

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
        listing.setApplicants(new HashSet<>());

        when(userService.getCurrentUserId()).thenReturn(5);
        when(tenantRepository.findByUserId(5)).thenReturn(Optional.of(tenant));
        when(listingRepository.findById(10)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> tenantService.submitApplication(10))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already renting a listing");
        verify(tenantRepository, never()).save(any());
        verify(listingRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalStateException when tenant not found by ID")
    void shouldThrowWhenTenantNotFound() {
        when(tenantRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> tenantService.getTenant(999))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tenant not found with id: 999");
    }

    @Test
    @DisplayName("Should pass validation for APPROVED listing with non-owner user")
    void shouldPassValidationForApprovedListingWithNonOwnerUser() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);

        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 2);

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Listing listing = new Listing();
        listing.setStatus(APPROVED);
        listing.setOwner(owner);

        when(userService.currentUserHasRole("ADMIN")).thenReturn(false);

        // Should not throw any exception
        tenantService.validateRentalApplicationRights(user, listing);
    }

    @Test
    void getTenantApplicationsInfo_RoleRevoked_ThrowsAccessDenied() {
        when(userService.currentUserHasRole("TENANT")).thenReturn(false);

        assertThatThrownBy(() -> tenantService.getTenantApplicationsInfo())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Tenant access has been revoked");

        verifyNoInteractions(tenantRepository);
    }

    @Test
    void getTenantApplicationsInfo_UserNotTenant_ReturnsEmpty() {
        when(userService.currentUserHasRole("TENANT")).thenReturn(true);
        when(userService.getCurrentUserId()).thenReturn(1);
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.empty());

        Map<String, Object> result = tenantService.getTenantApplicationsInfo();

        assertThat(result).isNotNull();
        assertThat(result.get("appliedListingIds")).isEqualTo(java.util.Collections.emptyList());
        assertThat(result.get("rentingListingId")).isNull();
        assertThat(result.get("rentingListing")).isNull();
        assertThat(result.get("applications")).isEqualTo(java.util.Collections.emptyList());
        assertThat(result.get("rentalStatus")).isEqualTo("NONE");
    }

    @Test
    void getTenantApplicationsInfo_UserIsTenant_ReturnsApplicationsInfo() {
        when(userService.currentUserHasRole("TENANT")).thenReturn(true);
        when(userService.getCurrentUserId()).thenReturn(1);

        Listing listing1 = new Listing();
        ReflectionTestUtils.setField(listing1, "id", 101);

        Listing rentedListing = new Listing();
        ReflectionTestUtils.setField(rentedListing, "id", 202);

        Tenant tenant = new Tenant();
        tenant.setRentalStatus(RentalStatus.RENTING);
        tenant.setListing(rentedListing);
        tenant.setAppliedListings(Set.of(listing1));

        when(tenantRepository.findByUserId(1)).thenReturn(Optional.of(tenant));

        Map<String, Object> result = tenantService.getTenantApplicationsInfo();

        assertThat(result).isNotNull();
        assertThat(result.get("appliedListingIds")).isEqualTo(List.of(101));
        assertThat(result.get("rentingListingId")).isEqualTo(202);
        assertThat(result.get("rentalStatus")).isEqualTo("RENTING");

        List<?> applications = (List<?>) result.get("applications");
        assertThat(applications).hasSize(1);
        assertThat(((Map<?, ?>) applications.get(0)).get("listingId")).isEqualTo(101);

        Map<?, ?> rentingListing = (Map<?, ?>) result.get("rentingListing");
        assertThat(rentingListing).isNotNull();
        assertThat(rentingListing.get("listingId")).isEqualTo(202);
    }

    @Test
    @DisplayName("Tenant listing summaries use the filtered first image")
    void getTenantApplicationsInfo_FiltersListingImage() {
        when(userService.currentUserHasRole("TENANT")).thenReturn(true);
        when(userService.getCurrentUserId()).thenReturn(1);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 101);
        listing.setImages(List.of("https://cdn.example.com/photo.jpg", "/images/demo/image1.jpg"));

        Tenant tenant = new Tenant();
        tenant.setAppliedListings(Set.of(listing));
        when(tenantRepository.findByUserId(1)).thenReturn(Optional.of(tenant));

        Map<String, Object> result = tenantService.getTenantApplicationsInfo();

        List<?> applications = (List<?>) result.get("applications");
        Map<?, ?> summary = (Map<?, ?>) applications.get(0);
        assertThat(summary.get("image")).isEqualTo("/images/demo/image1.jpg");
    }
}
