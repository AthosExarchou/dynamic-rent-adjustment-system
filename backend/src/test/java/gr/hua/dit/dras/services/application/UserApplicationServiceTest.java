package gr.hua.dit.dras.services.application;

/* imports */
import gr.hua.dit.dras.dto.AccountDeletionRequest;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Notification;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.services.domain.ListingService;
import gr.hua.dit.dras.services.domain.NotificationService;
import gr.hua.dit.dras.services.domain.TenantService;
import gr.hua.dit.dras.services.domain.UserService;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserApplicationServiceTest {

    @Mock
    private UserService userService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private EmailService emailService;
    @Mock
    private ListingService listingService;
    @Mock
    private TenantService tenantService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private SessionRegistry sessionRegistry;
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private UserApplicationService userApplicationService;

    private User adminUser;
    private User targetUser;

    @BeforeEach
    void setUp() {
        adminUser = new User();
        ReflectionTestUtils.setField(adminUser, "id", 1);
        adminUser.setEmail("admin@gmail.com");
        Set<Role> adminRoles = new HashSet<>();
        Role adminRole = new Role();
        adminRole.setName("ADMIN");
        adminRoles.add(adminRole);
        adminUser.setRoles(adminRoles);

        targetUser = new User();
        ReflectionTestUtils.setField(targetUser, "id", 4);
        targetUser.setEmail("testuser44new5@gmail.com");
        targetUser.setPassword("encodedPassword123");
        Set<Role> userRoles = new HashSet<>();
        Role userRole = new Role();
        userRole.setName("USER");
        userRoles.add(userRole);
        targetUser.setRoles(userRoles);

        List<Notification> notifications = new ArrayList<>();
        Notification n = new Notification();
        n.setId(101);
        n.setUser(targetUser);
        notifications.add(n);
        targetUser.setNotifications(notifications);
    }

    @Test
    @DisplayName("Should successfully delete user as admin and clean up notifications footprint")
    void deleteUserAsAdmin_cleansUpNotificationsAndDeletes() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(userService.getUser(4)).thenReturn(targetUser);

        userApplicationService.deleteUserAsAdmin(4);

        verify(notificationService).deleteNotificationsForUser(4);
        verify(userService).deleteUser(4);
        verify(emailService).sendAccountDeletionEmail("testuser44new5@gmail.com", targetUser, "adminDeleted");
        verify(sessionRegistry).getAllPrincipals();
        assertThat(targetUser.getNotifications()).isEmpty();
    }

    @Test
    @DisplayName("Should clean up owner listings and notifications when target is an owner")
    void deleteUserAsAdmin_ownerFootprintCleaned() {
        Owner owner = new Owner();
        ReflectionTestUtils.setField(owner, "id", 20);
        owner.setUser(targetUser);
        targetUser.setOwner(owner);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(userService.getUser(4)).thenReturn(targetUser);

        userApplicationService.deleteUserAsAdmin(4);

        verify(listingService).deleteAllListingsForOwner(owner);
        verify(notificationService).deleteNotificationsForUser(4);
        verify(userService).deleteUser(4);
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Should notify every tenant whose rented listing is removed with its owner")
    void deleteUserAsAdmin_notifiesTenantsOfRemovedListings() {
        Owner owner = new Owner();
        ReflectionTestUtils.setField(owner, "id", 20);
        owner.setUser(targetUser);
        targetUser.setOwner(owner);

        Listing firstRented = rentedListing(101, "First", "first@test.com");
        Listing secondRented = rentedListing(102, "Second", "second@test.com");
        Listing vacant = new Listing();
        ReflectionTestUtils.setField(vacant, "id", 103);
        owner.setListings(new ArrayList<>(List.of(firstRented, secondRented, vacant)));

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(userService.getUser(4)).thenReturn(targetUser);
        /* The real cleanup clears the tenants, so they must be collected before it runs */
        doAnswer(invocation -> {
            firstRented.setTenant(null);
            secondRented.setTenant(null);
            return null;
        }).when(listingService).deleteAllListingsForOwner(owner);
        /* A failure for one tenant must not stop the next one */
        doThrow(new RuntimeException("Mail server down")).when(emailService)
                .sendEmailNotification("first@test.com", "First Tenant", firstRented, "rentalListingRemoved");

        userApplicationService.deleteUserAsAdmin(4);

        verify(userService).deleteUser(4);
        verify(emailService).sendEmailNotification(
                "first@test.com", "First Tenant", firstRented, "rentalListingRemoved");
        verify(emailService).sendEmailNotification(
                "second@test.com", "Second Tenant", secondRented, "rentalListingRemoved");
        verify(emailService, times(2)).sendEmailNotification(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Should not send rental emails when the deleted owner has no rented listings")
    void deleteUserAsAdmin_noRentedListingsSendsNoRentalEmail() {
        Owner owner = new Owner();
        ReflectionTestUtils.setField(owner, "id", 20);
        owner.setUser(targetUser);
        targetUser.setOwner(owner);
        owner.setListings(new ArrayList<>(List.of(new Listing())));

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(userService.getUser(4)).thenReturn(targetUser);

        userApplicationService.deleteUserAsAdmin(4);

        verify(emailService).sendAccountDeletionEmail("testuser44new5@gmail.com", targetUser, "adminDeleted");
        verify(emailService, never()).sendEmailNotification(any(), any(), any(), any());
    }

    private Listing rentedListing(Integer id, String tenantFirstName, String tenantEmail) {
        User tenantUser = new User();
        tenantUser.setEmail(tenantEmail);
        Tenant tenant = new Tenant(tenantFirstName, "Tenant", "1234567890");
        tenant.setUser(tenantUser);

        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", id);
        listing.setTenant(tenant);
        return listing;
    }

    @Test
    @DisplayName("Should clean up tenant profile and notifications when target is a tenant")
    void deleteUserAsAdmin_tenantFootprintCleaned() {
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 30);
        tenant.setUser(targetUser);
        targetUser.setTenant(tenant);

        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(adminUser));
        when(userService.getUser(4)).thenReturn(targetUser);

        userApplicationService.deleteUserAsAdmin(4);

        verify(tenantService).prepareTenantForDeletion(tenant);
        verify(notificationService).deleteNotificationsForUser(4);
        verify(userService).deleteUser(4);
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Should clean up notifications on self account deletion")
    void deleteCurrentUserAccount_cleansUpNotificationsAndDeletes() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(targetUser));
        when(passwordEncoder.matches("rawPassword123", "encodedPassword123")).thenReturn(true);

        AccountDeletionRequest request = new AccountDeletionRequest();
        request.setPassword("rawPassword123");
        request.setConfirmationPhrase("DELETE MY ACCOUNT");

        userApplicationService.deleteCurrentUserAccount(request);

        verify(notificationService).deleteNotificationsForUser(4);
        verify(userService).deleteUser(4);
        verify(emailService).sendAccountDeletionEmail("testuser44new5@gmail.com", targetUser, "selfDeleted");
        verify(sessionRegistry).getAllPrincipals();
        assertThat(targetUser.getNotifications()).isEmpty();
    }

    @Test
    @DisplayName("Should not delete anything when rented listings block self account deletion")
    void deleteCurrentUserAccount_blockedByRentedListings() {
        when(userService.getCurrentUserOptional()).thenReturn(Optional.of(targetUser));
        when(passwordEncoder.matches("rawPassword123", "encodedPassword123")).thenReturn(true);
        doThrow(new IllegalStateException("Rented listings"))
                .when(listingService).validateNoRentedListings(targetUser);

        AccountDeletionRequest request = new AccountDeletionRequest();
        request.setPassword("rawPassword123");
        request.setConfirmationPhrase("DELETE MY ACCOUNT");

        assertThatThrownBy(() -> userApplicationService.deleteCurrentUserAccount(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Rented listings");

        verify(listingService, never()).deleteAllListingsForOwner(any());
        verify(userService, never()).deleteUser(anyInt());
        verifyNoInteractions(notificationService, emailService, sessionRegistry);
    }
}
