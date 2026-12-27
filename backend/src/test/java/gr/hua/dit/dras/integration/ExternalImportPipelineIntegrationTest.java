package gr.hua.dit.dras.integration;

/* imports */
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.config.ScraperApiKeyFilter;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.repositories.ListingRepository;
import gr.hua.dit.dras.repositories.OwnerRepository;
import gr.hua.dit.dras.services.infrastructure.EmailService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.scraper.api-key=test-scraper-key")
@AutoConfigureMockMvc
@Transactional
class ExternalImportPipelineIntegrationTest {

    private static final Path IMAGE_ROOT = Path.of("target/test-images/external-import");

    static {
        try {
            Files.createDirectories(IMAGE_ROOT.resolve("101"));
            Files.writeString(IMAGE_ROOT.resolve("101/a1.jpg"), "test");
            Files.writeString(IMAGE_ROOT.resolve("101/a2.jpg"), "test");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void imageProperties(DynamicPropertyRegistry registry) {
        registry.add("dras.external-images.dir", IMAGE_ROOT::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ListingRepository listingRepository;

    @Autowired
    private OwnerRepository ownerRepository;

    @MockitoBean
    private EmailService emailService;

    @Test
    @DisplayName("Batch import keeps local image paths and rejects source-site URLs")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_PersistsLinkedToSystemOwner() throws Exception {
        String sourceUrl1 = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_1";
        String sourceUrl2 = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_2";

        String batchJson = String.format("""
                [
                    {
                        "title": "Modern Apartment in Pangrati",
                        "description": "Fully renovated with balcony and AC units.",
                        "price": 750,
                        "pricePerM2": 11,
                        "address": "Pangrati 45, Athens",
                        "sizeM2": 70,
                        "yearBuilt": 2015,
                        "propertyType": "διαμέρισμα",
                        "rentalDuration": "LONG_TERM",
                        "sourceUrl": "%s",
                        "images": [
                            "data/images/101/a1.jpg",
                            "data/images/101/a2.jpg",
                            "https://images.spitogatos.gr/blocked.jpg"
                        ]
                    },
                    {
                        "title": "Cozy Studio Near Syntagma",
                        "description": "Walk to metro, quiet street.",
                        "price": 500,
                        "pricePerM2": 14,
                        "address": "Syntagma 10, Athens",
                        "sizeM2": 35,
                        "yearBuilt": 2008,
                        "propertyType": "στούντιο",
                        "rentalDuration": "SHORT_TERM",
                        "sourceUrl": "%s"
                    }
                ]
                """, sourceUrl1, sourceUrl2);

        // Post batch as Admin
        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(2))
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.skipped").value(0));

        // Verify database records
        Optional<Owner> systemOwnerOpt = ownerRepository.findBySystemOwnerTrue();
        assertThat(systemOwnerOpt).isPresent();
        Owner systemOwner = systemOwnerOpt.get();

        Optional<Listing> listing1Opt = listingRepository.findBySourceUrl(sourceUrl1);
        assertThat(listing1Opt).isPresent();
        Listing listing1 = listing1Opt.get();
        assertThat(listing1.isExternal()).isTrue();
        assertThat(listing1.getStatus()).isEqualTo(ListingStatus.APPROVED);
        assertThat(listing1.getOwner().getId()).isEqualTo(systemOwner.getId());
        assertThat(listing1.getPropertyType()).isEqualTo(PropertyType.APARTMENT);
        assertThat(listing1.getRentalDuration()).isEqualTo(RentalDuration.LONG_TERM);
        assertThat(listing1.getPrice()).isEqualTo(750);
        assertThat(listing1.getSizeM2()).isEqualTo(70);
        assertThat(listing1.getPricePerM2()).isEqualTo(11);
        assertThat(listing1.getAddress()).isEqualTo("Pangrati 45, Athens");
        assertThat(listing1.getYearBuilt()).isEqualTo(2015);
        assertThat(listing1.getDateScraped()).isNotNull();
        assertThat(listing1.getImages()).containsExactly(
                "data/images/101/a1.jpg",
                "data/images/101/a2.jpg"
        );

        Optional<Listing> listing2Opt = listingRepository.findBySourceUrl(sourceUrl2);
        assertThat(listing2Opt).isPresent();
        Listing listing2 = listing2Opt.get();
        assertThat(listing2.isExternal()).isTrue();
        assertThat(listing2.getStatus()).isEqualTo(ListingStatus.APPROVED);
        assertThat(listing2.getOwner().getId()).isEqualTo(systemOwner.getId());
        assertThat(listing2.getPropertyType()).isEqualTo(PropertyType.STUDIO);
        assertThat(listing2.getRentalDuration()).isEqualTo(RentalDuration.SHORT_TERM);
        assertThat(listing2.getPrice()).isEqualTo(500);
        assertThat(listing2.getSizeM2()).isEqualTo(35);

        // Re-importing with updated price tests upsert idempotency
        String updateBatchJson = String.format("""
                [
                    {
                        "title": "Modern Apartment in Pangrati (Updated)",
                        "description": "Fully renovated with balcony and AC units.",
                        "price": 800,
                        "pricePerM2": 12,
                        "address": "Pangrati 45, Athens",
                        "sizeM2": 70,
                        "yearBuilt": 2015,
                        "propertyType": "διαμέρισμα",
                        "rentalDuration": "LONG_TERM",
                        "sourceUrl": "%s"
                    }
                ]
                """, sourceUrl1);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBatchJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(1))
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.skipped").value(0));

        Listing updatedListing1 = listingRepository.findBySourceUrl(sourceUrl1).orElseThrow();
        assertThat(updatedListing1.getId()).isEqualTo(listing1.getId()); // Same entity
        assertThat(updatedListing1.getPrice()).isEqualTo(800);
        assertThat(updatedListing1.getTitle()).isEqualTo("Modern Apartment in Pangrati (Updated)");
        assertThat(updatedListing1.getImages()).containsExactly(
                "data/images/101/a1.jpg",
                "data/images/101/a2.jpg"
        );
    }

    @Test
    @DisplayName("Rejecting source-site URLs on update keeps existing local image paths")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_KeepsLocalImagesWhenIncomingUrlsAreRejected() throws Exception {
        String sourceUrl = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_remote";

        String initialJson = String.format("""
                [
                    {
                        "title": "Listing With Local Image",
                        "description": "Local scraped image is kept.",
                        "price": 700,
                        "pricePerM2": 10,
                        "address": "Athens 10",
                        "sizeM2": 70,
                        "propertyType": "διαμέρισμα",
                        "rentalDuration": "LONG_TERM",
                        "sourceUrl": "%s",
                        "images": ["data/images/101/a1.jpg"]
                    }
                ]
                """, sourceUrl);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(initialJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        String updateJson = String.format("""
                [
                    {
                        "title": "Listing With Remote Image",
                        "description": "Remote image must not be stored.",
                        "price": 720,
                        "pricePerM2": 11,
                        "address": "Athens 10",
                        "sizeM2": 70,
                        "propertyType": "διαμέρισμα",
                        "rentalDuration": "LONG_TERM",
                        "sourceUrl": "%s",
                        "images": ["https://images.spitogatos.gr/blocked.jpg"]
                    }
                ]
                """, sourceUrl);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        Listing updated = listingRepository.findBySourceUrl(sourceUrl).orElseThrow();
        assertThat(updated.getImages()).containsExactly("data/images/101/a1.jpg");
    }

    @Test
    @DisplayName("Batch import calculates missing pricePerM2 fallback")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_CalculatesMissingPricePerM2() throws Exception {
        String url = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_calc";

        String json = String.format("""
                [
                    {
                        "title": "Listing Without Explicit PricePerM2",
                        "description": "Calculates ppm2 from price and size.",
                        "price": 600,
                        "address": "Athens Center 12",
                        "sizeM2": 60,
                        "yearBuilt": 2012,
                        "sourceUrl": "%s"
                    }
                ]
                """, url);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk());

        Listing saved = listingRepository.findBySourceUrl(url).orElseThrow();
        // 600 / 60 = 10
        assertThat(saved.getPricePerM2()).isEqualTo(10);
    }

    @Test
    @DisplayName("Re-importing a disabled listing preserves DISABLED status")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_PreservesDisabledStatusOnReimport() throws Exception {
        String url = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_disabled";

        String initialJson = String.format("""
                [
                    {
                        "title": "Listing to be disabled",
                        "description": "Initial description",
                        "price": 500,
                        "address": "Street 1",
                        "sizeM2": 50,
                        "sourceUrl": "%s"
                    }
                ]
                """, url);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(initialJson))
                .andExpect(status().isOk());

        Listing listing = listingRepository.findBySourceUrl(url).orElseThrow();
        listing.disable();
        listingRepository.saveAndFlush(listing);

        // Re-import
        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(initialJson))
                .andExpect(status().isOk());

        Listing reimported = listingRepository.findBySourceUrl(url).orElseThrow();
        assertThat(reimported.getStatus()).isEqualTo(ListingStatus.DISABLED);
    }

