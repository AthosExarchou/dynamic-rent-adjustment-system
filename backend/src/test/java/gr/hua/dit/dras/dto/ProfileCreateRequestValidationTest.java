package gr.hua.dit.dras.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileCreateRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void ownerRequestTrimsValuesBeforeConstraints() {
        String name = "a".repeat(20);
        String phone = "1".repeat(25);
        OwnerCreateRequest request = new OwnerCreateRequest();
        request.setUserId(1);
        request.setFirstName(" " + name + " ");
        request.setLastName(" " + name + " ");
        request.setPhoneNumber(" " + phone + " ");

        assertEquals(name, request.getFirstName());
        assertEquals(name, request.getLastName());
        assertEquals(phone, request.getPhoneNumber());
        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void tenantRequestTrimsValuesBeforeConstraints() {
        String name = "a".repeat(20);
        String phone = "1".repeat(25);
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(1);
        request.setFirstName(" " + name + " ");
        request.setLastName(" " + name + " ");
        request.setPhoneNumber(" " + phone + " ");

        assertEquals(name, request.getFirstName());
        assertEquals(name, request.getLastName());
        assertEquals(phone, request.getPhoneNumber());
        assertTrue(validator.validate(request).isEmpty());
    }
}
