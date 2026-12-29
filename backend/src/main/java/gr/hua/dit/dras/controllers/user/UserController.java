package gr.hua.dit.dras.controllers.user;

/* imports */
import gr.hua.dit.dras.dto.AccountDeletionRequest;
import gr.hua.dit.dras.dto.UserEditRequest;
import gr.hua.dit.dras.dto.UserDTO;
import gr.hua.dit.dras.dto.UserRegistrationRequest;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.model.validation.EmailNormalizer;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.services.application.UserApplicationService;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import gr.hua.dit.dras.services.infrastructure.SessionInvalidator;
import gr.hua.dit.dras.services.domain.UserService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.beans.PropertyEditorSupport;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestController
public class UserController {

    private final UserRepository userRepository;
    private final UserService userService;
    private final RoleRepository roleRepository;
    private final EmailService emailService;
    private final UserApplicationService userApplicationService;
    private final SessionRegistry sessionRegistry;
    private static final Logger log = LoggerFactory.getLogger(UserController.class);

    public UserController(
            UserRepository userRepository,
            UserService userService,
            RoleRepository roleRepository,
            EmailService emailService,
            UserApplicationService userApplicationService,
            SessionRegistry sessionRegistry
    ) {
        this.userRepository = userRepository;
        this.userService = userService;
        this.roleRepository = roleRepository;
        this.emailService = emailService;
        this.userApplicationService = userApplicationService;
        this.sessionRegistry = sessionRegistry;
    }

