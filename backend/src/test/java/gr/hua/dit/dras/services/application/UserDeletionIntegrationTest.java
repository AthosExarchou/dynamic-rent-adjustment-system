package gr.hua.dit.dras.services.application;

/* imports */
import gr.hua.dit.dras.dto.AccountDeletionRequest;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.ListingApplication;
import gr.hua.dit.dras.entities.Notification;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.PasswordResetToken;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.model.enums.RentalStatus;
import gr.hua.dit.dras.repositories.ListingApplicationRepository;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.NotificationRepository;
import gr.hua.dit.dras.repositories.OwnerRepository;
import gr.hua.dit.dras.repositories.PasswordResetTokenRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.repositories.TenantRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class UserDeletionIntegrationTest {

    private static final String RAW_PASSWORD = "ValidPassword123!";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private UserApplicationService userApplicationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private OwnerRepository ownerRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private ListingRepository listingRepository;

    @Autowired
    private ListingApplicationRepository listingApplicationRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private EmailService emailService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Admin can delete user who owns listings and rents another listing")
    void deleteUserAsAdmin_ownerAndTenantWithListingsAndRental() {
        String suffix = String.format("%06d", Math.abs(System.nanoTime()) % 1_000_000L);

        User admin = createUser("admin_del_" + suffix, "admin_del_" + suffix + "@test.com");
        userRepository.saveAndFlush(admin);

        User target = createUser("target_del_" + suffix, "target_del_" + suffix + "@test.com");
        userRepository.saveAndFlush(target);

        Owner targetOwner = new Owner("Target", "Owner", "11" + suffix, false);
        targetOwner.setUser(target);
        ownerRepository.saveAndFlush(targetOwner);
        target.setOwner(targetOwner);
        userRepository.saveAndFlush(target);

        Tenant targetTenant = new Tenant("Target", "Tenant", "22" + suffix);
        targetTenant.setUser(target);
        tenantRepository.saveAndFlush(targetTenant);
        target.setTenant(targetTenant);
        userRepository.saveAndFlush(target);

        Listing ownedListing = createListing("Owned listing " + suffix, targetOwner);
        listingRepository.saveAndFlush(ownedListing);

        User otherUser = createUser("other_del_" + suffix, "other_del_" + suffix + "@test.com");
        userRepository.saveAndFlush(otherUser);
        Owner otherOwner = new Owner("Other", "Owner", "33" + suffix, false);
        otherOwner.setUser(otherUser);
        ownerRepository.saveAndFlush(otherOwner);

        Listing rentedListing = createListing("Rented listing " + suffix, otherOwner);
        rentedListing.setStatus(ListingStatus.RENTED);
        rentedListing.setTenant(targetTenant);
        listingRepository.saveAndFlush(rentedListing);
        targetTenant.setListing(rentedListing);
        targetTenant.setRentalStatus(RentalStatus.RENTING);
        tenantRepository.saveAndFlush(targetTenant);

        Listing appliedListing = createListing("Applied listing " + suffix, otherOwner);
        listingRepository.saveAndFlush(appliedListing);
        target.addFavouriteListing(appliedListing);
        userRepository.saveAndFlush(target);

        ListingApplication application = targetTenant.applyToListing(appliedListing, "Please consider me");
        assertThat(application).isNotNull();
        listingApplicationRepository.saveAndFlush(application);
        tenantRepository.saveAndFlush(targetTenant);

        PasswordResetToken resetToken = new PasswordResetToken(
                suffix, target, LocalDateTime.now().plusMinutes(30));
        passwordResetTokenRepository.saveAndFlush(resetToken);

        Notification notification = new Notification();
        notification.setUser(target);
        notification.setTitle("Account notice");
        notification.setMessage("Test notification");
        notificationRepository.saveAndFlush(notification);

        Integer targetId = target.getId();
        Integer ownedListingId = ownedListing.getId();
        Integer rentedListingId = rentedListing.getId();
        Integer appliedListingId = appliedListing.getId();
        Integer applicationId = application.getId();
        Long resetTokenId = resetToken.getId();
        Integer notificationId = notification.getId();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        admin.getEmail(),
                        "n/a",
                        List.of(new SimpleGrantedAuthority("ADMIN"))
                )
        );

        entityManager.clear();
        userApplicationService.deleteUserAsAdmin(targetId);
        entityManager.flush();
        entityManager.clear();

        assertThat(userRepository.findById(targetId)).isEmpty();
        assertThat(passwordResetTokenRepository.findById(resetTokenId)).isEmpty();
        assertThat(notificationRepository.findById(notificationId)).isEmpty();
        assertThat(listingRepository.findById(ownedListingId)).isEmpty();
        assertThat(listingApplicationRepository.findById(applicationId)).isEmpty();

        Listing rented = listingRepository.findById(rentedListingId).orElseThrow();
        assertThat(rented.getTenant()).isNull();
        assertThat(rented.getStatus()).isEqualTo(ListingStatus.APPROVED);

        Listing applied = listingRepository.findById(appliedListingId).orElseThrow();
        assertThat(applied.getApplications()).isEmpty();
        assertThat(applied.getFavouritedByUsers())
                .extracting(User::getId)
                .doesNotContain(targetId);
    }

    @Test
    @DisplayName("Owner cannot delete own account while a listing is rented, and nothing is changed")
    void deleteCurrentUserAccount_blockedByRentedListing() {
        Listing rentedListing = createRentedListing();
        User ownerUser = rentedListing.getOwner().getUser();
        Integer listingId = rentedListing.getId();
        Integer ownerUserId = ownerUser.getId();
        authenticate(ownerUser, "USER");
        entityManager.clear();

        AccountDeletionRequest request = new AccountDeletionRequest();
        request.setPassword(RAW_PASSWORD);
        request.setConfirmationPhrase("DELETE MY ACCOUNT");

        assertThatThrownBy(() -> userApplicationService.deleteCurrentUserAccount(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("\"" + rentedListing.getTitle() + "\" (ID " + listingId + ")")
                .hasMessageContaining("Unassign the tenant");

        entityManager.flush();
        entityManager.clear();

        assertThat(userRepository.findById(ownerUserId)).isPresent();
        Listing unchanged = listingRepository.findById(listingId).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ListingStatus.RENTED);
        assertThat(unchanged.getTenant()).isNotNull();
    }

    @Test
    @DisplayName("Admin can delete an owner with a rented listing, which releases the tenant")
    void deleteUserAsAdmin_ownerWithRentedListing() {
        Listing rentedListing = createRentedListing();
        Integer listingId = rentedListing.getId();
        Integer ownerUserId = rentedListing.getOwner().getUser().getId();
        Integer tenantId = rentedListing.getTenant().getId();

        User admin = createUser("admin_rent_del", "admin_rent_del@test.com");
        userRepository.saveAndFlush(admin);
        authenticate(admin, "ADMIN");
        entityManager.clear();

        userApplicationService.deleteUserAsAdmin(ownerUserId);
        entityManager.flush();
        entityManager.clear();

        assertThat(userRepository.findById(ownerUserId)).isEmpty();
        assertThat(listingRepository.findById(listingId)).isEmpty();
        Tenant released = tenantRepository.findById(tenantId).orElseThrow();
        assertThat(released.getListing()).isNull();
        assertThat(released.getRentalStatus()).isEqualTo(RentalStatus.CANCELED);
    }

    private Listing createRentedListing() {
        String suffix = String.format("%06d", Math.abs(System.nanoTime()) % 1_000_000L);

        User ownerUser = createUser("rent_owner_" + suffix, "rent_owner_" + suffix + "@test.com");
        ownerUser.setPassword(passwordEncoder.encode(RAW_PASSWORD));
        ownerUser.getRoles().add(roleRepository.updateOrInsert(new Role("USER")));
        ownerUser.getRoles().add(roleRepository.updateOrInsert(new Role("OWNER")));
        userRepository.saveAndFlush(ownerUser);
        Owner owner = new Owner("Rent", "Owner", "44" + suffix, false);
        owner.setUser(ownerUser);
        ownerRepository.saveAndFlush(owner);

        User tenantUser = createUser("rent_tenant_" + suffix, "rent_tenant_" + suffix + "@test.com");
        userRepository.saveAndFlush(tenantUser);
        Tenant tenant = new Tenant("Rent", "Tenant", "55" + suffix);
        tenant.setUser(tenantUser);
        tenantRepository.saveAndFlush(tenant);

        Listing listing = createListing("Rented home " + suffix, owner);
        listing.setStatus(ListingStatus.RENTED);
        listing.setTenant(tenant);
        listingRepository.saveAndFlush(listing);
        tenant.setListing(listing);
        tenant.setRentalStatus(RentalStatus.RENTING);
        tenantRepository.saveAndFlush(tenant);
        return listing;
    }

    private void authenticate(User user, String authority) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        user.getEmail(), "n/a", List.of(new SimpleGrantedAuthority(authority))));
    }

    private User createUser(String username, String email) {
        User user = new User(username, email, RAW_PASSWORD);
        user.setPasswordChangedAt(LocalDateTime.now());
        return user;
    }

    private Listing createListing(String title, Owner owner) {
        Listing listing = new Listing();
        listing.setTitle(title);
        listing.setDescription("Description");
        listing.setPrice(500);
        listing.setPricePerM2(10);
        listing.setAddress("Test address");
        listing.setSizeM2(50);
        listing.setPropertyType(PropertyType.APARTMENT);
        listing.setRentalDuration(RentalDuration.LONG_TERM);
        listing.setOwner(owner);
        listing.setStatus(ListingStatus.APPROVED);
        return listing;
    }
}
