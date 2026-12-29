package gr.hua.dit.dras.integration;

/* imports */
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.RoleRepository;
import gr.hua.dit.dras.repositories.UserRepository;
import gr.hua.dit.dras.services.domain.ImageStorageService;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Covers account takeover, login limits, session reuse, and photo ownership over HTTP.
 *
 * Requests commit for real because session cleanup runs after commit, so the class
 * uses its own database. open-in-view is on to match the dev and prod profiles.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:securityregression;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.open-in-view=true",
        "dras.upload-dir=target/test-uploads/security-regression"
})
@AutoConfigureMockMvc
class SecurityRegressionIntegrationTest {

    private static final String ORIGINAL_PASSWORD = "Original123!";
    private static final String OTHER_PASSWORD = "Different456!";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private ListingRepository listingRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private ImageStorageService imageStorageService;

    @MockitoBean
    private EmailService emailService;

    @Test
    @DisplayName("Registration ignores nested fields that would create a second account with ADMIN")
    void registration_NestedFields_DoNotCreateAdmin() throws Exception {
        String carrier = uniqueName();
        String hidden = uniqueName();
        Integer adminRoleId = roleRepository.findByName("ADMIN").orElseThrow().getId();

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("username", carrier)
                        .param("email", email(carrier))
                        .param("password", ORIGINAL_PASSWORD)
                        .param("roles", adminRoleId.toString())
                        .param("owner.firstName", "A")
                        .param("owner.lastName", "B")
                        .param("owner.phoneNumber", uniquePhone())
                        .param("owner.user.username", hidden)
                        .param("owner.user.email", email(hidden))
                        .param("owner.user.password", passwordEncoder.encode(ORIGINAL_PASSWORD))
                        .param("owner.user.roles", adminRoleId.toString()))
                .andExpect(status().isOk());

