package gr.hua.dit.dras.services.infrastructure;

/* imports */
import gr.hua.dit.dras.dto.ContactForm;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.User;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import gr.hua.dit.dras.services.domain.NotificationService;
import org.springframework.context.annotation.Lazy;

@Service
public class EmailService {

    private final JavaMailSender mailSender;
    private final SpringTemplateEngine templateEngine;
    private final NotificationService notificationService;

    @Value("${app.public-url}")
    private String publicUrl;

    @Value("${spring.mail.username:}")
    private String mailUsername = "configured";

    @Value("${spring.mail.password:}")
    private String mailPassword = "configured";

    public EmailService(
            JavaMailSender mailSender,
            SpringTemplateEngine templateEngine,
            @Lazy NotificationService notificationService
    ) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.notificationService = notificationService;
    }

    public boolean isMailConfigured() {
        return mailUsername != null && !mailUsername.trim().isEmpty()
                && mailPassword != null && !mailPassword.trim().isEmpty();
    }

    public void setMailCredentials(String username, String password) {
        this.mailUsername = username;
        this.mailPassword = password;
    }

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private void sendHtmlEmail(
            String to,
            String subject,
            String template,
            Context context,
            String emailType
    ) {
        try {
            log.debug("Attempting to send email [type={}] to [{}]", emailType, to);

            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper =
                    new MimeMessageHelper(mimeMessage, true, "UTF-8");

            context.setVariable("publicUrl", publicUrl);
            String htmlContent = templateEngine.process(template, context);

            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlContent, true);

            // Mirror email as an in-app notification regardless of email delivery success
            try {
                notificationService.createNotificationByEmail(
                        to,
                        subject,
                        resolveNotificationMessage(emailType, subject, context)
                );
            } catch (Exception notifEx) {
                log.warn("Failed to create in-app notification [type={}] to [{}]: {}", emailType, to, notifEx.getMessage());
            }

            if (!isMailConfigured()) {
                log.info("SMTP credentials not configured. In-app notification created; skipping email dispatch [type={}] to [{}]", emailType, to);
                return;
            }

            mailSender.send(mimeMessage);
            log.info("Email sent successfully [type={}] to [{}]", emailType, to);

        } catch (MailException | MessagingException e) {
            log.warn("Failed to send email [type={}] to [{}]: {}",
                    emailType, to, e.getMessage(), e);
        }
    }

    private String resolveNotificationMessage(String emailType, String subject, Context context) {
        String listingLabel = resolveListingLabel(context);
        return switch (emailType) {
            case "welcome" -> "Welcome to Dynamic Rent Adjustment System!";
            case "tenantApproval" -> listingLabel != null
                    ? "Your application for listing " + listingLabel + " has been approved."
                    : "Your listing application has been approved.";
            case "ownerCreated" -> listingLabel != null
                    ? "Your new listing " + listingLabel + " was successfully created and is now pending admin approval."
                    : "Your new listing was successfully created and is now pending admin approval.";
            case "adminApproved" -> listingLabel != null
                    ? "Great news! Your listing " + listingLabel + " has been approved by the administrator and is now live."
                    : "Great news! Your listing has been approved by the administrator and is now live.";
            case "adminRejected" -> listingLabel != null
                    ? "Unfortunately, your listing " + listingLabel + " has been rejected by the administrator."
                    : "Unfortunately, your listing has been rejected by the administrator.";
            case "accountRestored" -> "Great news! Your account access has been restored by the administrator.";
            case "accountDisabled" -> "Your account access has been disabled by the administrator.";
            case "ownerRejectedApplication" -> listingLabel != null
                    ? "Your application for listing " + listingLabel + " has been rejected by the listing owner."
                    : "Your application has been rejected by the listing owner.";
            case "listingDeleted" -> listingLabel != null
                    ? "Your listing " + listingLabel + " has been successfully deleted."
                    : "Your listing has been successfully deleted.";
            case "listingRentedToSomeoneElse" -> listingLabel != null
                    ? "The listing you applied for, " + listingLabel + ", has been rented to someone else."
                    : "A listing you applied for has been rented to someone else.";
            case "rentalEndedByOwner" -> listingLabel != null
                    ? "Your rental of listing " + listingLabel + " has been ended by the listing owner."
                    : "Your rental has been ended by the listing owner.";
            case "rentalListingRemoved" -> listingLabel != null
                    ? "The listing you were renting, " + listingLabel
                            + ", has been removed from the platform, so your rental has ended."
                    : "The listing you were renting has been removed from the platform, so your rental has ended.";
            case "userDetailsChanged" -> resolveUserDetailsChangedMessage(context);
            case "adminDeleted" -> "Your account has been deleted by an administrator.";
            case "selfDeleted", "accountDeleted" -> "Your account has been deleted. We hope to see you again.";
            case "passwordResetCode" -> "A 6-digit confirmation code was requested to reset your password.";
            case "listingResubmittedAdmin" -> listingLabel != null
                    ? "A previously rejected listing " + listingLabel + " has been updated and re-submitted for approval."
                    : "A previously rejected listing has been updated and re-submitted for approval.";
            default -> subject;
        };
    }

    private String resolveListingLabel(Context context) {
        Object listingVariable = context.getVariable("listing");
        if (!(listingVariable instanceof Listing listing)) {
            return null;
        }
        String title = listing.getTitle();
        Integer id = listing.getId();
        boolean hasTitle = title != null && !title.isBlank();
        if (hasTitle && id != null) {
            return "\"" + title.trim() + "\" (ID " + id + ")";
        }
        if (hasTitle) {
            return "\"" + title.trim() + "\"";
        }
        if (id != null) {
            return "ID " + id;
        }
        return null;
    }

    private String resolveUserDetailsChangedMessage(Context context) {
        boolean usernameChanged = Boolean.TRUE.equals(context.getVariable("usernameChanged"));
        boolean emailChanged = Boolean.TRUE.equals(context.getVariable("emailChanged"));
        if (usernameChanged && emailChanged) {
            return "Your username and email address have been updated.";
        }
        if (usernameChanged) {
            return "Your username has been updated.";
        }
        if (emailChanged) {
            return "Your email address has been updated.";
        }
        return "Your account details have been updated successfully.";
    }

    public void sendWelcomeEmail(String recipientEmail, User user) {

        Context context = new Context();
        context.setVariable("username", user.getUsername());

        sendHtmlEmail(
                recipientEmail,
                "Welcome to Our Platform!",
                "email/new-user-welcome.html",
                context,
                "welcome"
        );
    }

    public void sendPasswordResetCodeEmail(String recipientEmail, User user, String resetCode) {

        Context context = new Context();
        context.setVariable("username", user.getUsername());
        context.setVariable("resetCode", resetCode);

        sendHtmlEmail(
                recipientEmail,
                "Your DRAS Password Reset Code",
                "email/password-reset-code.html",
                context,
                "passwordResetCode"
        );
    }

    public void sendEmailNotification(
            String to, String name, Listing listing, String emailType) {

        Context context = new Context();
        context.setVariable("name", name);
        context.setVariable("listing", listing);
        context.setVariable("emailType", emailType);

        String subject;
        String template;

        switch (emailType) {
            case "tenantApproval":
                subject = "Your listing application has been approved";
                template = "email/application-approved.html";
                break;
            case "ownerCreated":
                subject = "Your listing has been submitted for approval";
                template = "email/listing-created.html";
                break;
            case "adminApproved":
                subject = "Your listing has been approved by the administrator";
                template = "email/listing-approved-admin.html";
                break;
            case "adminRejected":
                subject = "Your listing has been rejected by the administrator";
                template = "email/listing-rejected-admin.html";
                break;
            case "ownerRejectedApplication":
                subject = "Your application has been rejected by the listing owner";
                template = "email/application-rejected-owner.html";
                break;
            case "listingRentedToSomeoneElse":
                subject = "A listing you applied for has been rented";
                template = "email/listing-rented-to-someone-else.html";
                break;
            case "rentalEndedByOwner":
                subject = "Your rental has been ended by the listing owner";
                template = "email/rental-ended.html";
                break;
            case "rentalListingRemoved":
                subject = "The listing you were renting has been removed";
                template = "email/rental-ended.html";
                break;
            case "listingResubmittedAdmin":
                subject = "A rejected listing has been edited and re-submitted for approval";
                template = "email/listing-resubmitted-admin.html";
                break;
            default:
                log.error("Unsupported email type requested: {}", emailType);
                throw new IllegalArgumentException("Unsupported email type: " + emailType);
        }

        sendHtmlEmail(to, subject, template, context, emailType);
    }

    public void sendUserDetailsChangedEmail(
            String to,
            String newUsername,
            String newEmail,
            String oldUsername,
            String oldEmail,
            boolean usernameChanged,
            boolean emailChanged
    ) {

        Context context = new Context();
        context.setVariable("username", newUsername);
        context.setVariable("newUsername", newUsername);
        context.setVariable("oldUsername", oldUsername);
        context.setVariable("newEmail", newEmail);
        context.setVariable("oldEmail", oldEmail);
        context.setVariable("usernameChanged", usernameChanged);
        context.setVariable("emailChanged", emailChanged);

        sendHtmlEmail(
                to,
                "Your account details have been updated",
                "email/user-details-edited.html",
                context,
                "userDetailsChanged"
        );
    }

    public void sendListingDeletionEmail(String to, Listing listing) {

        Context context = new Context();
        context.setVariable("listing", listing);
        context.setVariable("name",
                listing.getOwner().getUser().getUsername());

        sendHtmlEmail(
                to,
                "Your Listing Has Been Deleted",
                "email/listing-deleted.html",
                context,
                "listingDeleted"
        );
    }

    public void sendAccountDeletionEmail(String recipientEmail, User user, String emailType) {

        Context context = new Context();
        context.setVariable("username", user.getUsername());
        context.setVariable("emailType", emailType);

        sendHtmlEmail(
                recipientEmail,
                "Your Account Has Been Deleted",
                "email/user-account-deleted.html",
                context,
                emailType
        );
    }

    public void sendAccountRestoredEmail(String recipientEmail, User user) {

        Context context = new Context();
        context.setVariable("username", user.getUsername());

        sendHtmlEmail(
                recipientEmail,
                "Your Account Access Has Been Restored",
                "email/account-restored.html",
                context,
                "accountRestored"
        );
    }

    public void sendAccountDisabledEmail(String recipientEmail, User user) {

        Context context = new Context();
        context.setVariable("username", user.getUsername());

        sendHtmlEmail(
                recipientEmail,
                "Your Account Access Has Been Disabled",
                "email/account-disabled.html",
                context,
                "accountDisabled"
        );
    }

    public boolean sendContactUsEmail(ContactForm contactForm) {

        String to = "dras.system@gmail.com";

        /* Prepare Thymeleaf context */
        Context context = new Context();
        context.setVariable("contactForm", contactForm);
        context.setVariable("name", contactForm.getName());
        context.setVariable("email", contactForm.getEmail());
        context.setVariable("subject", contactForm.getSubject());
        context.setVariable("message", contactForm.getMessage());

        try {
            log.debug("Attempting to send email [type={}] to [{}]", "contactForm", to);

            /* Create MIME email */
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper =
                    new MimeMessageHelper(mimeMessage, true, "UTF-8");

            /* Process HTML template */
            String htmlContent = templateEngine.process(
                    "email/contact-us.html", context);

            helper.setTo(to);
            String sanitizedSubject = contactForm.getSubject() != null ?
                    contactForm.getSubject().replaceAll("[\\r\\n]", "") : "";
            helper.setSubject("Contact Form: " + sanitizedSubject);
            helper.setText(htmlContent, true); // HTML content
            if (contactForm.getEmail() != null && !contactForm.getEmail().trim().isEmpty()) {
                helper.setReplyTo(
                        contactForm.getEmail().replaceAll("[\\r\\n]", "")
                ); // reply directly to sender
            }

            if (!isMailConfigured()) {
                log.warn("SMTP credentials not configured (MAIL_USERNAME/MAIL_PASSWORD are empty). Simulating successful contact form dispatch to [{}]", to);
                return true;
            }

            mailSender.send(mimeMessage);

            log.info("Email sent successfully [type={}] to [{}]", "contactForm", to);
            return true;
        } catch (MessagingException | MailException e) {
            log.warn("Failed to send email [type={}] to [{}]: {}",
                    "contactForm", to, e.getMessage(), e);
            return false;
        }
    }

}
