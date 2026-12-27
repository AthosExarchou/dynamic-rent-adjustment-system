package gr.hua.dit.dras.services.application;

/* imports */
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Notification;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.model.enums.RentalStatus;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.NotificationRepository;
import gr.hua.dit.dras.repositories.OwnerRepository;
import gr.hua.dit.dras.repositories.TenantRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Not transactional on purpose: the tenant is notified after the deletion commits,
 * and a test that rolls back would never reach that code.
 */
@SpringBootTest
class RentalEndedNotificationIntegrationTest {

    @Autowired
    private UserApplicationService userApplicationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OwnerRepository ownerRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private ListingRepository listingRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private TransactionTemplate transaction;
    private Integer adminId;
    private Integer ownerUserId;
    private Integer tenantUserId;
    private Integer tenantId;
    private Integer listingId;

    @BeforeEach
    void createRental() {
        when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));

        transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            adminId = userRepository.save(createUser("rental_end_admin")).getId();

            User ownerUser = userRepository.save(createUser("rental_end_owner"));
            ownerUserId = ownerUser.getId();
            Owner owner = new Owner("Rental", "Owner", "6600000001", false);
            owner.setUser(ownerUser);
            ownerRepository.save(owner);

            User tenantUser = userRepository.save(createUser("rental_end_tenant"));
            tenantUserId = tenantUser.getId();
            Tenant tenant = new Tenant("Rental", "Tenant", "6600000002");
            tenant.setUser(tenantUser);
            tenantId = tenantRepository.save(tenant).getId();

            Listing listing = new Listing();
            listing.setTitle("Rented home");
            listing.setDescription("Description");
            listing.setPrice(500);
            listing.setPricePerM2(10);
            listing.setAddress("Test address");
            listing.setSizeM2(50);
            listing.setPropertyType(PropertyType.APARTMENT);
            listing.setRentalDuration(RentalDuration.LONG_TERM);
            listing.setOwner(owner);
            listing.setStatus(ListingStatus.RENTED);
            listing.setTenant(tenant);
            listingId = listingRepository.save(listing).getId();
            tenant.setListing(listing);
            tenant.setRentalStatus(RentalStatus.RENTING);
        });
    }

    @AfterEach
    void removeData() {
        SecurityContextHolder.clearContext();
        transaction.executeWithoutResult(status -> {
            notificationRepository.deleteAllByUserId(tenantUserId);
            listingRepository.findById(listingId).ifPresent(listing -> {
                if (listing.getTenant() != null) {
                    listing.getTenant().setListing(null);
                    listing.setTenant(null);
                }
                listingRepository.delete(listing);
            });
            listingRepository.flush();
            tenantRepository.findById(tenantId).ifPresent(tenant -> {
                tenant.getUser().setTenant(null);
                tenantRepository.delete(tenant);
            });
            tenantRepository.flush();
            userRepository.findById(ownerUserId).ifPresent(userRepository::delete);
            userRepository.findById(tenantUserId).ifPresent(userRepository::delete);
            userRepository.findById(adminId).ifPresent(userRepository::delete);
        });
    }

    @Test
    @DisplayName("Tenant's notification is saved when an admin deletes the owner of their rented listing")
    void deleteUserAsAdmin_savesTenantNotification() {
        User admin = userRepository.findById(adminId).orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                admin.getEmail(), "n/a", List.of(new SimpleGrantedAuthority("ADMIN"))));

        userApplicationService.deleteUserAsAdmin(ownerUserId);

        assertThat(userRepository.findById(ownerUserId)).isEmpty();
        assertThat(listingRepository.findById(listingId)).isEmpty();

        List<Notification> notifications =
                notificationRepository.findByUser_IdOrderByCreatedAtDesc(tenantUserId);
        assertThat(notifications).hasSize(1);
        assertThat(notifications.get(0).getTitle()).isEqualTo("The listing you were renting has been removed");
        assertThat(notifications.get(0).getMessage()).isEqualTo(
                "The listing you were renting, \"Rented home\" (ID " + listingId
                        + "), has been removed from the platform, so your rental has ended.");
    }

    private User createUser(String username) {
        User user = new User(username, username + "@test.com", "ValidPassword123!");
        user.setPasswordChangedAt(LocalDateTime.now());
        return user;
    }
}
