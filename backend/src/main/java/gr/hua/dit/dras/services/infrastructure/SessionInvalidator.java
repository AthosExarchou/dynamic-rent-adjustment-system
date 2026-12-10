package gr.hua.dit.dras.services.infrastructure;

/* imports */
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Expires sessions registered for a principal.
 *
 * Principal names are compared case-insensitively because they are the email
 * addresses used to log in, and those may be typed with different casing.
 */
public final class SessionInvalidator {

    private SessionInvalidator() {
    }

    public static void expireAll(SessionRegistry sessionRegistry, String principalName) {
        expireAllExcept(sessionRegistry, principalName, null);
    }

    public static void expireAllExcept(SessionRegistry sessionRegistry, String principalName, String excludedSessionId) {
        if (sessionRegistry == null || principalName == null || principalName.isBlank()) {
            return;
        }
        for (Object principal : sessionRegistry.getAllPrincipals()) {
            if (!principalName.equalsIgnoreCase(resolveName(principal))) {
                continue;
            }
            for (SessionInformation info : sessionRegistry.getAllSessions(principal, false)) {
                if (excludedSessionId == null || !excludedSessionId.equals(info.getSessionId())) {
                    info.expireNow();
                }
            }
        }
    }

    private static String resolveName(Object principal) {
        if (principal instanceof UserDetails details) {
            return details.getUsername();
        }
        if (principal instanceof String name) {
            return name;
        }
        return String.valueOf(principal);
    }
}
