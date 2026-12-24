package gr.hua.dit.dras.controllers.auth;

/* imports */
import gr.hua.dit.dras.dto.UserDTO;
import gr.hua.dit.dras.entities.PasswordResetToken;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.model.validation.EmailNormalizer;
import gr.hua.dit.dras.repositories.PasswordResetTokenRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import gr.hua.dit.dras.services.infrastructure.SessionInvalidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestController
@RequestMapping("/auth")
public class RestAuthController {

    private static final Logger log = LoggerFactory.getLogger(RestAuthController.class);

    private static final int MAX_RESET_ATTEMPTS = 5;
    private static final long RESET_WINDOW_MS = 15 * 60 * 1000L;
    private static final int MAX_LOGIN_FAILURES_PER_EMAIL_IP = 10;
    private static final int MAX_LOGIN_FAILURES_PER_IP = 30;
    private static final long LOGIN_WINDOW_MS = 15 * 60 * 1000L;
    private static final long FORGOT_WINDOW_MS = 15 * 60 * 1000L;
    private static final int MAX_FORGOT_PER_EMAIL = 3;
    private static final int MAX_FORGOT_PER_IP = 10;
    private static final long RATE_LIMIT_MAP_MAX_SIZE = 10000L;
    private static final String GENERIC_FORGOT_MESSAGE =
            "If an account with that email exists, a 6-digit confirmation code has been sent.";

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private EmailService emailService;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private SessionRegistry sessionRegistry;

    private final ConcurrentHashMap<String, AttemptWindow> loginFailures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AttemptWindow> forgotByEmail = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AttemptWindow> forgotByIp = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AttemptWindow> resetFailures = new ConcurrentHashMap<>();

    private static final class AttemptWindow {
        int count;
        long windowStartMs;

        AttemptWindow(long now) {
            this.count = 1;
            this.windowStartMs = now;
        }
    }

    private void cleanupExpired(ConcurrentHashMap<String, AttemptWindow> map, long windowMs) {
        if (map.size() < RATE_LIMIT_MAP_MAX_SIZE) {
            return;
        }
        long now = System.currentTimeMillis();
        map.entrySet().removeIf(entry -> now - entry.getValue().windowStartMs > windowMs);
        if (map.size() >= RATE_LIMIT_MAP_MAX_SIZE) {
            map.clear();
        }
    }

    private boolean isRateLimited(ConcurrentHashMap<String, AttemptWindow> map, String key, int max, long windowMs) {
        if (key == null || key.isBlank()) return false;
        long now = System.currentTimeMillis();
        AttemptWindow window = map.get(key);
        if (window == null || now - window.windowStartMs > windowMs) {
            return false;
        }
        return window.count >= max;
    }

    private void recordAttempt(ConcurrentHashMap<String, AttemptWindow> map, String key, long windowMs) {
        if (key == null || key.isBlank()) return;
        cleanupExpired(map, windowMs);
        long now = System.currentTimeMillis();
        map.compute(key, (k, existing) -> {
            if (existing == null || now - existing.windowStartMs > windowMs) {
                return new AttemptWindow(now);
            }
            existing.count++;
            return existing;
        });
    }

    private void clearRateLimit(ConcurrentHashMap<String, AttemptWindow> map, String key) {
        if (key != null) {
            map.remove(key);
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

    private String normalizeEmail(String email) {
        String normalized = EmailNormalizer.normalize(email);
        return normalized == null ? "" : normalized;
    }

    private void invalidateUserSessions(String email) {
        SessionInvalidator.expireAll(sessionRegistry, email);
    }

    @Transactional
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> credentials, HttpServletRequest request) {
        String email = credentials.get("email");
        String password = credentials.get("password");
        String normalizedEmail = normalizeEmail(email);
        String ip = clientIp(request);
        String loginKey = normalizedEmail + "|" + ip;
        String ipKey = "ip|" + ip;

        if (isRateLimited(loginFailures, loginKey, MAX_LOGIN_FAILURES_PER_EMAIL_IP, LOGIN_WINDOW_MS)
                || isRateLimited(loginFailures, ipKey, MAX_LOGIN_FAILURES_PER_IP, LOGIN_WINDOW_MS)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", "Too many failed login attempts. Please try again later."));
        }

        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(normalizedEmail, password));

            User user = userRepository.findByEmail(normalizedEmail).orElse(null);
            if (user != null && !AccountAccess.hasAccess(user)) {
                SessionInvalidator.expireAll(sessionRegistry, user.getEmail());
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of(
                                "error", AccountAccess.REVOKED_MESSAGE,
                                "code", AccountAccess.CODE
                        ));
            }

            // Prevent session fixation: invalidate old session, create new one
            HttpSession oldSession = request.getSession(false);
            if (oldSession != null) {
                oldSession.invalidate();
            }

