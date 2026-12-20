package gr.hua.dit.dras.config;

/* imports */
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.infrastructure.SessionInvalidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Validates authenticated sessions against the current database account state.
 *
 * Removing USER disables the whole account. Deleting the user or changing roles
 * also invalidates existing sessions. This filter checks every protected
 * request so a stale or unregistered session cannot keep dormant OWNER or
 * TENANT permissions working after a direct database change.
 */
public class AccountAccessFilter extends OncePerRequestFilter {

    private static final Set<String> PUBLIC_EXACT_PATHS = Set.of(
            "/",
            "/home",
            "/listings",
            "/listings/",
            "/listings/local",
            "/listings/filter",
            "/listings/price-suggestion",
            "/contact/contactus",
            "/contact/send",
            "/privacy",
            "/about",
            "/TermsOfService",
            "/register",
            "/saveUser",
            "/error",
            "/login",
            "/auth/login",
            "/auth/logout",
            "/auth/forgot-password",
            "/auth/reset-password",
            "/actuator/health",
            "/actuator/info"
    );

    private static final Pattern PUBLIC_LISTING_DETAIL = Pattern.compile("^/listings/[0-9]+$");

    private final UserRepository userRepository;
    private final SessionRegistry sessionRegistry;

    public AccountAccessFilter(UserRepository userRepository, SessionRegistry sessionRegistry) {
        this.userRepository = userRepository;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = resolvePath(request);
        if (PUBLIC_EXACT_PATHS.contains(path) || PUBLIC_LISTING_DETAIL.matcher(path).matches()) {
            return true;
        }
        return path.startsWith("/images/")
                || path.startsWith("/js/")
                || path.startsWith("/css/")
                || path.equals("/favicon.ico")
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/swagger-resources/")
                || path.startsWith("/webjars/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || ScraperApiKeyFilter.isServicePrincipal(authentication)) {
            filterChain.doFilter(request, response);
            return;
        }

        String email = authentication.getName();
        if (email == null || email.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<User> userOpt = userRepository.findByEmailWithRoles(email);
        if (userOpt.isEmpty()) {
            reject(request, response, email,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    AuthErrorResponse.SESSION_EXPIRED_MESSAGE,
                    AuthErrorResponse.SESSION_EXPIRED_CODE);
            return;
        }

        User user = userOpt.get();
        if (!AccountAccess.hasAccess(user)) {
            reject(request, response, email,
                    HttpServletResponse.SC_FORBIDDEN,
                    AccountAccess.REVOKED_MESSAGE,
                    AccountAccess.CODE);
            return;
        }

        if (!authoritiesMatchRoles(authentication, user)) {
            reject(request, response, email,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    AuthErrorResponse.SESSION_EXPIRED_MESSAGE,
                    AuthErrorResponse.SESSION_EXPIRED_CODE);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void reject(
            HttpServletRequest request,
            HttpServletResponse response,
            String email,
            int status,
            String message,
            String code
    ) throws IOException {
        SessionInvalidator.expireAll(sessionRegistry, email);
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        AuthErrorResponse.write(response, status, message, code);
    }

    private boolean authoritiesMatchRoles(Authentication authentication, User user) {
        Set<String> sessionRoles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority != null && !authority.isBlank())
                .map(authority -> authority.startsWith("ROLE_")
                        ? authority.substring("ROLE_".length())
                        : authority)
                .collect(Collectors.toSet());
        return sessionRoles.equals(AccountAccess.roleNames(user));
    }

    private String resolvePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}
