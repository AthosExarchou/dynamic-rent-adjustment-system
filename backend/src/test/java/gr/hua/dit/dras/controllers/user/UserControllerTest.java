package gr.hua.dit.dras.controllers.user;

import gr.hua.dit.dras.dto.AccountDeletionRequest;
import gr.hua.dit.dras.dto.UserEditRequest;
import gr.hua.dit.dras.dto.UserRegistrationRequest;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.application.UserApplicationService;
import gr.hua.dit.dras.services.domain.UserService;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.validation.BindingResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class UserControllerTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private UserService userService;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private EmailService emailService;
    @Mock
    private UserApplicationService userApplicationService;
    @Mock
    private SessionRegistry sessionRegistry;

    @Mock
    private BindingResult bindingResult;
    @Mock
    private HttpSession session;

    @InjectMocks
    private UserController userController;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        user.setUsername("testuser");
        user.setEmail("test@example.com");
        user.setPassword("Valid123!@#");
    }

    private UserRegistrationRequest registrationRequest(String email) {
        UserRegistrationRequest request = new UserRegistrationRequest();
        request.setUsername("testuser");
        request.setEmail(email);
        request.setPassword("Valid123!@#");
        return request;
    }

    @Test
    void saveUser_Success() {
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.empty());
        when(bindingResult.hasErrors()).thenReturn(false);

        ResponseEntity<?> response = userController.saveUser(
                registrationRequest("test@example.com"), bindingResult);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userService).saveUser(saved.capture());
        assertEquals("testuser", saved.getValue().getUsername());
        assertEquals("test@example.com", saved.getValue().getEmail());
        assertEquals("Valid123!@#", saved.getValue().getPassword());
        verify(emailService).sendWelcomeEmail("test@example.com", saved.getValue());
    }

    @Test
    void saveUser_NormalizesEmail() {
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.empty());
        when(bindingResult.hasErrors()).thenReturn(false);

        ResponseEntity<?> response = userController.saveUser(
                registrationRequest("  Test@Example.COM  "), bindingResult);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userService).saveUser(saved.capture());
        assertEquals("test@example.com", saved.getValue().getEmail());
        verify(emailService).sendWelcomeEmail("test@example.com", saved.getValue());
    }

    @Test
    void saveUser_EmailAlreadyExists() {
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(new User()));

        ResponseEntity<?> response = userController.saveUser(
                registrationRequest("test@example.com"), bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(userService, never()).saveUser(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void showUsers_Success() {
        List<User> users = new ArrayList<>();
        users.add(user);
        when(userService.getUsers()).thenReturn(users);

        List<gr.hua.dit.dras.dto.UserDTO> result = userController.showUsers();

        assertEquals(1, result.size());
        assertEquals(user.getUsername(), result.get(0).getUsername());
    }

    @Test
    void editUser_Success() {
        UserEditRequest request = new UserEditRequest();
        request.setUsername("newuser");
        request.setEmail("new@example.com");

        when(userService.isUsernameTaken("newuser", 1)).thenReturn(false);
        when(userService.isEmailTaken("new@example.com", 1)).thenReturn(false);
        when(bindingResult.hasErrors()).thenReturn(false);

        org.springframework.security.core.context.SecurityContextHolder.setContext(
            mock(org.springframework.security.core.context.SecurityContext.class)
        );
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()).thenReturn(auth);
        doReturn(java.util.Collections.singletonList(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("USER"))).when(auth).getAuthorities();
        when(userService.getCurrentUserId()).thenReturn(1);
        /* Another request from the same browser may end the expired session first */
        doThrow(new IllegalStateException("Session already invalidated")).when(session).invalidate();

        ResponseEntity<?> response = userController.editUser(1, request, bindingResult, session);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userApplicationService).editUser(1, request);
        verify(session).invalidate();
    }

    @Test
    void editUser_ValidationError() {
        UserEditRequest request = new UserEditRequest();
        when(userService.isUsernameTaken(request.getUsername(), 1)).thenReturn(true);
        when(bindingResult.hasErrors()).thenReturn(true);

        org.springframework.security.core.context.SecurityContextHolder.setContext(
            mock(org.springframework.security.core.context.SecurityContext.class)
        );
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()).thenReturn(auth);
        doReturn(java.util.Collections.singletonList(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("USER"))).when(auth).getAuthorities();
        when(userService.getCurrentUserId()).thenReturn(1);

        ResponseEntity<?> response = userController.editUser(1, request, bindingResult, session);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(userApplicationService, never()).editUser(anyInt(), any());
    }

    @Test
    void deleteRolefromUser_Success() {
        Role role = new Role();
        ReflectionTestUtils.setField(role, "id", 2);
        role.setName("USER");
        Set<Role> roles = new java.util.HashSet<>();
        roles.add(role);
        user.setRoles(roles);

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(2)).thenReturn(Optional.of(role));

        ResponseEntity<?> response = userController.deleteRolefromUser(1, 2);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertFalse(user.getRoles().contains(role));
        verify(userService).updateUser(user);
        verify(sessionRegistry).getAllPrincipals();
        verify(emailService).sendAccountDisabledEmail("test@example.com", user);
    }

    @Test
    void deleteRolefromUser_RemovingNonUserRole_DoesNotSendDisabledEmail() {
        Role userRole = new Role("USER");
        Role ownerRole = new Role("OWNER");
        ReflectionTestUtils.setField(ownerRole, "id", 4);
        user.setRoles(new java.util.HashSet<>(Set.of(userRole, ownerRole)));

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(4)).thenReturn(Optional.of(ownerRole));

        ResponseEntity<?> response = userController.deleteRolefromUser(1, 4);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertFalse(user.getRoles().contains(ownerRole));
        assertTrue(user.getRoles().contains(userRole));
        verify(emailService, never()).sendAccountDisabledEmail(any(), any());
    }

    @Test
    void deleteRolefromUser_RoleNotAssigned_DoesNotUpdateExpireOrSendEmail() {
        Role userRole = new Role("USER");
        Role ownerRole = new Role("OWNER");
        ReflectionTestUtils.setField(ownerRole, "id", 4);
        user.setRoles(new java.util.HashSet<>(Set.of(userRole)));

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(4)).thenReturn(Optional.of(ownerRole));

        ResponseEntity<?> response = userController.deleteRolefromUser(1, 4);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userService, never()).updateUser(any());
        verify(sessionRegistry, never()).getAllPrincipals();
        verify(emailService, never()).sendAccountDisabledEmail(any(), any());
    }

    @Test
    void deleteRolefromUser_RemovingUserRole_KeepsOwnerAndTenantRolesAndProfiles() {
        Role userRole = new Role("USER");
        ReflectionTestUtils.setField(userRole, "id", 1);
        Role ownerRole = new Role("OWNER");
        ReflectionTestUtils.setField(ownerRole, "id", 4);
        Role tenantRole = new Role("TENANT");
        ReflectionTestUtils.setField(tenantRole, "id", 3);
        user.setRoles(new java.util.HashSet<>(Set.of(userRole, ownerRole, tenantRole)));

        gr.hua.dit.dras.entities.Owner owner = new gr.hua.dit.dras.entities.Owner(
                "John", "Owner", "+30123456789", false);
        gr.hua.dit.dras.entities.Tenant tenant = new gr.hua.dit.dras.entities.Tenant(
                "Jane", "Tenant", "+30987654321");
        user.setOwner(owner);
        user.setTenant(tenant);

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(1)).thenReturn(Optional.of(userRole));

        ResponseEntity<?> response = userController.deleteRolefromUser(1, 1);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userService).assertNotAdmin(user);
        verify(userService).updateUser(user);
        verify(sessionRegistry).getAllPrincipals();
        assertFalse(user.getRoles().contains(userRole));
        assertTrue(user.getRoles().contains(ownerRole));
        assertTrue(user.getRoles().contains(tenantRole));
        assertEquals(owner, user.getOwner());
        assertEquals(tenant, user.getTenant());
        verify(emailService).sendAccountDisabledEmail("test@example.com", user);
    }

    @Test
    void addRoletoUser_UserRole_Success() {
        Role role = new Role();
        ReflectionTestUtils.setField(role, "id", 2);
        role.setName("USER");

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(2)).thenReturn(Optional.of(role));
        when(roleRepository.findByName("USER")).thenReturn(Optional.of(role));
        user.setRoles(new java.util.HashSet<>());

        ResponseEntity<?> response = userController.addRoletoUser(1, 2);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(user.getRoles().contains(role));
        verify(userService).updateUser(user);
        verify(sessionRegistry).getAllPrincipals();
        verify(emailService).sendAccountRestoredEmail("test@example.com", user);
    }

    @Test
    void addRoletoUser_UserRoleAlreadyPresent_DoesNotSendRestoredEmail() {
        Role role = new Role("USER");
        ReflectionTestUtils.setField(role, "id", 2);
        user.setRoles(new java.util.HashSet<>(Set.of(role)));

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(2)).thenReturn(Optional.of(role));
        when(roleRepository.findByName("USER")).thenReturn(Optional.of(role));

        ResponseEntity<?> response = userController.addRoletoUser(1, 2);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userService, never()).updateUser(any());
        verify(emailService, never()).sendAccountRestoredEmail(any(), any());
    }

    @Test
    void addRoletoUser_Owner_WithoutOwnerProfile() {
        Role role = new Role();
        ReflectionTestUtils.setField(role, "id", 3);
        role.setName("OWNER");

        when(userService.getUser(1)).thenReturn(user);
        when(roleRepository.findById(3)).thenReturn(Optional.of(role));

        ResponseEntity<?> response = userController.addRoletoUser(1, 3);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(userService, never()).updateUser(any());
    }

    @Test
    void deleteUser_Success() {
        ResponseEntity<?> response = userController.deleteUser(1);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userApplicationService).deleteUserAsAdmin(1);
    }

    @Test
    void deleteOwnAccount_Success() {
        AccountDeletionRequest request = new AccountDeletionRequest();
        when(bindingResult.hasErrors()).thenReturn(false);

        ResponseEntity<?> response = userController.deleteOwnAccount(request, bindingResult, session);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(userApplicationService).deleteCurrentUserAccount(request);
        verify(session).invalidate();
    }

    @Test
    void deleteOwnAccount_ValidationErrors() {
        AccountDeletionRequest request = new AccountDeletionRequest();
        when(bindingResult.hasErrors()).thenReturn(true);

        ResponseEntity<?> response = userController.deleteOwnAccount(request, bindingResult, session);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(userApplicationService, session);
    }
}
