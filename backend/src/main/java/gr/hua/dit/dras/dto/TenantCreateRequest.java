package gr.hua.dit.dras.dto;

/* imports */
import gr.hua.dit.dras.model.validation.ProfileValidation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class TenantCreateRequest {

    @NotNull(message = "User ID is required")
    private Integer userId;

    @NotBlank(message = "First name is required")
    @Size(max = ProfileValidation.NAME_MAX_LENGTH, message = "First name cannot exceed 20 characters")
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = ProfileValidation.NAME_MAX_LENGTH, message = "Last name cannot exceed 20 characters")
    private String lastName;

    @NotBlank(message = "Phone number is required")
    @Pattern(
            regexp = ProfileValidation.PHONE_NUMBER_PATTERN,
            message = "Invalid phone number format"
    )
    private String phoneNumber;

    public Integer getUserId() {
        return userId;
    }

    public void setUserId(Integer userId) {
        this.userId = userId;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = ProfileValidation.trim(firstName);
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = ProfileValidation.trim(lastName);
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = ProfileValidation.trim(phoneNumber);
    }
}
