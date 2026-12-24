package gr.hua.dit.dras.controllers.auth;

/* imports */
import gr.hua.dit.dras.config.LoginSuccessHandler;
import gr.hua.dit.dras.config.SecurityConfig;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.PasswordResetToken;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.repositories.PasswordResetTokenRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RestAuthController.class)
@Import(SecurityConfig.class)
class RestAuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RestAuthController restAuthController;

    @MockitoBean
    private AuthenticationManager authenticationManager;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @MockitoBean
    private LoginSuccessHandler loginSuccessHandler;

    @MockitoBean
    private EmailService emailService;

    @MockitoBean
    private BCryptPasswordEncoder passwordEncoder;

    @MockitoBean
    private SessionRegistry sessionRegistry;

    @BeforeEach
    void stubAccountAccessFilter() {
        lenient().when(userRepository.findByEmailWithRoles(anyString())).thenAnswer(invocation -> {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()) {
                return Optional.empty();
            }
            User account = new User();
            account.setEmail(authentication.getName());
            account.setRoles(authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .map(authority -> authority.startsWith("ROLE_")
                            ? authority.substring("ROLE_".length())
                            : authority)
                    .map(Role::new)
                    .collect(Collectors.toCollection(HashSet::new)));
            return Optional.of(account);
        });
    }

    @Test
    @DisplayName("Login with valid credentials returns 200 OK and UserDTO")
    void login_ValidCredentials_ReturnsUserDto() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 10);
        user.setUsername("john_doe");
        user.setEmail("john@example.com");
        user.setRoles(Set.of(new Role("USER")));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "john@example.com", "password123", Collections.emptyList());
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class))).thenReturn(auth);
        when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user));

        String loginJson = """
                {
                    "email": "john@example.com",
                    "password": "password123"
                }
                """;

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.username").value("john_doe"))
                .andExpect(jsonPath("$.email").value("john@example.com"));

        verify(userRepository).updateLastLogin(eq(10), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("Login trims and lowercases email before authentication")
    void login_NormalizesEmailBeforeAuthentication() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 10);
        user.setUsername("john_doe");
        user.setEmail("john@example.com");
        user.setRoles(Set.of(new Role("USER")));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "john@example.com", "password123", Collections.emptyList());
        ArgumentCaptor<UsernamePasswordAuthenticationToken> captor =
                ArgumentCaptor.forClass(UsernamePasswordAuthenticationToken.class);
        when(authenticationManager.authenticate(captor.capture())).thenReturn(auth);
        when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user));

        String loginJson = """
                {
                    "email": "  John@Example.COM  ",
                    "password": "password123"
                }
                """;

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk());

        assertEquals("john@example.com", captor.getValue().getPrincipal());
    }

    @Test
    @DisplayName("Login with invalid credentials returns 401 Unauthorized")
    void login_InvalidCredentials_ReturnsUnauthorized() throws Exception {
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenThrow(new BadCredentialsException("Bad credentials"));

        String loginJson = """
                {
                    "email": "wrong@example.com",
                    "password": "wrongPassword"
                }
                """;

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid credentials"));
    }

    @Test
    @DisplayName("Login with disabled account returns 403 Forbidden with revoked-account message")
    void login_DisabledAccount_ReturnsForbiddenWithRevokedMessage() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 11);
        user.setUsername("disabled_owner");
        user.setEmail("disabled@example.com");
        user.setRoles(Set.of(new Role("OWNER"), new Role("TENANT")));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "disabled@example.com", "password123", Collections.emptyList());
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class))).thenReturn(auth);
        when(userRepository.findByEmail("disabled@example.com")).thenReturn(Optional.of(user));

        String loginJson = """
                {
                    "email": "disabled@example.com",
                    "password": "password123"
                }
                """;

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value(AccountAccess.REVOKED_MESSAGE))
                .andExpect(jsonPath("$.code").value(AccountAccess.CODE));

        verify(userRepository, never()).updateLastLogin(any(), any());
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("/auth/me without authentication returns 401 Unauthorized")
    void getCurrentUser_Unauthenticated_ReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("/auth/me with authenticated user returns current user DTO")
    @WithMockUser(username = "jane@example.com")
    void getCurrentUser_Authenticated_ReturnsUserDto() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 20);
        user.setUsername("jane_doe");
        user.setEmail("jane@example.com");
        user.setRoles(Set.of(new Role("USER")));

        when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(user));

        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(20))
                .andExpect(jsonPath("$.username").value("jane_doe"))
                .andExpect(jsonPath("$.email").value("jane@example.com"));
    }

    @Test
    @DisplayName("/auth/me controller rejects a disabled account with the revoked-account message")
    void getCurrentUser_DisabledAccount_ReturnsForbiddenWithRevokedMessage() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 21);
        user.setUsername("disabled_owner");
        user.setEmail("disabled@example.com");
        user.setRoles(Set.of(new Role("OWNER"), new Role("TENANT")));
        when(userRepository.findByEmail("disabled@example.com")).thenReturn(Optional.of(user));

        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                "disabled@example.com", null, Collections.emptyList());

        ResponseEntity<?> response = restAuthController.getCurrentUser(authentication);

        assertEquals(403, response.getStatusCode().value());
        java.util.Map<?, ?> body = (java.util.Map<?, ?>) response.getBody();
        assertEquals(AccountAccess.REVOKED_MESSAGE, body.get("error"));
        assertEquals(AccountAccess.CODE, body.get("code"));
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Deleted user session is rejected with 401 SESSION_EXPIRED")
    @WithMockUser(username = "deleted@example.com")
    void accountAccessFilter_DeletedUser_ReturnsSessionExpired() throws Exception {
        when(userRepository.findByEmailWithRoles("deleted@example.com")).thenReturn(Optional.empty());

        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Your session has expired. Please sign in again."))
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));

        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Stale session roles are rejected with 401 SESSION_EXPIRED")
    @WithMockUser(username = "stale@example.com", authorities = "OWNER")
    void accountAccessFilter_StaleRoles_ReturnsSessionExpired() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 23);
        user.setUsername("stale_owner");
        user.setEmail("stale@example.com");
        user.setRoles(Set.of(new Role("USER")));

        when(userRepository.findByEmailWithRoles("stale@example.com")).thenReturn(Optional.of(user));

        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Your session has expired. Please sign in again."))
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));

        verify(userRepository, never()).findByEmail("stale@example.com");
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Account access filter blocks an existing session once the USER role is gone")
    @WithMockUser(username = "revoked@example.com", authorities = "OWNER")
    void accountAccessFilter_DisabledSession_ReturnsForbiddenWithRevokedMessage() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 22);
        user.setUsername("revoked_owner");
        user.setEmail("revoked@example.com");
        user.setRoles(Set.of(new Role("OWNER"), new Role("TENANT")));

        when(userRepository.findByEmailWithRoles("revoked@example.com")).thenReturn(Optional.of(user));

        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value(AccountAccess.REVOKED_MESSAGE))
                .andExpect(jsonPath("$.code").value(AccountAccess.CODE));

        verify(userRepository, never()).findByEmail("revoked@example.com");
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Logout invalidates session and returns 200 OK")
    void logout_ReturnsOk() throws Exception {
        mockMvc.perform(post("/auth/logout"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Forgot password with active account generates 6-digit code and dispatches email")
    void forgotPassword_ActiveAccount_GeneratesCodeAndSendsEmail() throws Exception {
        User user = new User();
        user.setUsername("active_user");
        user.setEmail("active@example.com");

        when(userRepository.findByEmail("active@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.empty());

        String payload = """
                {
                    "email": "active@example.com"
                }
                """;

        mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("If an account with that email exists, a 6-digit confirmation code has been sent."));

        verify(passwordResetTokenRepository).save(any(PasswordResetToken.class));
        verify(emailService).sendPasswordResetCodeEmail(eq("active@example.com"), eq(user), anyString());
    }

    @Test
    @DisplayName("Forgot password with non-existent email returns generic success to prevent enumeration")
    void forgotPassword_NonExistentEmail_ReturnsGenericSuccess() throws Exception {
        when(userRepository.findByEmail("nonexistent@example.com")).thenReturn(Optional.empty());

        String payload = """
                {
                    "email": "nonexistent@example.com"
                }
                """;

        mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("If an account with that email exists, a 6-digit confirmation code has been sent."));
    }

    @Test
    @DisplayName("Forgot password with blank email returns 400 Bad Request")
    void forgotPassword_BlankEmail_ReturnsBadRequest() throws Exception {
        String payload = """
                {
                    "email": "   "
                }
                """;

        mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Email is required."));
    }

    @Test
    @DisplayName("Reset password with valid code and matching new password updates password successfully")
    void resetPassword_ValidCodeAndNewPassword_Success() throws Exception {
        User user = new User();
        user.setUsername("reset_user");
        user.setEmail("user@example.com");
        user.setPassword("OldHashedPassword123!");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().plusMinutes(10));

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));
        when(passwordEncoder.matches("NewStrongPass1!", "OldHashedPassword123!")).thenReturn(false);
        when(passwordEncoder.encode("NewStrongPass1!")).thenReturn("EncodedNewPassword456!");

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "123456",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "NewStrongPass1!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "Your password has been reset successfully. You can now sign in with your new password."));

        assertEquals("EncodedNewPassword456!", user.getPassword());
        assertNotNull(user.getPasswordChangedAt());
        verify(userRepository).save(user);
        verify(passwordResetTokenRepository).delete(token);
    }

    @Test
    @DisplayName("Reset password with invalid code returns 400 Bad Request")
    void resetPassword_InvalidCode_ReturnsBadRequest() throws Exception {
        User user = new User();
        user.setEmail("user@example.com");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().plusMinutes(10));

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "999999",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "NewStrongPass1!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid or expired confirmation code."));
    }

    @Test
    @DisplayName("Reset password with expired code returns 400 Bad Request")
    void resetPassword_ExpiredCode_ReturnsBadRequest() throws Exception {
        User user = new User();
        user.setEmail("user@example.com");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().minusMinutes(1)); // expired

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "123456",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "NewStrongPass1!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid or expired confirmation code."));
    }

    @Test
    @DisplayName("Reset password with mismatched passwords returns 400 Bad Request")
    void resetPassword_MismatchedPasswords_ReturnsBadRequest() throws Exception {
        User user = new User();
        user.setEmail("user@example.com");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().plusMinutes(10));

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "123456",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "DifferentPassword2@"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("New password and confirmation do not match."));
    }

    @Test
    @DisplayName("Reset password with weak password returns 400 Bad Request")
    void resetPassword_WeakPassword_ReturnsBadRequest() throws Exception {
        User user = new User();
        user.setEmail("user@example.com");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().plusMinutes(10));

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "123456",
                    "newPassword": "weak",
                    "confirmPassword": "weak"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "Password must contain 8+ characters, including uppercase, lowercase, a number, and a special character."));
    }

    @Test
    @DisplayName("Reset password allows restoring same password during recovery and succeeds with 200 OK")
    void resetPassword_SameAsOldPassword_SucceedsDuringRecovery() throws Exception {
        User user = new User();
        user.setEmail("user@example.com");
        user.setPassword("OldHashedPassword123!");

        PasswordResetToken token = new PasswordResetToken("123456", user, LocalDateTime.now().plusMinutes(10));

        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByUser(user)).thenReturn(Optional.of(token));
        when(passwordEncoder.encode("OldHashedPassword123!")).thenReturn("NewHashedPassword123!");

        String payload = """
                {
                    "email": "user@example.com",
                    "code": "123456",
                    "newPassword": "OldHashedPassword123!",
                    "confirmPassword": "OldHashedPassword123!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "Your password has been reset successfully. You can now sign in with your new password."));

        verify(userRepository).save(user);
        verify(passwordResetTokenRepository).delete(token);
    }

    @Test
    @DisplayName("Forgot password for ADMIN account returns generic success to prevent enumeration")
    void forgotPassword_AdminAccount_ReturnsGenericSuccess() throws Exception {
        User adminUser = new User();
        adminUser.setUsername("admin");
        adminUser.setEmail("admin@gmail.com");
        adminUser.getRoles().add(new Role("ADMIN"));

        when(userRepository.findByEmail("admin@gmail.com")).thenReturn(Optional.of(adminUser));

        String payload = """
                {
                    "email": "admin@gmail.com"
                }
                """;

        mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("If an account with that email exists, a 6-digit confirmation code has been sent."));
    }

    @Test
    @DisplayName("Forgot password for system external user returns generic success to prevent enumeration")
    void forgotPassword_SystemAccount_ReturnsGenericSuccess() throws Exception {
        User systemUser = new User();
        systemUser.setUsername("external-system");
        systemUser.setEmail("system@external.local");
        Owner owner = new Owner();
        owner.setSystemOwner(true);
        systemUser.setOwner(owner);

        when(userRepository.findByEmail("system@external.local")).thenReturn(Optional.of(systemUser));

        String payload = """
                {
                    "email": "system@external.local"
                }
                """;

        mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("If an account with that email exists, a 6-digit confirmation code has been sent."));
    }

    @Test
    @DisplayName("Reset password for ADMIN account returns generic invalid code response")
    void resetPassword_AdminAccount_ReturnsGenericError() throws Exception {
        User adminUser = new User();
        adminUser.setUsername("admin");
        adminUser.setEmail("admin@gmail.com");
        adminUser.getRoles().add(new Role("ADMIN"));

        when(userRepository.findByEmail("admin@gmail.com")).thenReturn(Optional.of(adminUser));

        String payload = """
                {
                    "email": "admin@gmail.com",
                    "code": "123456",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "NewStrongPass1!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid or expired confirmation code."));
    }

    @Test
    @DisplayName("Reset password for system external user returns generic invalid code response")
    void resetPassword_SystemAccount_ReturnsGenericError() throws Exception {
        User systemUser = new User();
        systemUser.setUsername("external-system");
        systemUser.setEmail("system@external.local");
        Owner owner = new Owner();
        owner.setSystemOwner(true);
        systemUser.setOwner(owner);

        when(userRepository.findByEmail("system@external.local")).thenReturn(Optional.of(systemUser));

        String payload = """
                {
                    "email": "system@external.local",
                    "code": "123456",
                    "newPassword": "NewStrongPass1!",
                    "confirmPassword": "NewStrongPass1!"
                }
                """;

        mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid or expired confirmation code."));
    }
}
