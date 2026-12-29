package gr.hua.dit.dras.config;

/* imports */
import gr.hua.dit.dras.repositories.UserRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(securedEnabled = true)
public class SecurityConfig {

    @Value("${app.public-url}")
    private String appPublicUrl;

    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> origins = new java.util.ArrayList<>(List.of(
                "http://localhost:5173", "http://localhost:3000", "http://localhost:8080", "http://localhost:8082", "http://localhost",
                "http://89.168.95.36", "http://dras.abrdns.com", "https://dras.abrdns.com"
        ));
        if (appPublicUrl != null && !appPublicUrl.isBlank() && !origins.contains(appPublicUrl)) {
            origins.add(appPublicUrl);
        }
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
                                           @Value("${app.scraper.api-key:}") String scraperApiKey,
                                           @Value("${app.cookie.secure:false}") boolean secureCookies,
                                           ObjectProvider<UserRepository> userRepositoryProvider,
                                           SessionRegistry sessionRegistry) throws Exception {
        UserRepository userRepository = userRepositoryProvider.getIfAvailable();
        if (userRepository != null) {
            http.addFilterBefore(new AccountAccessFilter(userRepository, sessionRegistry),
                    UsernamePasswordAuthenticationFilter.class);
        }

        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))

                /* Service-to-service authentication for the analytics scraper */
                .addFilterBefore(new ScraperApiKeyFilter(scraperApiKey),
                        UsernamePasswordAuthenticationFilter.class)

                .authorizeHttpRequests((requests) -> requests
                        /* Static Resources */
                        .requestMatchers("/images/**", "/js/**", "/css/**").permitAll()

                        /* Public Web Endpoints */
                        .requestMatchers(
                                "/", "/home",
                                "/listings", "/listings/", "/listings/local", "/listings/filter", "/listings/price-suggestion", "/listings/{id:[0-9]+}",
                                "/contact/contactus", "/contact/send",
                                "/privacy", "/about", "/TermsOfService",
                                "/login", "/register", "/saveUser", "/error"
                        ).permitAll()

                        /* REST Auth Endpoints */
                        .requestMatchers("/auth/**").permitAll()

                        /* Swagger & API Docs */
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/webjars/**", "/swagger-resources/**").permitAll()

                        /* Actuator health/info */
                        .requestMatchers("/actuator/health", "/actuator/info").permitAll()

                        /* Protected API Endpoints */
                        .requestMatchers("/external-import/**").hasAuthority("ADMIN")

                        /* Role-specific checks are handled by @Secured in the controllers */
                        .anyRequest().authenticated()
                )

                .csrf((csrf) -> {
                        CookieCsrfTokenRepository tokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
                        tokenRepository.setCookiePath("/");
                        tokenRepository.setCookieName("XSRF-TOKEN-DRAS");
                        tokenRepository.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secureCookies));

                        /* CSRF is only waived for scraper requests that present the API key header.
                           Browser sessions keep standard CSRF protection. */
                        RequestMatcher scraperCsrfExempt = request -> {
                            String path = request.getRequestURI().substring(request.getContextPath().length());
                            String key = request.getHeader(ScraperApiKeyFilter.HEADER_NAME);
                            return path.startsWith("/external-import/") && key != null && !key.isBlank();
                        };

                        csrf.csrfTokenRepository(tokenRepository)
                            .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                            .ignoringRequestMatchers("/auth/login", "/auth/logout", "/auth/forgot-password", "/auth/reset-password")
                            .ignoringRequestMatchers(scraperCsrfExempt);
                })
                .addFilterAfter(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
                        CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
                        if (csrfToken != null) {
                            csrfToken.getToken();
                        }
                        filterChain.doFilter(request, response);
                    }
                }, BasicAuthenticationFilter.class)

                /* Anonymous requests get a JSON 401. */
                .exceptionHandling((exceptions) -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> AuthErrorResponse.write(
                                response,
                                HttpServletResponse.SC_UNAUTHORIZED,
                                AuthErrorResponse.SESSION_EXPIRED_MESSAGE,
                                AuthErrorResponse.SESSION_EXPIRED_CODE
                        ))
                )

                .logout((logout) -> logout
                        /* Clear session and redirect to home on logout */
                        .logoutSuccessUrl("/")
                        .invalidateHttpSession(true)
                        .permitAll()
                )

                .sessionManagement((session) -> session
                        .maximumSessions(-1)
                        .sessionRegistry(sessionRegistry)
                        .expiredSessionStrategy(event -> AuthErrorResponse.write(
                                event.getResponse(),
                                HttpServletResponse.SC_UNAUTHORIZED,
                                AuthErrorResponse.SESSION_EXPIRED_MESSAGE,
                                AuthErrorResponse.SESSION_EXPIRED_CODE
                        ))
                );

        return http.build();

    }

}
