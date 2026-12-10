package gr.hua.dit.dras.controllers.user;

/* imports */
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.services.domain.UserService;
import gr.hua.dit.dras.services.infrastructure.SessionInvalidator;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
public class ProfileController {

    private final UserService userService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final SessionRegistry sessionRegistry;

    public ProfileController(UserService userService, BCryptPasswordEncoder passwordEncoder, SessionRegistry sessionRegistry) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.sessionRegistry = sessionRegistry;
    }

    /* Process password change */
    @PostMapping("/user/change-password/{id}")
    @PreAuthorize("hasAnyAuthority('USER', 'ADMIN')")
    public ResponseEntity<?> changePassword(
            @PathVariable Integer id,
            @RequestParam String oldPassword,
            @RequestParam String newPassword,
            @RequestParam String confirmPassword,
            HttpSession session
    ) {
        validateProfileOwnership(id);
        User user = userService.getUser(id);

        /* Check old password */
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Old password is incorrect."));
        }

        /* Confirm new password */
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            return ResponseEntity.badRequest().body(Map.of("error", "New password cannot be the same as the old one."));
        }

        /* Check new password != old password */
        if (!newPassword.equals(confirmPassword)) {
            return ResponseEntity.badRequest().body(Map.of("error", "New password and confirmation do not match."));
        }

        /* Check password complexity */
        if (!newPassword.matches("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$")) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "Password must contain 8+ characters, including uppercase, lowercase, a number, and a special character."));
        }

        /* Save new password */
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(java.time.LocalDateTime.now());
        userService.updateUser(user);

        /* Log out all other sessions that still hold the old password. */
        SessionInvalidator.expireAllExcept(sessionRegistry, user.getEmail(), session.getId());

        return ResponseEntity.ok().build();
    }

    /* Helper Methods */

    private void validateProfileOwnership(Integer requestedId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        User currentUser = userService.getUserByEmail(authentication.getName());

        boolean isAdmin = currentUser.getRoles().stream()
                .anyMatch(role -> role.getName().equals("ADMIN"));

        if (!isAdmin && !currentUser.getId().equals(requestedId)) {
            throw new AccessDeniedException("You do not have permission to modify this profile.");
        }
    }
}
