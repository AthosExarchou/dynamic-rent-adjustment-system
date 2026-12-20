package gr.hua.dit.dras.config;

/* imports */
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountAccessFilterTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private SessionRegistry sessionRegistry;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Public paths, static assets and preflight requests skip the account lookup")
    void publicRequestsSkipAccountLookup() throws Exception {
        AccountAccessFilter filter = new AccountAccessFilter(userRepository, sessionRegistry);

        for (String path : List.of("/listings", "/listings/7", "/images/photo.jpg", "/css/app.css")) {
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(new MockHttpServletRequest("GET", path), new MockHttpServletResponse(), chain);
            assertThat(chain.getRequest()).isNotNull();
        }

        MockFilterChain preflight = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("OPTIONS", "/user/1"), new MockHttpServletResponse(), preflight);
        assertThat(preflight.getRequest()).isNotNull();
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Active account with matching session roles reaches the controller")
    void activeAccountPassesThrough() throws Exception {
        User user = new User();
        user.setEmail("owner@example.com");
        user.setRoles(Set.of(new Role("USER"), new Role("OWNER")));
        when(userRepository.findByEmailWithRoles("owner@example.com")).thenReturn(Optional.of(user));
        authenticate("owner@example.com", "OWNER", "USER");

        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AccountAccessFilter(userRepository, sessionRegistry)
                .doFilter(new MockHttpServletRequest("GET", "/user/1"), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEmpty();
    }

    @Test
    @DisplayName("Deleted account is rejected with 401 SESSION_EXPIRED")
    void deletedAccountIsRejectedAsExpiredSession() throws Exception {
        when(userRepository.findByEmailWithRoles("gone@example.com")).thenReturn(Optional.empty());
        authenticate("gone@example.com", "USER");

        MockHttpServletResponse response = new MockHttpServletResponse();
        new AccountAccessFilter(userRepository, sessionRegistry)
                .doFilter(new MockHttpServletRequest("GET", "/user/1"), response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"SESSION_EXPIRED\"");
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Disabled account is rejected with 403 ACCOUNT_DISABLED")
    void disabledAccountIsRejectedAsRevoked() throws Exception {
        User user = new User();
        user.setEmail("revoked@example.com");
        user.setRoles(Set.of(new Role("OWNER"), new Role("TENANT")));
        when(userRepository.findByEmailWithRoles("revoked@example.com")).thenReturn(Optional.of(user));
        authenticate("revoked@example.com", "OWNER");

        MockHttpServletResponse response = new MockHttpServletResponse();
        new AccountAccessFilter(userRepository, sessionRegistry)
                .doFilter(new MockHttpServletRequest("GET", "/user/1"), response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString())
                .contains("\"code\":\"" + AccountAccess.CODE + "\"");
        verify(sessionRegistry).getAllPrincipals();
    }

    @Test
    @DisplayName("Session with stale authorities is rejected with 401 SESSION_EXPIRED")
    void staleAuthoritiesAreRejectedAsExpiredSession() throws Exception {
        User user = new User();
        user.setEmail("stale@example.com");
        user.setRoles(Set.of(new Role("USER")));
        when(userRepository.findByEmailWithRoles("stale@example.com")).thenReturn(Optional.of(user));
        authenticate("stale@example.com", "OWNER", "USER");

        MockHttpServletResponse response = new MockHttpServletResponse();
        new AccountAccessFilter(userRepository, sessionRegistry)
                .doFilter(new MockHttpServletRequest("GET", "/user/1"), response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"SESSION_EXPIRED\"");
        verify(sessionRegistry).getAllPrincipals();
    }

    private void authenticate(String email, String... authorities) {
        List<SimpleGrantedAuthority> granted = java.util.Arrays.stream(authorities)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(email, null, granted));
    }
}