    @InitBinder
    public void normalizeEmailBeforeValidation(WebDataBinder binder) {
        binder.registerCustomEditor(String.class, "email", new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                setValue(EmailNormalizer.normalize(text));
            }
        });
    }

    @PostMapping("/saveUser")
    @ResponseBody
    public ResponseEntity<?> saveUser(
            @Valid @ModelAttribute UserRegistrationRequest request,
            BindingResult bindingResult
    ) {
        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(
                    java.util.Map.of("error", "Validation failed", "details", bindingResult.getAllErrors().stream().map(e -> e.getDefaultMessage()).toList())
            );
        }

        User user = new User(
                request.getUsername(),
                EmailNormalizer.normalize(request.getEmail()),
                request.getPassword()
        );

        if (userRepository.findByUsername(user.getUsername()).isPresent()
                || userRepository.findByEmail(user.getEmail()).isPresent()) {
            return ResponseEntity.badRequest().body(
                    java.util.Map.of("error", "Username or Email already taken.")
            );
        }

        if (user.getPassword() == null || !user.getPassword().matches(
                "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$")) {
            return ResponseEntity.badRequest().body(
                    java.util.Map.of("error",
                            "Password must contain 8+ characters, including uppercase, lowercase, a number, and a special character.")
            );
        }

        Integer id = userService.saveUser(user);

        try {
            emailService.sendWelcomeEmail(user.getEmail(), user);
        } catch (Exception e) {
            // Log it, but user is saved
        }

        return ResponseEntity.ok().build();
    }

    @Secured("ADMIN")
    @GetMapping("/users")
    @ResponseBody
    public List<UserDTO> showUsers() {
        return userService.getUsers().stream()
                .map(UserDTO::new)
                .collect(java.util.stream.Collectors.toList());
    }

    @PreAuthorize("hasAuthority('ADMIN') or @userService.getCurrentUserId() == #user_id")
    @GetMapping("/user/{user_id}")
    @ResponseBody
    public UserDTO showUser(@PathVariable Integer user_id) {
        User user = userService.getUser(user_id);
        userService.assertNotAdmin(user);
        return new UserDTO(user);
    }

    @PreAuthorize("hasAnyAuthority('USER', 'ADMIN')")
    @PostMapping("/user/{user_id}")
    @ResponseBody
    public ResponseEntity<?> editUser(
            @PathVariable("user_id") Integer targetUserId,
            @Valid @ModelAttribute("userEditRequest") UserEditRequest request,
            BindingResult bindingResult,
            HttpSession session
    ) {
        Authentication authEarly = SecurityContextHolder.getContext().getAuthentication();
        boolean isAdminEarly = authEarly.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ADMIN"));
        boolean isSelfEditEarly = userService.getCurrentUserId().equals(targetUserId);

        if (!isAdminEarly && !isSelfEditEarly) {
            return ResponseEntity.status(403)
                    .body(java.util.Map.of("error", "Access denied."));
        }

        if (userService.isUsernameTaken(request.getUsername(), targetUserId)) {
            bindingResult.rejectValue("username",
                    "error.userEditRequest", "This username is already taken.");
        }

        if (userService.isEmailTaken(request.getEmail(), targetUserId)) {
            bindingResult.rejectValue("email",
                    "error.userEditRequest", "This email is already registered.");
        }

        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(
                    java.util.Map.of("error", "Validation failed", "details", bindingResult.getAllErrors().stream().map(e -> e.getDefaultMessage()).toList())
            );
        }

        User targetUserBeforeEdit = userService.getUser(targetUserId);
        String previousEmail = targetUserBeforeEdit != null ? targetUserBeforeEdit.getEmail() : null;

        boolean changesMade = userApplicationService.editUser(targetUserId, request);

        boolean isAdmin = isAdminEarly;
        boolean isSelfEdit = isSelfEditEarly;

        /* Handle Session Invalidation */
        if (!isAdmin && isSelfEdit) {
            /* Sessions are matched by email. One left open under the previous email
               would belong to whoever registers that address next. */
            SessionInvalidator.expireAll(sessionRegistry, previousEmail);
            invalidateIfActive(session);
            return ResponseEntity.ok(
                    java.util.Map.of("message", "Profile details updated, please log in again.", "requiresLogin", true)
            );
        } else if (isAdmin && !isSelfEdit) {
            User targetUser = userService.getUser(targetUserId);
            /* After an email change, expire the session via the previous email. */
            String emailToExpire = (previousEmail != null && !previousEmail.isBlank())
                    ? previousEmail
                    : (targetUser != null ? targetUser.getEmail() : null);
            SessionInvalidator.expireAll(sessionRegistry, emailToExpire);
            return ResponseEntity.ok(
                    java.util.Map.of("message", "User details updated, user must log in again.")
            );
        }

        return ResponseEntity.ok().build();
    }

    @Secured("ADMIN")
    @PostMapping("/user/role/delete/{user_id}/{role_id}")
    @ResponseBody
    public ResponseEntity<?> deleteRolefromUser(
            @PathVariable Integer user_id,
            @PathVariable Integer role_id
    ) {
        User user = userService.getUser(user_id);
        userService.assertNotAdmin(user);

        Role role = roleRepository.findById(role_id)
                .orElseThrow(() -> new IllegalArgumentException("Invalid role ID: " + role_id));

        boolean removed = user.getRoles().remove(role);
        if (removed) {
            userService.updateUser(user);
            SessionInvalidator.expireAll(sessionRegistry, user.getEmail());

            if ("USER".equals(role.getName())) {
                try {
                    emailService.sendAccountDisabledEmail(user.getEmail(), user);
                } catch (Exception e) {
                    log.warn("Failed to send account disabled email to user [{}]: {}", user.getUsername(), e.getMessage());
                }
            }
        }

        return ResponseEntity.ok().build();
    }

    @Secured("ADMIN")
    @PostMapping("/user/role/add/{user_id}/{role_id}")
    @ResponseBody
    public ResponseEntity<?> addRoletoUser(
            @PathVariable Integer user_id,
            @PathVariable Integer role_id
    ) {
        /* Fetch user and assert they're not admin */
        User user = userService.getUser(user_id);
        userService.assertNotAdmin(user);

        Role role = roleRepository.findById(role_id)
                .orElseThrow(() -> new IllegalStateException(
                        "Role not configured in the system: ID " + role_id)
                );

        switch (role.getName()) {
            case "OWNER":
                if (user.getOwner() != null) {
                    assignRole(user, "OWNER");
                    return ResponseEntity.ok().build();
                } else if (user.getTenant() != null) {
                    Owner owner = new Owner(
                        user.getTenant().getFirstName(),
                        user.getTenant().getLastName(),
                        user.getTenant().getPhoneNumber(),
                        false
                    );
                    owner.setUser(user);
                    user.setOwner(owner);
                    userRepository.save(user);
                    assignRole(user, "OWNER");
                    return ResponseEntity.ok().build();
                }
                return ResponseEntity.badRequest().body(
                        java.util.Map.of("message", "OWNER_PROFILE_REQUIRED")
                );

            case "TENANT":
                if (user.getTenant() != null) {
                    assignRole(user, "TENANT");
                    return ResponseEntity.ok().build();
                } else if (user.getOwner() != null) {
                    Tenant tenant = new Tenant(
                        user.getOwner().getFirstName(),
                        user.getOwner().getLastName(),
                        user.getOwner().getPhoneNumber()
                    );
                    tenant.setUser(user);
                    user.setTenant(tenant);
                    userRepository.save(user);
                    assignRole(user, "TENANT");
                    return ResponseEntity.ok().build();
                }
                return ResponseEntity.badRequest().body(
                        java.util.Map.of("message", "TENANT_PROFILE_REQUIRED")
                );

            case "USER":
                boolean restored = assignRole(user, "USER");
                if (restored) {
                    try {
                        emailService.sendAccountRestoredEmail(user.getEmail(), user);
                    } catch (Exception e) {
                        log.warn("Failed to send account restored email to user [{}]: {}", user.getUsername(), e.getMessage());
                    }
                }
                return ResponseEntity.ok().build();

            default:
                throw new IllegalStateException("Unhandled role type: " + role.getName());
        }
    }

    /**
     * Safely assigns a role to a user if not already present, then persists the user.
     */
    private boolean assignRole(User user, String roleName) {
        Role role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new IllegalStateException("Role not configured: " + roleName));
        if (!user.getRoles().contains(role)) {
            user.getRoles().add(role);
            userService.updateUser(user);
            userService.refreshAuthenticationRoles(user);
            SessionInvalidator.expireAll(sessionRegistry, user.getEmail());
            return true;
        }
        return false;
    }

    @Secured("ADMIN")
    @PostMapping("/user/delete/{user_id}")
    @ResponseBody
    public ResponseEntity<?> deleteUser(@PathVariable Integer user_id) {

        userApplicationService.deleteUserAsAdmin(user_id);

        return ResponseEntity.ok().build();
    }

    /* Allows users to delete their own account */
    @Secured("USER")
    @PostMapping("/user/delete/self")
    @ResponseBody
    public ResponseEntity<?> deleteOwnAccount(
            @Valid @ModelAttribute("deletionRequest") AccountDeletionRequest request,
            BindingResult bindingResult,
            HttpSession session
    ) {
        if (bindingResult.hasErrors()) {
            return ResponseEntity.badRequest().body(
                    java.util.Map.of("error", "Please fill out all required fields.")
            );
        }

        userApplicationService.deleteCurrentUserAccount(request);
        invalidateIfActive(session); // force logout

        return ResponseEntity.ok().build();
    }

    /* Ends the session of the current request. */
    private void invalidateIfActive(HttpSession session) {
        try {
            session.invalidate();
        } catch (IllegalStateException e) {
            log.debug("Session was already invalidated by another request");
        }
    }

}
