package gr.hua.dit.dras.services.infrastructure;

import gr.hua.dit.dras.dto.ContactForm;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.services.domain.NotificationService;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailServiceTest {

    @Mock
    private JavaMailSender mailSender;

    @Mock
    private NotificationService notificationService;

    private EmailService emailService;

    @BeforeEach
    void setUp() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix("");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(false);

        SpringTemplateEngine templateEngine = new SpringTemplateEngine();
        templateEngine.setTemplateResolver(resolver);

        emailService = new EmailService(mailSender, templateEngine, notificationService);
        ReflectionTestUtils.setField(emailService, "publicUrl", "http://localhost:5173");
    }

    private MimeMessage newMimeMessage() {
        return new MimeMessage(Session.getInstance(new Properties()));
    }

    private String extractHtml(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof String text) {
            return text;
        }
        if (content instanceof InputStream input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (content instanceof Multipart multipart) {
            StringBuilder html = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                html.append(extractHtml(multipart.getBodyPart(i)));
            }
            return html.toString();
        }
        return "";
    }

    private User user(String username, String email) {
        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        return user;
    }

    private Listing listing(Owner owner) {
        Listing listing = new Listing();
        listing.setTitle("Sunny Flat");
        listing.setSubtitle("Near center");
        listing.setDescription("Bright apartment");
        listing.setAddress("Athens");
        listing.setFloor(3);
        listing.setBedrooms(2);
        listing.setBathrooms(1);
        listing.setSizeM2(80);
        listing.setPrice(950);
        listing.setPricePerM2(12);
        listing.setPropertyType(PropertyType.APARTMENT);
        listing.setRentalDuration(RentalDuration.LONG_TERM);
        listing.setYearBuilt(2007);
        listing.setRejectionReason("Missing documents");
        listing.setOwner(owner);
        ReflectionTestUtils.setField(listing, "id", 42);
        return listing;
    }

    @Test
    @DisplayName("Should successfully render contact-us template and send email without SpEL errors")
    void sendContactUsEmail_rendersTemplateSuccessfully() throws Exception {
        ContactForm form = new ContactForm();
        form.setName("Jane Smith");
        form.setEmail("jane.smith@example.com");
        form.setSubject("Question about listing");
        form.setMessage("I would like to know if pets are allowed.");

        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        boolean result = emailService.sendContactUsEmail(form);

        assertThat(result).isTrue();
        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane Smith", "jane.smith@example.com", "Question about listing");
        assertThat(html).contains("I would like to know if pets are allowed.");
        verify(mailSender).send(mimeMessage);
    }

    @Test
    @DisplayName("Should simulate success without throwing exception when mail credentials are not configured")
    void sendContactUsEmail_unconfiguredCredentials_simulatesSuccess() {
        emailService.setMailCredentials("", "");
        ContactForm form = new ContactForm();
        form.setName("Jane Smith");
        form.setEmail("jane.smith@example.com");
        form.setSubject("Question about listing");
        form.setMessage("I would like to know if pets are allowed.");

        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        boolean result = emailService.sendContactUsEmail(form);

        assertThat(result).isTrue();
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Should return false and log warning when mail sender throws exception")
    void sendContactUsEmail_mailException_returnsFalse() {
        emailService.setMailCredentials("dras.system@gmail.com", "secret");
        ContactForm form = new ContactForm();
        form.setName("Jane Smith");
        form.setEmail("jane.smith@example.com");
        form.setSubject("Question about listing");
        form.setMessage("I would like to know if pets are allowed.");

        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);
        doThrow(new org.springframework.mail.MailAuthenticationException("Auth failed"))
                .when(mailSender).send(any(MimeMessage.class));

        boolean result = emailService.sendContactUsEmail(form);

        assertThat(result).isFalse();
    }

    @Test
    @DisplayName("Should render and send account disabled email with matching notification")
    void sendAccountDisabledEmail_rendersTemplateAndCreatesNotification() throws Exception {
        User user = user("Jane", "jane@example.com");
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendAccountDisabledEmail("jane@example.com", user);

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane", "Account Access Disabled");
        assertThat(html).contains("contact the administrator", "dras.system@gmail.com");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Your Account Access Has Been Disabled",
                "Your account access has been disabled by the administrator."
        );
    }

    @Test
    @DisplayName("Should render and send account restored email with matching notification")
    void sendAccountRestoredEmail_rendersTemplateAndCreatesNotification() throws Exception {
        User user = user("Jane", "jane@example.com");
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendAccountRestoredEmail("jane@example.com", user);

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane", "http://localhost:5173/login");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Your Account Access Has Been Restored",
                "Great news! Your account access has been restored by the administrator."
        );
    }

    @Test
    @DisplayName("Should create admin deletion notification for adminDeleted email type")
    void sendAccountDeletionEmail_adminDeletedCreatesMatchingNotification() throws Exception {
        User user = user("Jane", "jane@example.com");
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendAccountDeletionEmail("jane@example.com", user, "adminDeleted");

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane", "Admin Initiated Account Deletion");
        assertThat(html).contains("contact the administrator");
        assertThat(html).doesNotContain("welcome to register a new account");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Your Account Has Been Deleted",
                "Your account has been deleted by an administrator."
        );
    }

    @Test
    @DisplayName("Should create self deletion notification for selfDeleted email type")
    void sendAccountDeletionEmail_selfDeletedCreatesMatchingNotification() throws Exception {
        User user = user("Jane", "jane@example.com");
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendAccountDeletionEmail("jane@example.com", user, "selfDeleted");

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane", "Account Deletion Request");
        assertThat(html).contains("welcome to register a new account");
        assertThat(html).doesNotContain("contact the administrator");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Your Account Has Been Deleted",
                "Your account has been deleted. We hope to see you again."
        );
    }

    @Test
    @DisplayName("Should render welcome email with username and login link")
    void sendWelcomeEmail_rendersTemplateAndCreatesNotification() throws Exception {
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendWelcomeEmail("jane@example.com", user("Jane", "jane@example.com"));

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane");
        assertThat(html).contains("http://localhost:5173/login");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Welcome to Our Platform!",
                "Welcome to Dynamic Rent Adjustment System!"
        );
    }

    @Test
    @DisplayName("Should render password reset email with username and reset code")
    void sendPasswordResetCodeEmail_rendersTemplateAndCreatesNotification() throws Exception {
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendPasswordResetCodeEmail("jane@example.com", user("Jane", "jane@example.com"), "482913");

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("Jane", "482913");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "jane@example.com",
                "Your DRAS Password Reset Code",
                "A 6-digit confirmation code was requested to reset your password."
        );
    }

    @Test
    @DisplayName("Should render user details changed email with recipient greeting")
    void sendUserDetailsChangedEmail_rendersTemplateAndCreatesNotification() throws Exception {
        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendUserDetailsChangedEmail(
                "new@example.com",
                "NewName",
                "new@example.com",
                "OldName",
                "old@example.com",
                true,
                true
        );

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("NewName", "OldName", "old@example.com");
        assertThat(html).contains("http://localhost:5173/profile");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "new@example.com",
                "Your account details have been updated",
                "Your username and email address have been updated."
        );
    }

    @Test
    @DisplayName("Should render listing deleted email with owner greeting")
    void sendListingDeletionEmail_rendersTemplateAndCreatesNotification() throws Exception {
        Owner owner = new Owner("John", "Owner", "+30123456789", false);
        owner.setUser(user("johnowner", "owner@example.com"));
        Listing listing = listing(owner);

        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendListingDeletionEmail("owner@example.com", listing);

        String html = extractHtml(mimeMessage);
        assertThat(html).contains("johnowner", "Sunny Flat");
        verify(mailSender).send(mimeMessage);
        verify(notificationService).createNotificationByEmail(
                "owner@example.com",
                "Your Listing Has Been Deleted",
                "Your listing \"Sunny Flat\" (ID 42) has been successfully deleted."
        );
    }

    @Test
    @DisplayName("Should render all listing notification emails with recipient")
    void sendEmailNotification_allTypesRenderTemplateAndCreateNotification() throws Exception {
        Owner owner = new Owner("John", "Owner", "+30123456789", false);
        owner.setUser(user("johnowner", "owner@example.com"));
        Listing listing = listing(owner);

        List<MimeMessage> messages = new ArrayList<>();
        when(mailSender.createMimeMessage()).thenAnswer(invocation -> {
            MimeMessage message = newMimeMessage();
            messages.add(message);
            return message;
        });

        String[] types = {
                "tenantApproval",
                "ownerCreated",
                "adminApproved",
                "adminRejected",
                "ownerRejectedApplication",
                "listingRentedToSomeoneElse",
                "rentalEndedByOwner",
                "rentalListingRemoved",
                "listingResubmittedAdmin"
        };
        String[] expectedPaths = {
                "/my-applications",
                "/my-listings",
                "/my-listings",
                "/my-listings",
                "/my-applications",
                "/my-applications",
                "/my-applications",
                "/my-applications",
                "/admin/approvals"
        };
        String[] expectedMessages = {
                "Your application for listing \"Sunny Flat\" (ID 42) has been approved.",
                "Your new listing \"Sunny Flat\" (ID 42) was successfully created and is now pending admin approval.",
                "Great news! Your listing \"Sunny Flat\" (ID 42) has been approved by the administrator and is now live.",
                "Unfortunately, your listing \"Sunny Flat\" (ID 42) has been rejected by the administrator.",
                "Your application for listing \"Sunny Flat\" (ID 42) has been rejected by the listing owner.",
                "The listing you applied for, \"Sunny Flat\" (ID 42), has been rented to someone else.",
                "Your rental of listing \"Sunny Flat\" (ID 42) has been ended by the listing owner.",
                "The listing you were renting, \"Sunny Flat\" (ID 42), has been removed from the platform, so your rental has ended.",
                "A previously rejected listing \"Sunny Flat\" (ID 42) has been updated and re-submitted for approval."
        };

        for (String type : types) {
            emailService.sendEmailNotification("recipient@example.com", "Recipient Name", listing, type);
        }

        assertThat(messages).hasSize(types.length);
        for (int i = 0; i < types.length; i++) {
            MimeMessage message = messages.get(i);
            String html = extractHtml(message);
            assertThat(html).contains("Recipient Name", "Sunny Flat", "Near center", "Bright apartment", "12 €/m²");
            assertThat(html).contains("http://localhost:5173" + expectedPaths[i]);
            assertThat(html).doesNotContain("Images:");
            verify(mailSender).send(message);
        }

        ArgumentCaptor<String> notificationMessage = ArgumentCaptor.forClass(String.class);
        verify(notificationService, times(types.length)).createNotificationByEmail(
                eq("recipient@example.com"),
                anyString(),
                notificationMessage.capture()
        );
        assertThat(notificationMessage.getAllValues()).containsExactly(expectedMessages);
    }

    @Test
    @DisplayName("Should explain why the rental ended with only the matching text")
    void rentalEndedEmail_rendersOnlyMatchingReason() throws Exception {
        Owner owner = new Owner("John", "Owner", "+30123456789", false);
        owner.setUser(user("johnowner", "owner@example.com"));
        Listing listing = listing(owner);
        String endedByOwner = "by the property owner";
        String listingRemoved = "from the platform, so your rental has ended";

        MimeMessage ownerMessage = newMimeMessage();
        MimeMessage removedMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(ownerMessage, removedMessage);

        emailService.sendEmailNotification("tenant@example.com", "Jane Tenant", listing, "rentalEndedByOwner");
        emailService.sendEmailNotification("tenant@example.com", "Jane Tenant", listing, "rentalListingRemoved");

        assertThat(extractHtml(ownerMessage)).contains(endedByOwner).doesNotContain(listingRemoved);
        assertThat(extractHtml(removedMessage)).contains(listingRemoved).doesNotContain(endedByOwner);
        assertThat(ownerMessage.getSubject()).isEqualTo("Your rental has been ended by the listing owner");
        assertThat(removedMessage.getSubject()).isEqualTo("The listing you were renting has been removed");
    }

    @Test
    @DisplayName("Should not render subtitle row for blank subtitle")
    void listingEmail_blankSubtitleDoesNotRenderRow() throws Exception {
        Owner owner = new Owner("John", "Owner", "+30123456789", false);
        owner.setUser(user("johnowner", "owner@example.com"));
        Listing listing = listing(owner);
        listing.setSubtitle("   ");

        MimeMessage mimeMessage = newMimeMessage();
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendEmailNotification("owner@example.com", "John Owner", listing, "ownerCreated");

        String html = extractHtml(mimeMessage);
        assertThat(html).doesNotContain("Subtitle:");
        assertThat(html).contains("Description:", "Bright apartment");
    }
}
