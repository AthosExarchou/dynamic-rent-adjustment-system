package gr.hua.dit.dras.services.application;

/* imports */
import gr.hua.dit.dras.dto.ListingCreateDTO;
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.repositories.ListingApplicationRepository;
import gr.hua.dit.dras.services.domain.*;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.ArrayList;
import java.util.Optional;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ListingApplicationServiceTest {

    @Mock
    private ListingService listingService;
    @Mock
    private OwnerService ownerService;
    @Mock
    private TenantService tenantService;
    @Mock
    private UserService userService;
    @Mock
    private EmailService emailService;
    @Mock
    private ListingApplicationRepository listingApplicationRepository;
    @Mock
    private ImageStorageService imageStorageService;

    @Spy
    private ListingImagePolicy imagePolicy = new ListingImagePolicy(false, "target/test-images");

    @InjectMocks
    private ListingApplicationService listingApplicationService;

    private User testUser;
    private Listing testListing;
    private Tenant testTenant;
    private Owner testOwner;

    @BeforeEach
    void setUp() {
        testUser = new User();
        ReflectionTestUtils.setField(testUser, "id", 1);
        testUser.setEmail("test@test.com");
        testUser.setRoles(new HashSet<>());

        testOwner = new Owner();
        ReflectionTestUtils.setField(testOwner, "id", 10);
        testOwner.setUser(testUser);
        testOwner.setFirstName("Owner");
        testOwner.setLastName("Name");

        testListing = new Listing();
        ReflectionTestUtils.setField(testListing, "id", 100);
        testListing.setStatus(ListingStatus.PENDING);
        testListing.setOwner(testOwner);
        testListing.setApplicants(new HashSet<>());

        testTenant = new Tenant();
        ReflectionTestUtils.setField(testTenant, "id", 5);
        testTenant.setUser(testUser);
        testTenant.setFirstName("Tenant");
        testTenant.setLastName("Name");
    }

    @Test
    @DisplayName("Should forward owner listing filter to the domain service")
    void shouldForwardOwnerListingFilter() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setStatus(ListingStatus.APPROVED);
        filter.setMinPrice(500);
        when(ownerService.getOwner(null)).thenReturn(testOwner);
        when(listingService.filterOwnerListings(testOwner, filter)).thenReturn(List.of(testListing));

        List<Listing> result = listingApplicationService.getOwnerListingsForCurrentUser(filter);

        assertThat(result).containsExactly(testListing);
        verify(ownerService).getOwner(null);
        verify(listingService).filterOwnerListings(testOwner, filter);
    }

    @Test
    @DisplayName("Should approve listing and send email")
    void shouldApproveListing() {
        when(listingService.getListing(100)).thenReturn(testListing);

        listingApplicationService.approveListing(100, null);

        verify(listingService).approveListing(100);
        verify(emailService).sendEmailNotification(
                "test@test.com", "Owner Name", testListing, "adminApproved");
    }

    @Test
    @DisplayName("Should not approve or send email when the listing changed after the admin loaded it")
    void shouldRejectStaleApproval() {
        ReflectionTestUtils.setField(testListing, "version", 3);
        when(listingService.getListing(100)).thenReturn(testListing);

        assertThatThrownBy(() -> listingApplicationService.approveListing(100, 2))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(listingService, never()).approveListing(any());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("Should reject listing with reason and send email")
    void shouldRejectListing() {
        testListing.setStatus(ListingStatus.REJECTED);
        testListing.setRejectionReason("Incomplete address and incorrect price");
        when(listingService.rejectListing(100, "Incomplete address and incorrect price")).thenReturn(testListing);

        listingApplicationService.rejectListing(100, "Incomplete address and incorrect price");

        verify(listingService).rejectListing(100, "Incomplete address and incorrect price");
        verify(emailService).sendEmailNotification(
                "test@test.com", "Owner Name", testListing, "adminRejected");
    }

    @Test
    @DisplayName("Should reject listing with default reason when overloaded method called")
    void shouldRejectListingWithDefaultReason() {
        testListing.setStatus(ListingStatus.REJECTED);
        testListing.setRejectionReason("Listing does not meet publication criteria");
        when(listingService.rejectListing(100, "Listing does not meet publication criteria")).thenReturn(testListing);

        listingApplicationService.rejectListing(100);

        verify(listingService).rejectListing(100, "Listing does not meet publication criteria");
        verify(emailService).sendEmailNotification(
                "test@test.com", "Owner Name", testListing, "adminRejected");
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when rejection reason is null or blank")
    void shouldThrowWhenRejectionReasonIsBlank() {
        assertThatThrownBy(() -> listingApplicationService.rejectListing(100, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Rejection reason is required");

        assertThatThrownBy(() -> listingApplicationService.rejectListing(100, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Rejection reason is required");
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when rejection reason exceeds 500 characters")
    void shouldThrowWhenRejectionReasonExceeds500Characters() {
        String longReason = "a".repeat(501);

        assertThatThrownBy(() -> listingApplicationService.rejectListing(100, longReason))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Rejection reason cannot exceed 500 characters");
    }

    @Test
    @DisplayName("Should disable listing when requested by authorized owner")
    void shouldDisableListing() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        listingApplicationService.disableListing(100);

        verify(listingService).validateListingModificationRights(testListing, testUser);
        verify(listingService).disableListing(100);
    }

    @Test
    @DisplayName("Should enable listing when requested by authorized owner")
    void shouldEnableListing() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        listingApplicationService.enableListing(100);

        verify(listingService).validateListingModificationRights(testListing, testUser);
        verify(listingService).enableListing(100);
    }

    @Test
    @DisplayName("Should toggle listing status between disabled and approved")
    void shouldToggleListingStatus() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        testListing.setStatus(ListingStatus.APPROVED);

        listingApplicationService.toggleListingStatus(100);
        verify(listingService).disableListing(100);

        testListing.setStatus(ListingStatus.DISABLED);
        listingApplicationService.toggleListingStatus(100);
        verify(listingService).enableListing(100);
    }

    @Test
    @DisplayName("Should approve tenant application, reject other applicants, and notify")
    void shouldApproveTenantApplication() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        Role tenantRole = new Role("TENANT");
        User tenantUser = new User();
        ReflectionTestUtils.setField(tenantUser, "id", 2);
        tenantUser.setEmail("tenant@test.com");
        tenantUser.setRoles(new HashSet<>(Set.of(tenantRole, new Role("USER"))));

        User rejectedUser = new User();
        ReflectionTestUtils.setField(rejectedUser, "id", 3);
        rejectedUser.setEmail("rejected@test.com");

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Tenant approvedTenant = new Tenant("Approved", "Tenant", "1234567890");
        ReflectionTestUtils.setField(approvedTenant, "id", 5);
        approvedTenant.setUser(tenantUser);

        Tenant rejectedTenant = new Tenant("Rejected", "Tenant", "1234567891");
        ReflectionTestUtils.setField(rejectedTenant, "id", 6);
        rejectedTenant.setUser(rejectedUser);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 100);
        listing.setStatus(ListingStatus.APPROVED);
        listing.setOwner(owner);
        listing.addApplicant(approvedTenant);
        listing.addApplicant(rejectedTenant);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(ownerUser));
        when(listingService.getListing(100)).thenReturn(listing);
        when(tenantService.getTenant(5)).thenReturn(approvedTenant);

        listingApplicationService.approveTenantApplication(100, 5);

        assertThat(listing.getTenant()).isEqualTo(approvedTenant);
        assertThat(listing.getApplicants()).isEmpty();
        assertThat(approvedTenant.getRentalStatus()).isEqualTo(gr.hua.dit.dras.model.enums.RentalStatus.RENTING);
        assertThat(rejectedTenant.getAppliedListings()).doesNotContain(listing);
        assertThat(tenantUser.getRoles()).contains(tenantRole);
        verify(listingService).validateListingModificationRights(listing, ownerUser);
        verify(userService, never()).updateUser(any());
        verify(emailService).sendEmailNotification(
                "tenant@test.com", "Approved Tenant", listing, "tenantApproval");
        verify(emailService).sendEmailNotification(
                "rejected@test.com", "Rejected Tenant", listing, "listingRentedToSomeoneElse");
    }

    @Test
    @DisplayName("Should reject approval when applicant TENANT role was revoked")
    void shouldRejectApprovalWhenTenantRoleWasRevoked() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        User revokedTenantUser = new User();
        ReflectionTestUtils.setField(revokedTenantUser, "id", 2);
        revokedTenantUser.setEmail("tenant@test.com");
        revokedTenantUser.setRoles(new HashSet<>(Set.of(new Role("USER"))));

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Tenant revokedTenant = new Tenant("Revoked", "Tenant", "1234567890");
        ReflectionTestUtils.setField(revokedTenant, "id", 5);
        revokedTenant.setUser(revokedTenantUser);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 100);
        listing.setStatus(ListingStatus.APPROVED);
        listing.setOwner(owner);
        listing.addApplicant(revokedTenant);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(ownerUser));
        when(listingService.getListing(100)).thenReturn(listing);
        when(tenantService.getTenant(5)).thenReturn(revokedTenant);

        assertThatThrownBy(() -> listingApplicationService.approveTenantApplication(100, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TENANT role was removed");

        assertThat(listing.getTenant()).isNull();
        assertThat(revokedTenantUser.getRoles())
                .extracting(Role::getName)
                .containsExactly("USER");
        verify(userService, never()).updateUser(any());
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should reject approval when applicant account access is disabled")
    void shouldRejectApprovalWhenTenantAccountIsDisabled() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        User disabledTenantUser = new User();
        ReflectionTestUtils.setField(disabledTenantUser, "id", 2);
        disabledTenantUser.setEmail("tenant@test.com");
        disabledTenantUser.setRoles(new HashSet<>(Set.of(new Role("TENANT"))));

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Tenant disabledTenant = new Tenant("Disabled", "Tenant", "1234567890");
        ReflectionTestUtils.setField(disabledTenant, "id", 5);
        disabledTenant.setUser(disabledTenantUser);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 100);
        listing.setStatus(ListingStatus.APPROVED);
        listing.setOwner(owner);
        listing.addApplicant(disabledTenant);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(ownerUser));
        when(listingService.getListing(100)).thenReturn(listing);
        when(tenantService.getTenant(5)).thenReturn(disabledTenant);

        assertThatThrownBy(() -> listingApplicationService.approveTenantApplication(100, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("account access was revoked");

        assertThat(listing.getTenant()).isNull();
        verify(userService, never()).updateUser(any());
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should reject tenant application via listing service")
    void shouldRejectTenantApplication() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(tenantService.getTenant(5)).thenReturn(testTenant);

        listingApplicationService.rejectTenantApplication(100, 5);

        verify(listingService).validateListingModificationRights(testListing, testUser);
        verify(listingService).rejectApplicant(testListing, testTenant);
        verify(emailService).sendEmailNotification(
                "test@test.com", "Tenant Name", testListing, "ownerRejectedApplication");
    }

    @Test
    @DisplayName("Should notify the tenant when the owner unassigns them")
    void shouldNotifyTenantWhenUnassigned() {
        testListing.setTenant(testTenant);
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        /* The real service clears the tenant, so the email must not read it from the listing */
        doAnswer(invocation -> {
            testListing.setTenant(null);
            return null;
        }).when(tenantService).unassignTenantFromListing(100, 5);

        listingApplicationService.unassignTenant(100);

        verify(listingService).validateListingOwnership(testListing, testUser);
        verify(tenantService).unassignTenantFromListing(100, 5);
        verify(emailService).sendEmailNotification(
                "test@test.com", "Tenant Name", testListing, "rentalEndedByOwner");
    }

    @Test
    @DisplayName("Should unassign the tenant even when the email fails")
    void shouldUnassignTenantWhenEmailFails() {
        testListing.setTenant(testTenant);
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        doThrow(new RuntimeException("Mail server down"))
                .when(emailService).sendEmailNotification(any(), any(), any(), any());

        listingApplicationService.unassignTenant(100);

        verify(tenantService).unassignTenantFromListing(100, 5);
        verify(emailService).sendEmailNotification(
                "test@test.com", "Tenant Name", testListing, "rentalEndedByOwner");
    }

    @Test
    @DisplayName("Should not send an email when the listing has no tenant to unassign")
    void shouldNotNotifyWhenListingHasNoTenant() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        assertThatThrownBy(() -> listingApplicationService.unassignTenant(100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This listing has no tenant assigned.");

        verifyNoInteractions(tenantService, emailService);
    }

    @Test
    @DisplayName("Should throw IllegalStateException when not authenticated")
    void shouldThrowWhenNotAuthenticated() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listingApplicationService.approveTenantApplication(100, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Authentication required");
        verifyNoInteractions(listingService, tenantService, emailService);
    }

    @Test
    @DisplayName("Should throw when deleting listing with active rental")
    void shouldThrowWhenDeletingRentedListing() {
        testListing.setTenant(testTenant); // Simulate active rental

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        doThrow(new IllegalStateException("Listing is rented"))
                .when(listingService).validateListingDeletionRights(testListing, testUser);

        assertThatThrownBy(() -> listingApplicationService.deleteListing(100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Listing is rented");
        verify(listingService, never()).deleteListing(anyInt());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("Should create listing for existing owner")
    void shouldCreateListingForOwner() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(userService.isUserOwner()).thenReturn(true);
        when(ownerService.getOwner(null)).thenReturn(testOwner);

        Listing newListing = new Listing();
        newListing.setTitle("New Property");

        listingApplicationService.createListing(newListing, null, null, null);

        verify(listingService).saveListing(newListing);
        verify(ownerService).assignOwnerToListing(newListing.getId(), testOwner);
    }

    @Test
    @DisplayName("Should view applications for listing by validating ownership")
    void shouldViewApplicationsForListing() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        Listing result = listingApplicationService.viewApplications(100);

        assertThat(result).isEqualTo(testListing);
        verify(listingService).validateListingOwnership(testListing, testUser);
    }

    @Test
    @DisplayName("Should edit listing successfully, reset REJECTED to PENDING, and notify admins")
    void shouldEditListing() {
        testListing.setStatus(ListingStatus.REJECTED);

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Updated Title");
        dto.setSubtitle("Updated Subtitle");
        dto.setDescription("Updated Description");
        dto.setPrice(750);
        dto.setPricePerM2(12);
        dto.setAddress("Updated St 456");
        dto.setPropertyType(PropertyType.HOUSE);
        dto.setRentalDuration(RentalDuration.SHORT_TERM);
        dto.setYearBuilt(2015);
        dto.setSizeM2(85);
        dto.setFloor(3);
        dto.setBedrooms(2);
        dto.setBathrooms(1);
        testListing.setImages(new ArrayList<>(List.of("/images/kept.jpg", "/images/removed.jpg")));
        dto.setImages(List.of("https://example.com/updated.jpg", "/images/kept.jpg", "/images/foreign.jpg"));

        User adminUser = new User();
        adminUser.setUsername("admin");
        adminUser.setEmail("admin@test.com");

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);
        when(userService.getAdminUsers()).thenReturn(List.of(adminUser));

        Listing updated = listingApplicationService.editListing(100, dto, List.of("/images/new.jpg"));

        assertThat(updated).isEqualTo(testListing);
        assertThat(testListing.getTitle()).isEqualTo("Updated Title");
        assertThat(testListing.getSubtitle()).isEqualTo("Updated Subtitle");
        assertThat(testListing.getPrice()).isEqualTo(750);
        assertThat(testListing.getStatus()).isEqualTo(ListingStatus.PENDING);
        assertThat(testListing.getImages()).containsExactly("/images/kept.jpg", "/images/new.jpg");
        verify(imageStorageService).deleteImages(List.of("/images/removed.jpg"));

        verify(listingService).validateListingModificationRights(testListing, testUser);
        verify(listingService).updateListing(testListing);
        verify(emailService).sendEmailNotification("admin@test.com", "admin", testListing, "listingResubmittedAdmin");
    }

    @Test
    @DisplayName("Should reject an edit built from a stale listing version")
    void shouldRejectStaleEdit() {
        ReflectionTestUtils.setField(testListing, "version", 3);

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setVersion(2);
        dto.setTitle("Stale Title");

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        assertThatThrownBy(() -> listingApplicationService.editListing(100, dto, List.of()))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(listingService, never()).updateListing(any());
    }

    @Test
    @DisplayName("Should reject an admin edit of an external listing")
    void shouldRejectAdminEditOfExternalListing() {
        testListing.setExternal(true);
        testListing.setStatus(ListingStatus.APPROVED);
        testListing.setTitle("Imported Title");

        User adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 99);
        adminUser.setRoles(Set.of(new Role("ADMIN")));

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Admin Title");

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(listingService.getListing(100)).thenReturn(testListing);

        assertThatThrownBy(() -> listingApplicationService.editListing(100, dto, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("external source and cannot be edited");

        assertThat(testListing.getTitle()).isEqualTo("Imported Title");
        verify(listingService, never()).updateListing(any());
    }

    @Test
    @DisplayName("Should accept an edit when the submitted version matches")
    void shouldAcceptMatchingVersion() {
        ReflectionTestUtils.setField(testListing, "version", 3);

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setVersion(3);
        dto.setTitle("Fresh Title");
        dto.setDescription("Fresh description");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getTitle()).isEqualTo("Fresh Title");
        verify(listingService).updateListing(testListing);
    }

    @Test
    @DisplayName("Should reset APPROVED to PENDING when owner edits, without notifying admin")
    void shouldResetApprovedToPendingWhenOwnerEdits() {
        testListing.setStatus(ListingStatus.APPROVED);

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Minor Update");
        dto.setDescription("Minor update desc");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getStatus()).isEqualTo(ListingStatus.PENDING);
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), eq("listingResubmittedAdmin"));
    }

    @Test
    @DisplayName("Should preserve REJECTED status and not notify admins when admin edits a rejected listing")
    void shouldPreserveRejectedStatusWhenAdminEdits() {
        testListing.setStatus(ListingStatus.REJECTED);

        User adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 99);
        adminUser.setRoles(Set.of(new Role("ADMIN")));

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Admin Clarification");
        dto.setDescription("Admin updated desc");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getStatus()).isEqualTo(ListingStatus.REJECTED);
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should preserve APPROVED status when admin edits an approved listing")
    void shouldPreserveApprovedStatusWhenAdminEdits() {
        testListing.setStatus(ListingStatus.APPROVED);

        User adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 99);
        adminUser.setRoles(Set.of(new Role("ADMIN")));

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Admin Typo Fix");
        dto.setDescription("Admin updated desc");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getStatus()).isEqualTo(ListingStatus.APPROVED);
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should reset DISABLED to PENDING when owner edits, without notifying admin")
    void shouldResetDisabledToPendingWhenOwnerEdits() {
        testListing.setStatus(ListingStatus.DISABLED);

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Changed While Disabled");
        dto.setDescription("Changed desc");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getStatus()).isEqualTo(ListingStatus.PENDING);
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), eq("listingResubmittedAdmin"));
    }

    @Test
    @DisplayName("Should preserve DISABLED status when admin edits a disabled listing")
    void shouldPreserveDisabledStatusWhenAdminEdits() {
        testListing.setStatus(ListingStatus.DISABLED);

        User adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 99);
        adminUser.setRoles(Set.of(new Role("ADMIN")));

        ListingCreateDTO dto = new ListingCreateDTO();
        dto.setTitle("Admin Typo Fix");
        dto.setDescription("Admin updated desc");
        dto.setPrice(650);
        dto.setAddress("Athens 123");
        dto.setSizeM2(50);
        dto.setPropertyType(PropertyType.APARTMENT);
        dto.setRentalDuration(RentalDuration.LONG_TERM);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(listingService.updateListing(testListing)).thenReturn(testListing);

        Listing updated = listingApplicationService.editListing(100, dto, List.of());

        assertThat(updated.getStatus()).isEqualTo(ListingStatus.DISABLED);
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should throw AccessDeniedException when admin attempts to create listing")
    void shouldThrowWhenAdminAttemptsToCreateListing() {
        User adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 99);
        adminUser.setRoles(Set.of(new Role("ADMIN")));

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));

        Listing newListing = new Listing();

        assertThatThrownBy(() -> listingApplicationService
                .createListing(newListing, null, null, null))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Administrators are not permitted to create listings");

        verifyNoInteractions(listingService, ownerService);
    }

    @Test
    @DisplayName("Should throw IllegalStateException when approving application for external listing")
    void shouldThrowWhenApprovingApplicationForExternalListing() {
        testListing.setStatus(ListingStatus.APPROVED);
        testListing.setExternal(true);
        testListing.addApplicant(testTenant);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(testUser));
        when(listingService.getListing(100)).thenReturn(testListing);
        when(tenantService.getTenant(5)).thenReturn(testTenant);

        assertThatThrownBy(() -> listingApplicationService.approveTenantApplication(100, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This listing is imported from an external source and cannot be rented through the platform.");

        assertThat(testListing.getTenant()).isNull();
        verifyNoInteractions(emailService, listingApplicationRepository);
    }
}