    @Test
    @DisplayName("Import stores the reported scrape date and never moves it back")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_UsesReportedScrapeDate() throws Exception {
        String url = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_scraped";
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate oldDay = today.minusDays(40);

        importWithScrapeDate(url, "\"" + oldDay + "\"");
        Instant endOfOldDay = oldDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        assertThat(dateScrapedOf(url)).isEqualTo(endOfOldDay);

        /* Past the 30-day grace period, so the cleanup can find it */
        assertThat(listingRepository.findStaleExternalListingIds(
                Instant.now().minus(30, ChronoUnit.DAYS), PageRequest.of(0, 1000)))
                .contains(listingRepository.findBySourceUrl(url).orElseThrow().getId());

        LocalDate newerDay = today.minusDays(5);
        Instant endOfNewerDay = newerDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        importWithScrapeDate(url, "\"" + newerDay + "\"");
        assertThat(dateScrapedOf(url)).isEqualTo(endOfNewerDay);

        importWithScrapeDate(url, "\"" + oldDay + "\"");
        assertThat(dateScrapedOf(url)).isEqualTo(endOfNewerDay);
    }

    @Test
    @DisplayName("Import uses the current time when the scrape date is missing or in the future")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_FallsBackToCurrentTimeForScrapeDate() throws Exception {
        String base = "https://spitogatos.gr/listing/" + System.currentTimeMillis();
        LocalDate future = LocalDate.now(ZoneOffset.UTC).plusDays(10);

        Instant before = Instant.now();
        importWithScrapeDate(base + "_nodate", "null");
        importWithScrapeDate(base + "_future", "\"" + future + "\"");
        Instant after = Instant.now();

        assertThat(dateScrapedOf(base + "_nodate")).isBetween(before, after);
        assertThat(dateScrapedOf(base + "_future")).isBetween(before, after);
    }

