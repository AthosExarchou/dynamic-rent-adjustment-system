package gr.hua.dit.dras.controllers.user;

/* imports */
import gr.hua.dit.dras.config.LoginSuccessHandler;
import gr.hua.dit.dras.config.SecurityConfig;
import gr.hua.dit.dras.dto.NotificationDTO;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.domain.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationController.class)
@Import(SecurityConfig.class)
class NotificationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationService notificationService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private LoginSuccessHandler loginSuccessHandler;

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
    @DisplayName("Unauthenticated request to /notifications is redirected to login")
    void getNotifications_Unauthenticated_RedirectsToLogin() throws Exception {
        mockMvc.perform(get("/notifications"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));

        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("Authenticated user fetches notifications")
    @WithMockUser(username = "user@test.com")
    void getNotifications_Authenticated_ReturnsList() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));

        NotificationDTO dto = new NotificationDTO();
        dto.setId(1);
        dto.setMessage("New application received");
        when(notificationService.getUserNotifications(42)).thenReturn(List.of(dto));

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].message").value("New application received"));

        verify(notificationService).getUserNotifications(42);
    }

    @Test
    @DisplayName("Authenticated user not found in database returns 401 Unauthorized")
    @WithMockUser(username = "missing@test.com")
    void getNotifications_UserNotFoundInDb_ReturnsUnauthorized() throws Exception {
        when(userRepository.findByEmail("missing@test.com")).thenReturn(Optional.empty());

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("Authenticated user gets unread notification count")
    @WithMockUser(username = "user@test.com")
    void getUnreadCount_Authenticated_ReturnsCount() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(notificationService.getUnreadCount(42)).thenReturn(3L);

        mockMvc.perform(get("/notifications/unread-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));

        verify(notificationService).getUnreadCount(42);
    }

    @Test
    @DisplayName("Authenticated user marks notification as read")
    @WithMockUser(username = "user@test.com")
    void markAsRead_Authenticated_ReturnsOk() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));

        mockMvc.perform(put("/notifications/5/read")
                        .with(csrf()))
                .andExpect(status().isOk());

        verify(notificationService).markAsRead(5, 42);
    }

    @Test
    @DisplayName("Authenticated user marks all notifications as read")
    @WithMockUser(username = "user@test.com")
    void markAllAsRead_Authenticated_ReturnsOk() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));

        mockMvc.perform(put("/notifications/read-all")
                        .with(csrf()))
                .andExpect(status().isOk());

        verify(notificationService).markAllAsRead(42);
    }

    @Test
    @DisplayName("Authenticated user deletes single notification successfully")
    @WithMockUser(username = "user@test.com")
    void deleteNotification_Authenticated_Success_ReturnsNoContent() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(notificationService.deleteNotification(5, 42)).thenReturn(true);

        mockMvc.perform(delete("/notifications/5")
                        .with(csrf()))
                .andExpect(status().isNoContent());

        verify(notificationService).deleteNotification(5, 42);
    }

    @Test
    @DisplayName("Authenticated user deletes notification that does not exist returns 404")
    @WithMockUser(username = "user@test.com")
    void deleteNotification_Authenticated_NotFound_ReturnsNotFound() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(notificationService.deleteNotification(999, 42)).thenReturn(false);

        mockMvc.perform(delete("/notifications/999")
                        .with(csrf()))
                .andExpect(status().isNotFound());

        verify(notificationService).deleteNotification(999, 42);
    }

    @Test
    @DisplayName("Authenticated user deletes all notifications returns 204")
    @WithMockUser(username = "user@test.com")
    void deleteAllNotifications_Authenticated_ReturnsNoContent() throws Exception {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 42);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));

        mockMvc.perform(delete("/notifications")
                        .with(csrf()))
                .andExpect(status().isNoContent());

        verify(notificationService).deleteAllNotifications(42);
    }

    @Test
    @DisplayName("Unauthenticated request to delete notification redirects to login")
    void deleteNotification_Unauthenticated_RedirectsToLogin() throws Exception {
        mockMvc.perform(delete("/notifications/5")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));

        verifyNoInteractions(notificationService);
    }
}