        assertThat(userRepository.findByEmail(email(hidden))).isEmpty();
        assertThat(roleNames(email(carrier))).containsExactly("USER");
        assertThat(hasOwnerProfile(email(carrier))).isFalse();
    }

    @Test
    @DisplayName("Registration cannot replace the password of an existing account")
    void registration_NestedUserId_DoesNotChangeExistingPassword() throws Exception {
        String victim = uniqueName();
        Integer victimId = createUser(victim, "USER", "ADMIN");
        String carrier = uniqueName();

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("username", carrier)
                        .param("email", email(carrier))
                        .param("password", ORIGINAL_PASSWORD)
                        .param("owner.firstName", "A")
                        .param("owner.lastName", "B")
                        .param("owner.phoneNumber", uniquePhone())
                        .param("owner.user", victimId.toString())
                        .param("owner.user.password", passwordEncoder.encode(OTHER_PASSWORD)))
                .andExpect(status().isOk());

        User unchanged = userRepository.findById(victimId).orElseThrow();
        assertThat(passwordEncoder.matches(ORIGINAL_PASSWORD, unchanged.getPassword())).isTrue();
    }

    @Test
    @DisplayName("Registration with a user id creates a new account and leaves the existing one alone")
    void registration_UserIdParameter_DoesNotLoadExistingAccount() throws Exception {
        String victim = uniqueName();
        Integer victimId = createUser(victim, "USER");
        String attacker = uniqueName();

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("user", victimId.toString())
                        .param("id", victimId.toString())
                        .param("username", attacker)
                        .param("email", email(attacker))
                        .param("password", OTHER_PASSWORD))
                .andExpect(status().isOk());

        User unchanged = userRepository.findById(victimId).orElseThrow();
        assertThat(unchanged.getUsername()).isEqualTo(victim);
        assertThat(unchanged.getEmail()).isEqualTo(email(victim));
        assertThat(userRepository.findByEmail(email(attacker)).orElseThrow().getId()).isNotEqualTo(victimId);
    }

    @Test
    @DisplayName("POST /login does not authenticate, so /auth/login is the only way to sign in")
    void formLogin_IsNotAvailable() throws Exception {
        String name = uniqueName();
        createUser(name, "USER");
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/login")
                        .with(csrf())
                        .session(session)
                        .param("username", email(name))
                        .param("password", ORIGINAL_PASSWORD))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(get("/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Anonymous requests get 401 SESSION_EXPIRED for every HTTP method")
    void anonymousRequests_ReturnSessionExpired() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/favourites"),
                post("/favourites/1").with(csrf()),
                put("/notifications/1/read").with(csrf()),
                delete("/notifications/1").with(csrf()))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
        }
    }

    @Test
    @DisplayName("GET /login stays public and answers 401")
    void loginPath_StaysPublic() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Please authenticate via /api/auth/login"));
    }

    @Test
    @DisplayName("Changing the email ends every session, so none can reach a later account with the old address")
    void emailChange_EndsOtherSessions() throws Exception {
        String name = uniqueName();
        Integer userId = createUser(name, "USER");
        MockHttpSession current = login(email(name));
        MockHttpSession other = login(email(name));

        mockMvc.perform(post("/user/" + userId)
                        .with(csrf())
                        .session(current)
                        .param("username", name)
                        .param("email", email(uniqueName())))
                .andExpect(status().isOk());
        createUserWithEmail(uniqueName(), email(name), "USER");

        assertThat(current.isInvalid()).isTrue();
        mockMvc.perform(get("/auth/me").session(other))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
    }

    @Test
    @DisplayName("Deleting an account ends every session, so none can reach a later account with the same address")
    void selfDeletion_EndsOtherSessions() throws Exception {
        String name = uniqueName();
        createUser(name, "USER");
        MockHttpSession current = login(email(name));
        MockHttpSession other = login(email(name));

        mockMvc.perform(post("/user/delete/self")
                        .with(csrf())
                        .session(current)
                        .param("confirmationPhrase", "DELETE MY ACCOUNT")
                        .param("password", ORIGINAL_PASSWORD))
                .andExpect(status().isOk());
        createUserWithEmail(uniqueName(), email(name), "USER");

        mockMvc.perform(get("/auth/me").session(other))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
    }

    @Test
    @DisplayName("Account deletion succeeds when a parallel request ends the session first")
    void selfDeletion_ParallelRequestEndsSession_StillReturnsOk() throws Exception {
        String name = uniqueName();
        createUser(name, "USER");
        MockHttpSession session = login(email(name));
        AtomicInteger parallelStatus = new AtomicInteger();

        /* The email is sent after the sessions expire and before the response is written */
        doAnswer(invocation -> {
            CompletableFuture.runAsync(() -> {
                try {
                    parallelStatus.set(mockMvc.perform(get("/auth/me").session(session))
                            .andReturn().getResponse().getStatus());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(10, TimeUnit.SECONDS);
            return null;
        }).when(emailService).sendAccountDeletionEmail(eq(email(name)), any(), any());

        mockMvc.perform(post("/user/delete/self")
                        .with(csrf())
                        .session(session)
                        .param("confirmationPhrase", "DELETE MY ACCOUNT")
                        .param("password", ORIGINAL_PASSWORD))
                .andExpect(status().isOk());

        assertThat(parallelStatus).hasValue(401);
        assertThat(session.isInvalid()).isTrue();
        assertThat(userRepository.findByEmail(email(name))).isEmpty();
    }

    @Test
    @DisplayName("Creating a listing with another owner's photo path does not attach the photo")
    void createListing_ForeignImagePath_IsIgnored() throws Exception {
        Path photo = storedPhoto();
        Integer victimListingId = createOwnedListing(createOwner(uniqueName()), imagePath(photo));
        String attacker = uniqueName();
        createOwner(attacker);
        MockHttpSession session = login(email(attacker));
        String title = "Copy " + uniqueName();

        mockMvc.perform(listingForm("/listings/new", title, session).param("images", imagePath(photo)))
                .andExpect(status().isOk());

        Integer copyId = listingRepository.findAll().stream()
                .filter(listing -> title.equals(listing.getTitle()))
                .findFirst().orElseThrow().getId();
        assertThat(images(copyId)).isEmpty();

        mockMvc.perform(post("/listings/delete/" + copyId).with(csrf()).session(session))
                .andExpect(status().isOk());

        assertThat(photo).exists();
        assertThat(images(victimListingId)).containsExactly(imagePath(photo));
    }

    @Test
    @DisplayName("Editing a listing keeps its own photos and ignores another owner's photo path")
    void editListing_ForeignImagePath_IsIgnored() throws Exception {
        Path foreignPhoto = storedPhoto();
        createOwnedListing(createOwner(uniqueName()), imagePath(foreignPhoto));
        String attacker = uniqueName();
        Path ownPhoto = storedPhoto();
        Path removedPhoto = storedPhoto();
        Integer ownListingId = createOwnedListing(
                createOwner(attacker), imagePath(ownPhoto), imagePath(removedPhoto));
        MockHttpSession session = login(email(attacker));

        mockMvc.perform(listingForm("/listings/edit/" + ownListingId, "First edit", session)
                        .param("images", imagePath(ownPhoto), imagePath(foreignPhoto)))
                .andExpect(status().isOk());

        assertThat(images(ownListingId)).containsExactly(imagePath(ownPhoto));
        assertThat(removedPhoto).doesNotExist();

        mockMvc.perform(listingForm("/listings/edit/" + ownListingId, "Second edit", session))
                .andExpect(status().isOk());

        assertThat(images(ownListingId)).isEmpty();
        assertThat(ownPhoto).doesNotExist();
        assertThat(foreignPhoto).exists();
    }

    @Test
    @DisplayName("Approving a listing whose photos changed after the admin loaded it returns 409")
    void approveListing_PhotosChangedSinceLoad_IsRejected() throws Exception {
        String owner = uniqueName();
        Path keptPhoto = storedPhoto();
        Path removedPhoto = storedPhoto();
        Integer listingId = createOwnedListing(
                createOwner(owner), imagePath(keptPhoto), imagePath(removedPhoto));
        transaction.executeWithoutResult(status ->
                listingRepository.findById(listingId).orElseThrow().setStatus(ListingStatus.PENDING));
        String admin = uniqueName();
        createUser(admin, "USER", "ADMIN");
        MockHttpSession adminSession = login(email(admin));
        Listing loaded = listingRepository.findById(listingId).orElseThrow();

        mockMvc.perform(listingForm("/listings/edit/" + listingId, loaded.getTitle(), login(email(owner)))
                        .param("images", imagePath(keptPhoto)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/listings/approve/" + listingId)
                        .with(csrf())
                        .session(adminSession)
                        .param("version", loaded.getVersion().toString()))
                .andExpect(status().isConflict());

        Listing edited = listingRepository.findById(listingId).orElseThrow();
        assertThat(edited.getStatus()).isEqualTo(ListingStatus.PENDING);

        mockMvc.perform(post("/listings/approve/" + listingId)
                        .with(csrf())
                        .session(adminSession)
                        .param("version", edited.getVersion().toString()))
                .andExpect(status().isOk());

        assertThat(listingRepository.findById(listingId).orElseThrow().getStatus())
                .isEqualTo(ListingStatus.APPROVED);
    }

    private MockHttpServletRequestBuilder listingForm(
            String path, String title, MockHttpSession session) {
        return post(path)
                .with(csrf())
                .session(session)
                .param("title", title)
                .param("description", "Description")
                .param("price", "500")
                .param("pricePerM2", "10")
                .param("address", "Test address")
                .param("sizeM2", "50")
                .param("propertyType", "APARTMENT")
                .param("rentalDuration", "LONG_TERM");
    }

    private MockHttpSession login(String email) throws Exception {
        String payload = String.format("{\"email\":\"%s\",\"password\":\"%s\"}", email, ORIGINAL_PASSWORD);
        return (MockHttpSession) mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    private Integer createUser(String username, String... roles) {
        return createUserWithEmail(username, email(username), roles);
    }

    private Integer createUserWithEmail(String username, String email, String... roles) {
        return transaction.execute(status -> userRepository.save(newUser(username, email, roles)).getId());
    }

    private String createOwner(String username) {
        transaction.executeWithoutResult(status -> {
            User user = newUser(username, email(username), "USER", "OWNER");
            Owner owner = new Owner("Test", "Owner", uniquePhone(), false);
            owner.setUser(user);
            user.setOwner(owner);
            userRepository.save(user);
        });
        return email(username);
    }

    private User newUser(String username, String email, String... roles) {
        User user = new User(username, email, passwordEncoder.encode(ORIGINAL_PASSWORD));
        for (String role : roles) {
            user.getRoles().add(roleRepository.findByName(role).orElseThrow());
        }
        return user;
    }

    private Integer createOwnedListing(String ownerEmail, String... images) {
        return transaction.execute(status -> {
            Listing listing = new Listing();
            listing.setTitle("Listing " + uniqueName());
            listing.setDescription("Description");
            listing.setPrice(500);
            listing.setPricePerM2(10);
            listing.setAddress("Test address");
            listing.setSizeM2(50);
            listing.setPropertyType(PropertyType.APARTMENT);
            listing.setRentalDuration(RentalDuration.LONG_TERM);
            listing.setStatus(ListingStatus.APPROVED);
            listing.setOwner(userRepository.findByEmail(ownerEmail).orElseThrow().getOwner());
            listing.setImages(new ArrayList<>(List.of(images)));
            return listingRepository.save(listing).getId();
        });
    }

    private List<String> images(Integer listingId) {
        return transaction.execute(status ->
                new ArrayList<>(listingRepository.findById(listingId).orElseThrow().getImages()));
    }

    private List<String> roleNames(String email) {
        return transaction.execute(status -> userRepository.findByEmail(email).orElseThrow()
                .getRoles().stream().map(Role::getName).toList());
    }

    private Boolean hasOwnerProfile(String email) {
        return transaction.execute(status ->
                userRepository.findByEmail(email).orElseThrow().getOwner() != null);
    }

    private Path storedPhoto() throws IOException {
        return Files.writeString(
                imageStorageService.getUploadDir().resolve(UUID.randomUUID() + ".jpg"), "photo");
    }

    private static String imagePath(Path photo) {
        return "/images/" + photo.getFileName();
    }

    private static String uniqueName() {
        return "user" + SEQUENCE.incrementAndGet();
    }

    private static String email(String username) {
        return username + "@example.com";
    }

    private static String uniquePhone() {
        return String.format("+3069%08d", SEQUENCE.incrementAndGet());
    }
}
