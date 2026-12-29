package gr.hua.dit.dras.dto;

/* imports */
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The only fields a visitor may set when registering. Request parameters must not
 * be bound to the User entity, because that also exposes its roles and relations.
 */
public class UserRegistrationRequest {

    @NotBlank(message = "Username cannot be empty.")
    @Size(max = 20, message = "Username cannot exceed 20 characters.")
    private String username;

    @NotBlank(message = "Email cannot be empty.")
    @Email(message = "Must be a valid email format.")
    @Size(max = 50, message = "Email cannot exceed 50 characters.")
    private String email;

    @NotBlank(message = "Password cannot be empty.")
    @Size(max = 100, message = "Password cannot exceed 100 characters.")
    private String password;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

}
