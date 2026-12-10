package gr.hua.dit.dras.web.exception;

/* imports */
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.assertThat;

class RestExceptionHandlerTest {

    private final RestExceptionHandler handler = new RestExceptionHandler();

    @Test
    @DisplayName("Null exception message falls back to a generic bad request message")
    void handleBadRequestWithNullMessage() {
        var response = handler.handleBadRequest(new IllegalArgumentException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsEntry("error", "Bad request");
    }

    @Test
    @DisplayName("Exception message is preserved when present")
    void handleBadRequestWithMessage() {
        var response = handler.handleBadRequest(new IllegalStateException("Only approved listings can be rented"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsEntry("error", "Only approved listings can be rented");
    }
}
