package gr.hua.dit.dras.controllers.tenant;

import gr.hua.dit.dras.dto.TenantCreateRequest;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.services.domain.ListingService;
import gr.hua.dit.dras.services.domain.TenantService;
import gr.hua.dit.dras.services.domain.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.validation.BindingResult;
import org.springframework.validation.ObjectError;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TenantControllerTest {

    @Mock
    private TenantService tenantService;
    @Mock
    private UserService userService;
    @Mock
    private ListingService listingService;

    @Mock
    private BindingResult bindingResult;

    @InjectMocks
    private TenantController tenantController;

    private User currentUser;
    private Listing listing;

    @BeforeEach
    void setUp() {
        currentUser = new User();
        ReflectionTestUtils.setField(currentUser, "id", 1);

        listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 10);
    }

    @Test
    void rentListing_NotTenant_Success() {
        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", "John");
        payload.put("lastName", "Doe");
        payload.put("phoneNumber", "1234567890");

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForCurrentUser("John", "Doe", "1234567890");
        verify(tenantService).submitApplication(listing.getId());
    }

    @Test
    void rentListing_WithNotes_Success() {
        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", "John");
        payload.put("lastName", "Doe");
        payload.put("phoneNumber", "1234567890");
        payload.put("notes", "Looking forward to moving in soon");

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForCurrentUser("John", "Doe", "1234567890");
        verify(tenantService).submitApplication(listing.getId(), "Looking forward to moving in soon");
    }

    @Test
    void rentListing_WithNotesExceeding500Chars_ReturnsBadRequest() {
        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", "John");
        payload.put("lastName", "Doe");
        payload.put("phoneNumber", "1234567890");
        payload.put("notes", "a".repeat(501));

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).submitApplication(anyInt(), anyString());
    }

    @Test
    void rentListing_OwnerWithNotesExceeding500Chars_DoesNotCreateTenantProfile() {
        currentUser.setOwner(new Owner("John", "Doe", "1234567890", false));

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("notes", "a".repeat(501));

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForCurrentUser(any(), any(), any());
        verify(tenantService, never()).submitApplication(anyInt());
        verify(tenantService, never()).submitApplication(anyInt(), anyString());
    }

    @Test
    void rentListing_OwnerProfile_ReusesProfileWithoutProfileFields() {
        currentUser.setOwner(new Owner("John", "Doe", "1234567890", false));

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), new HashMap<>());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForCurrentUser(null, null, null);
        verify(tenantService).submitApplication(listing.getId());
    }

    @Test
    void rentListing_OwnerWithExplicitProfileFields_TrimsValues() {
        currentUser.setOwner(new Owner("John", "Doe", "1234567890", false));

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", " Jane ");
        payload.put("lastName", " Doe ");
        payload.put("phoneNumber", " 0987654321 ");

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForCurrentUser("Jane", "Doe", "0987654321");
    }

    @Test
    void rentListing_OwnerWithSurroundingSpacesWithinLimits_Succeeds() {
        currentUser.setOwner(new Owner("John", "Doe", "1234567890", false));

        String longName = "a".repeat(20);
        String longPhone = "1".repeat(25);
        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", " " + longName + " ");
        payload.put("lastName", " Doe ");
        payload.put("phoneNumber", " " + longPhone + " ");

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForCurrentUser(longName, "Doe", longPhone);
    }

    @Test
    void rentListing_ExistingTenantWithoutApplication_SubmitsOnly() {
        Tenant existingTenant = new Tenant();
        existingTenant.setId(currentUser.getId());
        listing.setApplicants(new java.util.HashSet<>());

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(true);
        when(tenantService.getTenant(null)).thenReturn(existingTenant);

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService, never()).createTenantForCurrentUser(anyString(), anyString(), anyString());
        verify(tenantService).submitApplication(listing.getId());
    }

    @Test
    void rentListing_NotTenant_ValidationError() {
        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(false);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", "");

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), payload);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForCurrentUser(anyString(), anyString(), anyString());
        verify(tenantService, never()).submitApplication(anyInt());
    }

    @Test
    void rentListing_AlreadyTenant_AppliedForListing_ReturnsBadRequest() {
        Tenant existingTenant = new Tenant();
        existingTenant.setId(currentUser.getId());
        Set<Tenant> applicants = Set.of(existingTenant);
        listing.setApplicants(applicants);

        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        when(tenantService.isUserTenant()).thenReturn(true);
        when(tenantService.getTenant(null)).thenReturn(existingTenant);

        ResponseEntity<?> response = tenantController.rentListing(listing.getId(), null);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void rentListing_ExternalListingRejected_DoesNotCreateTenantOrSubmitApplication() {
        when(userService.getCurrentUserId()).thenReturn(currentUser.getId());
        when(userService.getUser(currentUser.getId())).thenReturn(currentUser);
        when(listingService.getListing(listing.getId())).thenReturn(listing);
        doThrow(new IllegalStateException("This listing is imported from an external source and cannot be rented through the platform."))
                .when(tenantService).validateRentalApplicationRights(currentUser, listing);

        Map<String, String> payload = new HashMap<>();
        payload.put("firstName", "John");
        payload.put("lastName", "Doe");
        payload.put("phoneNumber", "1234567890");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> tenantController.rentListing(listing.getId(), payload)
        );

        assertTrue(ex.getMessage().contains("imported from an external source"));
        verify(tenantService, never()).createTenantForCurrentUser(anyString(), anyString(), anyString());
        verify(tenantService, never()).submitApplication(anyInt());
        verify(tenantService, never()).submitApplication(anyInt(), anyString());
    }

    @Test
    void createTenant_Success() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setPhoneNumber("0987654321");

        when(bindingResult.hasErrors()).thenReturn(false);
        when(tenantService.createTenantForUser(
                2, "Jane", "Doe", "0987654321")).thenReturn(new Tenant());

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForUser(2, "Jane", "Doe", "0987654321");
    }

    @Test
    void createTenant_ValidationErrors() {
        TenantCreateRequest request = new TenantCreateRequest();
        when(bindingResult.hasErrors()).thenReturn(true);
        when(bindingResult.getAllErrors()).thenReturn(List.of(new ObjectError("tenantCreateRequest", "error")));

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForUser(anyInt(), anyString(), anyString(), anyString());
    }

    @Test
    void createTenant_MissingFieldsWithExistingOwner_ReusesOwnerDetails() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);

        User targetUser = new User();
        targetUser.setOwner(new Owner("Jane", "Doe", "0987654321", false));

        when(bindingResult.hasErrors()).thenReturn(true);
        when(userService.getUser(2)).thenReturn(targetUser);
        when(tenantService.createTenantForUser(2, null, null, null)).thenReturn(new Tenant());

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForUser(2, null, null, null);
    }

    @Test
    void createTenant_MissingFieldsWithoutOwner_ReturnsBadRequest() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);

        when(bindingResult.hasErrors()).thenReturn(true);
        when(bindingResult.getAllErrors()).thenReturn(List.of(new ObjectError("tenantCreateRequest", "error")));
        when(userService.getUser(2)).thenReturn(new User());

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForUser(anyInt(), any(), any(), any());
    }

    @Test
    void createTenant_MissingFieldsNonexistentUser_ReturnsBadRequest() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(999);

        when(bindingResult.hasErrors()).thenReturn(true);
        when(bindingResult.getAllErrors()).thenReturn(List.of(new ObjectError("tenantCreateRequest", "error")));
        when(userService.getUser(999)).thenThrow(new NoSuchElementException("not found"));

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForUser(anyInt(), any(), any(), any());
    }

    @Test
    void createTenant_TrimsValues() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);
        request.setFirstName(" Jane ");
        request.setLastName(" Doe ");
        request.setPhoneNumber(" 0987654321 ");

        when(bindingResult.hasErrors()).thenReturn(false);
        when(tenantService.createTenantForUser(2, "Jane", "Doe", "0987654321")).thenReturn(new Tenant());

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(tenantService).createTenantForUser(2, "Jane", "Doe", "0987654321");
    }

    @Test
    void createTenant_MalformedPhoneWithExistingOwner_ReturnsBadRequest() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setPhoneNumber("bad");

        when(bindingResult.hasErrors()).thenReturn(true);
        when(bindingResult.getAllErrors()).thenReturn(List.of(new ObjectError("tenantCreateRequest", "error")));

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(tenantService, never()).createTenantForUser(anyInt(), any(), any(), any());
        verify(userService, never()).getUser(anyInt());
    }

    @Test
    void createTenant_Fails_ReturnsBadRequest() {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setUserId(2);
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setPhoneNumber("0987654321");

        when(bindingResult.hasErrors()).thenReturn(false);
        when(tenantService.createTenantForUser(
                2, "Jane", "Doe", "0987654321")).thenReturn(null);

        ResponseEntity<?> response = tenantController.createTenant(request, bindingResult);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void getTenantApplications_Success() {
        Map<String, Object> mockInfo = Map.of(
                "appliedListingIds", List.of(10, 20),
                "rentingListingId", 5,
                "rentalStatus", "APPLIED"
        );
        when(tenantService.getTenantApplicationsInfo()).thenReturn(mockInfo);

        ResponseEntity<?> response = tenantController.getTenantApplications();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(mockInfo, response.getBody());
        verify(tenantService).getTenantApplicationsInfo();
    }
}
