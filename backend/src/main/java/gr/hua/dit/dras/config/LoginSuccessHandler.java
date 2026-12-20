package gr.hua.dit.dras.config;

/* imports */
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.AccountAccess;
import gr.hua.dit.dras.repositories.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.transaction.annotation.Transactional;

@Component
public class LoginSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final UserRepository userRepository;

    public LoginSuccessHandler(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {

        String email = authentication.getName();
        Optional<User> userOpt = userRepository.findByEmail(email);
        if (userOpt.isPresent() && !AccountAccess.hasAccess(userOpt.get())) {
            new SecurityContextLogoutHandler().logout(request, response, authentication);
            AuthErrorResponse.write(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    AccountAccess.REVOKED_MESSAGE,
                    AccountAccess.CODE
            );
            return;
        }
        userOpt.ifPresent(user ->
                userRepository.updateLastLogin(user.getId(), LocalDateTime.now()));

        super.onAuthenticationSuccess(request, response, authentication);
    }
}
