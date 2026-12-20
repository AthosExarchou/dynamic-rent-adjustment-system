package gr.hua.dit.dras.model;

/* imports */
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import java.util.Set;

/**
 * Defines whether a user account may authenticate and use the platform.
 *
 * USER is the base account role. Removing it disables the whole account
 * while keeping OWNER and TENANT roles and profiles dormant until an
 * administrator restores USER.
 */
public final class AccountAccess {

    public static final String CODE = "ACCOUNT_DISABLED";
    public static final String REVOKED_MESSAGE =
            "Your account access was revoked by an administrator. Contact an administrator to restore it.";

    private AccountAccess() {
    }

    public static boolean hasAccess(User user) {
        Set<String> roles = roleNames(user);
        return roles.contains("USER") || roles.contains("ADMIN");
    }

    public static Set<String> roleNames(User user) {
        if (user == null || user.getRoles() == null) {
            return Set.of();
        }
        return user.getRoles().stream()
                .filter(role -> role != null && role.getName() != null)
                .map(Role::getName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
