package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.entities.*;
import gr.hua.dit.dras.model.validation.EmailNormalizer;
import gr.hua.dit.dras.repositories.PasswordResetTokenRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Service
@Transactional
public class UserService implements UserDetailsService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public UserService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            BCryptPasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public Integer saveUser(User user) {
        user.setEmail(EmailNormalizer.normalize(user.getEmail()));
        String passwd= user.getPassword();
        String encodedPassword = passwordEncoder.encode(passwd);
        user.setPassword(encodedPassword);
        user.setPasswordChangedAt(LocalDateTime.now());

        Role role = roleRepository.findByName("USER")
                .orElseThrow(() -> new RuntimeException("USER role not found."));
        Set<Role> roles = new HashSet<>();
        roles.add(role);
        user.setRoles(roles);

        userRepository.save(user);
        return user.getId();
    }

    @Transactional
    public Integer updateUser(User user) {
        userRepository.save(user);
        return user.getId();
    }

    @Override
    @Transactional(noRollbackFor = UsernameNotFoundException.class)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        Optional<User> opt = userRepository.findByEmail(EmailNormalizer.normalize(username));

        if(opt.isEmpty())
            throw new UsernameNotFoundException("User with name: " +username +" not found !");
        else {
            User user = opt.get();
            return new org.springframework.security.core.userdetails.User(
                    user.getEmail(),
                    user.getPassword(),
                    user.getRoles()
                            .stream()
                            .map(role-> new SimpleGrantedAuthority(role.toString()))
                            .collect(Collectors.toSet())
            );
        }
    }

    @Transactional(readOnly = true)
    public Integer getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new IllegalStateException("User is not authenticated.");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new IllegalStateException(
                        "User not found: " + authentication.getName()
                ));
        return user.getId();
    }

    @Transactional(readOnly = true)
    public boolean isUserOwner() {
        Integer currentUserId = getCurrentUserId();
        User currentUser = getUser(currentUserId);
        for (Role role : currentUser.getRoles()) {
            if ("OWNER".equals(role.getName())) {
                return true;
            }
        }
        return false;
    }

    @Transactional
    public void deleteUser(Integer userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        passwordResetTokenRepository.deleteAllByUserId(userId);
        userRepository.delete(user);
    }

    @Transactional(readOnly = true)
    public List<User> getUsers() {
        return userRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<User> getAdminUsers() {
        return userRepository.findAll().stream()
                .filter(u -> u.getRoles() != null && u.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName())))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public User getUser(Integer userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException(
                        "User with id " + userId + " not found"
                ));
    }

    @Transactional(readOnly = true)
    public User getUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("User not found: " + email));
    }

    @Transactional(readOnly = true)
    public boolean currentUserHasRole(String roleName) {
        Integer currentUserId = getCurrentUserId();
        User currentUser = getUser(currentUserId);
        return currentUser.getRoles().stream()
                .anyMatch(r -> r.getName().equals(roleName));
    }

    @Transactional(readOnly = true)
    public Optional<User> getCurrentUserOptional() {

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        if (auth == null || !auth.isAuthenticated() ||
                auth instanceof AnonymousAuthenticationToken) {

            return Optional.empty(); // unauthenticated
        }
        return userRepository.findByEmail(auth.getName());
    }

    @Transactional(readOnly = true)
    public void assertNotAdmin(User user) {
        boolean isAdmin = user.getRoles().stream()
                .anyMatch(r -> r.getName().equals("ADMIN"));
        boolean isSystem = user.getOwner() != null && user.getOwner().isSystemOwner();

        if (isAdmin) {
            throw new AccessDeniedException("Administrator account cannot be modified.");
        }
        if (isSystem) {
            throw new AccessDeniedException("System account cannot be modified.");
        }
    }

    @Transactional(readOnly = true)
    public boolean isUsernameTaken(String username, Integer excludeUserId) {
        return userRepository.findByUsername(username)
                .filter(user -> !user.getId().equals(excludeUserId))
                .isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isEmailTaken(String email, Integer excludeUserId) {
        return userRepository.findByEmail(EmailNormalizer.normalize(email))
                .filter(user -> !user.getId().equals(excludeUserId))
                .isPresent();
    }

    public void refreshAuthenticationRoles(User user) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            if (user.getEmail() != null && user.getEmail().equalsIgnoreCase(auth.getName())) {
                Set<GrantedAuthority> updatedAuthorities = user.getRoles().stream()
                        .map(role -> new SimpleGrantedAuthority(role.getName()))
                        .collect(Collectors.toSet());
                Authentication newAuth = new UsernamePasswordAuthenticationToken(
                        auth.getPrincipal(),
                        auth.getCredentials(),
                        updatedAuthorities
                );
                SecurityContextHolder.getContext().setAuthentication(newAuth);

                try {
                    ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
                    if (attributes != null) {
                        HttpServletRequest req = attributes.getRequest();
                        HttpSession session = req.getSession(false);
                        if (session != null) {
                            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, SecurityContextHolder.getContext());
                        }
                    }
                } catch (Exception ignored) {
                    // Non-web or test context where RequestContextHolder is unavailable
                }
            }
        }
    }

}