            SecurityContext sc = SecurityContextHolder.getContext();
            sc.setAuthentication(authentication);
            HttpSession session = request.getSession(true);
            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, sc);
            sessionRegistry.registerNewSession(session.getId(), authentication.getPrincipal());

            // Update lastLogin
            if (user != null) {
                LocalDateTime lastLogin = LocalDateTime.now();
                userRepository.updateLastLogin(user.getId(), lastLogin);
                clearRateLimit(loginFailures, loginKey);
                UserDTO userDto = new UserDTO(user);
                userDto.setLastLogin(lastLogin);
                return ResponseEntity.ok(userDto);
            }
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "User not found after authentication"));
        } catch (AuthenticationException e) {
            recordAttempt(loginFailures, loginKey, LOGIN_WINDOW_MS);
            recordAttempt(loginFailures, ipKey, LOGIN_WINDOW_MS);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid credentials"));
        }
    }

    @Transactional(readOnly = true)
    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String email = authentication.getName();
        User user = userRepository.findByEmail(email).orElse(null);
        if (user != null) {
            if (!AccountAccess.hasAccess(user)) {
                SessionInvalidator.expireAll(sessionRegistry, user.getEmail());
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of(
                                "error", AccountAccess.REVOKED_MESSAGE,
                                "code", AccountAccess.CODE
                        ));
            }
            return ResponseEntity.ok(new UserDTO(user));
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.ok().build();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody Map<String, String> payload, HttpServletRequest request) {
        String email = payload.get("email");
        if (email == null || email.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Email is required."));
        }

        String cleanEmail = normalizeEmail(email);
        String rateLimitEmailKey = normalizeEmail(email);
        String ip = clientIp(request);

        // Always return the same success response to avoid account enumeration.
        // Rate limits are applied silently to the client.
        boolean emailLimited = isRateLimited(forgotByEmail, rateLimitEmailKey, MAX_FORGOT_PER_EMAIL, FORGOT_WINDOW_MS);
        boolean ipLimited = isRateLimited(forgotByIp, ip, MAX_FORGOT_PER_IP, FORGOT_WINDOW_MS);
        recordAttempt(forgotByEmail, rateLimitEmailKey, FORGOT_WINDOW_MS);
        recordAttempt(forgotByIp, ip, FORGOT_WINDOW_MS);
        if (emailLimited || ipLimited) {
            log.warn("Forgot-password request rate-limited (emailLimit={}, ipLimit={})", emailLimited, ipLimited);
            return ResponseEntity.ok(Map.of("message", GENERIC_FORGOT_MESSAGE));
        }

        Optional<User> userOpt = userRepository.findByEmail(cleanEmail);
        if (userOpt.isEmpty()) {
            return ResponseEntity.ok(Map.of("message", GENERIC_FORGOT_MESSAGE));
        }

        User user = userOpt.get();

        boolean isSystem = user.getOwner() != null && user.getOwner().isSystemOwner();
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ADMIN".equals(r.getName()));
        if (isSystem || isAdmin) {
            return ResponseEntity.ok(Map.of("message", GENERIC_FORGOT_MESSAGE));
        }

        SecureRandom random = new SecureRandom();
        int codeNum = 100000 + random.nextInt(900000);
        String resetCode = String.valueOf(codeNum);

        Optional<PasswordResetToken> existingToken = passwordResetTokenRepository.findByUser(user);
        PasswordResetToken resetToken;
        if (existingToken.isPresent()) {
            resetToken = existingToken.get();
            resetToken.setToken(resetCode);
            resetToken.setExpiryDate(LocalDateTime.now().plusMinutes(15));
        } else {
            resetToken = new PasswordResetToken(resetCode, user, LocalDateTime.now().plusMinutes(15));
        }
        passwordResetTokenRepository.save(resetToken);
        clearRateLimit(resetFailures, normalizeEmail(user.getEmail()));

        try {
            emailService.sendPasswordResetCodeEmail(user.getEmail(), user, resetCode);
        } catch (RuntimeException e) {
            log.warn("Failed to send password reset code email for a password reset request", e);
        }
        return ResponseEntity.ok(Map.of("message", GENERIC_FORGOT_MESSAGE));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody Map<String, String> payload) {
        String email = payload.get("email");
        String code = payload.get("code");
        String newPassword = payload.get("newPassword");
        String confirmPassword = payload.get("confirmPassword");

        if (email == null || email.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Email is required."));
        }
        if (code == null || code.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Confirmation code is required."));
        }
        if (newPassword == null || newPassword.isEmpty() || confirmPassword == null || confirmPassword.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "New password and confirmation are required."));
        }

        String cleanEmail = normalizeEmail(email);
        String resetKey = normalizeEmail(email);

        if (isRateLimited(resetFailures, resetKey, MAX_RESET_ATTEMPTS, RESET_WINDOW_MS)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        Optional<User> userOpt = userRepository.findByEmail(cleanEmail);
        if (userOpt.isEmpty()) {
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        User user = userOpt.get();

        boolean isSystem = user.getOwner() != null && user.getOwner().isSystemOwner();
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ADMIN".equals(r.getName()));
        if (isSystem || isAdmin) {
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        String cleanCode = code.trim();
        if (!cleanCode.matches("\\d{6}")) {
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        Optional<PasswordResetToken> tokenOpt = passwordResetTokenRepository.findByUser(user);
        if (tokenOpt.isEmpty()) {
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        PasswordResetToken resetToken = tokenOpt.get();
        if (resetToken.isExpired()) {
            passwordResetTokenRepository.delete(resetToken);
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        if (!resetToken.getToken().equals(cleanCode)) {
            recordAttempt(resetFailures, resetKey, RESET_WINDOW_MS);
            if (isRateLimited(resetFailures, resetKey, MAX_RESET_ATTEMPTS, RESET_WINDOW_MS)) {
                passwordResetTokenRepository.delete(resetToken);
            }
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid or expired confirmation code."));
        }

        if (!newPassword.equals(confirmPassword)) {
            return ResponseEntity.badRequest().body(Map.of("error", "New password and confirmation do not match."));
        }

        if (!newPassword.matches("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$")) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "Password must contain 8+ characters, including uppercase, lowercase, a number, and a special character."));
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(LocalDateTime.now());
        userRepository.save(user);

        passwordResetTokenRepository.delete(resetToken);
        clearRateLimit(resetFailures, normalizeEmail(user.getEmail()));
        invalidateUserSessions(user.getEmail());

        return ResponseEntity.ok(Map.of(
                "message", "Your password has been reset successfully. You can now sign in with your new password."
        ));
    }
}