    private void importWithScrapeDate(String url, String dateJson) throws Exception {
        String json = String.format("""
                [
                    {
                        "title": "Listing with scrape date",
                        "description": "Description",
                        "price": 500,
                        "address": "Street 1",
                        "sizeM2": 50,
                        "sourceUrl": "%s",
                        "dateScraped": %s
                    }
                ]
                """, url, dateJson);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));
    }

    private Instant dateScrapedOf(String url) {
        return listingRepository.findBySourceUrl(url).orElseThrow().getDateScraped();
    }

    @Test
    @DisplayName("Batch import skips invalid entries and processes valid ones")
    @WithMockUser(username = "admin@gmail.com", authorities = {"ADMIN", "USER"})
    void importPipeline_SkipsInvalidEntriesInBatch() throws Exception {
        String validUrl = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_valid";

        // One invalid (missing sourceUrl, invalid yearBuilt 1500) and one valid entry
        String batchJson = String.format("""
                [
                    {
                        "title": "Invalid Listing Missing Source",
                        "description": "Invalid year and missing URL",
                        "price": 400,
                        "address": "Nowhere 1",
                        "sizeM2": 40,
                        "yearBuilt": 1500
                    },
                    {
                        "title": "Valid Independent Listing",
                        "description": "Good description.",
                        "price": 600,
                        "address": "Valid St 10",
                        "sizeM2": 60,
                        "yearBuilt": 2018,
                        "sourceUrl": "%s"
                    }
                ]
                """, validUrl);

        mockMvc.perform(post("/external-import/listings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(2))
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.skipped").value(1));

        assertThat(listingRepository.findBySourceUrl(validUrl)).isPresent();
    }

    @Test
    @DisplayName("Scraper API key authenticates requests without a session or CSRF token")
    void importPipeline_AcceptsScraperApiKey() throws Exception {
        String url = "https://spitogatos.gr/listing/" + System.currentTimeMillis() + "_api_key";

        String json = String.format("""
                [
                    {
                        "title": "Scraper Authorized Listing",
                        "description": "Imported through the service API key.",
                        "price": 700,
                        "address": "Kypseli 10",
                        "sizeM2": 55,
                        "sourceUrl": "%s"
                    }
                ]
                """, url);

        mockMvc.perform(post("/external-import/listings")
                        .header(ScraperApiKeyFilter.HEADER_NAME, "test-scraper-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(1))
                .andExpect(jsonPath("$.imported").value(1));

        assertThat(listingRepository.findBySourceUrl(url)).isPresent();
    }

    @Test
    @DisplayName("Invalid scraper API key is rejected with 401")
    void importPipeline_RejectsInvalidScraperApiKey() throws Exception {
        mockMvc.perform(post("/external-import/listings")
                        .header(ScraperApiKeyFilter.HEADER_NAME, "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isUnauthorized());
    }
}
