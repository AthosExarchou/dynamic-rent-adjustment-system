package gr.hua.dit.dras.config;

/* imports */
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

/**
 * Writes consistent JSON error bodies for authentication and session failures.
 */
final class AuthErrorResponse {

    static final String SESSION_EXPIRED_CODE = "SESSION_EXPIRED";
    static final String SESSION_EXPIRED_MESSAGE = "Your session has expired. Please sign in again.";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AuthErrorResponse() {
    }

    static void write(HttpServletResponse response, int status, String message, String code)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        MAPPER.writeValue(response.getWriter(), Map.of("error", message, "code", code));
    }
}
