package gr.hua.dit.dras.controllers;

/* imports */
import gr.hua.dit.dras.dto.ContactForm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/")
public class HomeController {

    private static final int MAX_CONTACT_MESSAGES_PER_IP = 5;
    private static final long CONTACT_WINDOW_MS = 60 * 60 * 1000L;
    private static final long RATE_LIMIT_MAP_MAX_SIZE = 10000L;

    private final EmailService emailService;
    private final ConcurrentHashMap<String, AttemptWindow> contactAttempts = new ConcurrentHashMap<>();

    public HomeController(EmailService emailService) {
        this.emailService = emailService;
    }

    private static final class AttemptWindow {
        int count;
        final long windowStartMs;

        AttemptWindow(long now) {
            this.count = 1;
            this.windowStartMs = now;
        }
    }

    private String clientIp(HttpServletRequest request) {
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null) {
            realIp = realIp.trim();
            if (!realIp.isEmpty()) {
                return realIp;
            }
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty()) {
                return first;
            }
        }

        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr.trim();
    }

    private boolean isContactRateLimited(String ip) {
        long now = System.currentTimeMillis();
        AttemptWindow window = contactAttempts.get(ip);
        return window != null
                && now - window.windowStartMs <= CONTACT_WINDOW_MS
                && window.count >= MAX_CONTACT_MESSAGES_PER_IP;
    }

    private void recordContactAttempt(String ip) {
        if (contactAttempts.size() >= RATE_LIMIT_MAP_MAX_SIZE) {
            long now = System.currentTimeMillis();
            contactAttempts.entrySet()
                    .removeIf(entry -> now - entry.getValue().windowStartMs > CONTACT_WINDOW_MS);
            if (contactAttempts.size() >= RATE_LIMIT_MAP_MAX_SIZE) {
                contactAttempts.clear();
            }
        }
        long now = System.currentTimeMillis();
        contactAttempts.compute(ip, (key, existing) -> {
            if (existing == null || now - existing.windowStartMs > CONTACT_WINDOW_MS) {
                return new AttemptWindow(now);
            }
            existing.count++;
            return existing;
        });
    }

    @PostMapping("/contact/send")
    public ResponseEntity<?> sendContactMessage(
            @Valid @RequestBody ContactForm contactForm,
            BindingResult bindingResult,
            HttpServletRequest request
    ) {
        String ip = clientIp(request);
        if (isContactRateLimited(ip)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                    "error", "Too many messages. Please try again later."
            ));
        }

        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "Validation failed",
                "details", bindingResult.getAllErrors().stream()
                        .map(e -> e.getDefaultMessage())
                        .toList()
            ));
        }

        recordContactAttempt(ip);

        try {
            boolean success = emailService.sendContactUsEmail(contactForm);
            if (success) {
                return ResponseEntity.ok().build();
            } else {
                return ResponseEntity.internalServerError().body(Map.of(
                    "error", "Failed to send message. Please try again."
                ));
            }
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of(
                "error", "Failed to send message. Please try again."
            ));
        }
    }
}
