package gr.hua.dit.dras.repositories;

/* imports */
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.User;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import gr.hua.dit.dras.services.domain.ImageStorageService;
import gr.hua.dit.dras.services.domain.ListingService;
import gr.hua.dit.dras.services.domain.OwnerService;
import gr.hua.dit.dras.services.domain.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.data.domain.Pageable.unpaged;

@DataJpaTest
class ListingFilterSpecificationTest {

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private ListingRepository listingRepository;

    private ListingService listingService;

    private Listing listingPanormouStudio;
    private Listing listingGlyfadaPenthouse;
    private Listing listingKifisiaMaisonette;
    private Listing listingKypseliFlat;
    private Listing listingPendingApartment;
    private Listing listingRejectedMaisonette;
    private Owner owner;
    private Owner otherOwner;

    @BeforeEach
    void setUp() {
        listingService = new ListingService(
                listingRepository,
                mock(OwnerService.class),
                mock(TenantService.class),
                mock(ImageStorageService.class));

        owner = createOwner("ownerFilter", "owner.filter@example.com");
        otherOwner = createOwner("otherOwnerFilter", "other.owner.filter@example.com");

        // Panormou Studio
        listingPanormouStudio = createListing(
                "Modern Studio in Panormou",
                "Ambelokipi Metro Station",
                "Fully furnished studio close to blue line metro station with central heating",
                450, 30, PropertyType.STUDIO,
                "Panormou 15, Athens 11524",
                1, 1, 2005, false, ListingStatus.APPROVED
        );

        // Glyfada Penthouse
        listingGlyfadaPenthouse = createListing(
                "Luxury Penthouse in Glyfada",
                "Sea View Riviera",
                "Modern high-floor apartment with fireplace, large veranda, and underground parking",
                1500, 125, PropertyType.APARTMENT,
                "Poseidonos 22, Glyfada 16674",
                3, 2, 2018, true, ListingStatus.APPROVED
        );

        // Kifisia Maisonette
        listingKifisiaMaisonette = createListing(
                "Traditional Maisonette in Kifisia",
                "Quiet Green Suburb",
                "Detached family maisonette with private garden, barbecue, and autonomous heating",
                1800, 180, PropertyType.MAISONETTE,
                "Kolokotroni 5, Kifisia 14562",
                4, 3, 2010, false, ListingStatus.APPROVED
        );

        // Kypseli Flat
        listingKypseliFlat = createListing(
                "Economical Flat in Kypseli",
                "Fokionos Negri Pedestrian Area",
                "Cozy student apartment near bus lines and supermarket",
                350, 45, PropertyType.APARTMENT,
                "Drosopoulou 80, Athens 11257",
                1, 1, 1970, true, ListingStatus.APPROVED
        );

        // Pending Apartment in Athens Center
        listingPendingApartment = createListing(
                "Pending Center Apartment",
                "Syntagma Square",
                "Under review apartment in the heart of Athens",
                450, 50, PropertyType.APARTMENT,
                "Solonos 10, Athens 10673",
                1, 1, 2000, false, ListingStatus.PENDING
        );

        // Rejected Maisonette in Glyfada
        listingRejectedMaisonette = createListing(
                "Rejected Luxury Villa",
                "Sea View",
                "Rejected listing containing inappropriate photos",
                1400, 150, PropertyType.MAISONETTE,
                "Poseidonos 99, Glyfada 16675",
                3, 2, 2020, false, ListingStatus.REJECTED
        );

        listingPanormouStudio.setOwner(owner);
        listingPendingApartment.setOwner(owner);
        listingGlyfadaPenthouse.setOwner(otherOwner);

        entityManager.flush();
        entityManager.clear();
    }

    private Owner createOwner(String username, String email) {
        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setPassword("password");
        entityManager.persistAndFlush(user);

        Owner owner = new Owner("Filter", "Owner", "+30" + username.hashCode(), false);
        owner.setUser(user);
        return entityManager.persistAndFlush(owner);
    }

    private Listing createListing(String title, String subtitle, String description,
                                  int price, int sizeM2, PropertyType type,
                                  String address, int bedrooms, int bathrooms,
                                  int yearBuilt, boolean external, ListingStatus status) {
        Listing listing = new Listing();
        listing.setTitle(title);
        listing.setSubtitle(subtitle);
        listing.setDescription(description);
        listing.setPrice(price);
        listing.setPricePerM2(Math.max(1, price / (sizeM2 > 0 ? sizeM2 : 1)));
        listing.setSizeM2(sizeM2);
        listing.setPropertyType(type);
        listing.setRentalDuration(RentalDuration.LONG_TERM);
        listing.setAddress(address);
        listing.setBedrooms(bedrooms);
        listing.setBathrooms(bathrooms);
        listing.setYearBuilt(yearBuilt);
        listing.setExternal(external);
        listing.setStatus(status);
        if (external) {
            listing.setSourceUrl("https://example.com/item/" + Math.abs((title + address).hashCode()));
        }
        return entityManager.persistAndFlush(listing);
    }

    private void setUpdatedAtNative(Integer listingId, Instant instant) {
        entityManager.getEntityManager()
                .createNativeQuery("UPDATE listings SET updated_at = :dt WHERE id = :id")
                .setParameter("dt", instant)
                .setParameter("id", listingId)
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();
    }

    /* Status Invariant & Default Filter */

    @Test
    @DisplayName("Empty filter returns only all APPROVED listings, excluding PENDING and REJECTED")
    void filter_DefaultFilter_ReturnsAllApprovedOnly() {
        ListingFilterDTO filter = new ListingFilterDTO();

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingGlyfadaPenthouse.getId(),
                        listingKifisiaMaisonette.getId(),
                        listingKypseliFlat.getId()
                );
    }

    @Test
    @DisplayName("Filtered listings are ordered by updatedAt descending, then id descending")
    void filter_DefaultFilter_HasStableOrder() {
        Instant now = Instant.now();
        setUpdatedAtNative(listingKypseliFlat.getId(), now.minus(1, ChronoUnit.DAYS));
        setUpdatedAtNative(listingPanormouStudio.getId(), now.minus(2, ChronoUnit.DAYS));
        setUpdatedAtNative(listingKifisiaMaisonette.getId(), now.minus(3, ChronoUnit.DAYS));
        setUpdatedAtNative(listingGlyfadaPenthouse.getId(), now.minus(4, ChronoUnit.DAYS));

        ListingFilterDTO filter = new ListingFilterDTO();
        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(
                        listingKypseliFlat.getId(),
                        listingPanormouStudio.getId(),
                        listingKifisiaMaisonette.getId(),
                        listingGlyfadaPenthouse.getId()
                );

        Instant sharedTime = now.minus(10, ChronoUnit.DAYS);
        setUpdatedAtNative(listingPanormouStudio.getId(), sharedTime);
        setUpdatedAtNative(listingGlyfadaPenthouse.getId(), sharedTime);
        setUpdatedAtNative(listingKifisiaMaisonette.getId(), sharedTime);
        setUpdatedAtNative(listingKypseliFlat.getId(), sharedTime);

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(
                        listingKypseliFlat.getId(),
                        listingKifisiaMaisonette.getId(),
                        listingGlyfadaPenthouse.getId(),
                        listingPanormouStudio.getId()
                );
    }

    @Test
    @DisplayName("Public listings exclude non-approved rows and use the same order as filtered listings")
    void getListings_DefaultOrder() {
        Instant sharedTime = Instant.now().minus(10, ChronoUnit.DAYS);
        setUpdatedAtNative(listingPanormouStudio.getId(), sharedTime);
        setUpdatedAtNative(listingPendingApartment.getId(), sharedTime);
        setUpdatedAtNative(listingKypseliFlat.getId(), sharedTime);
        setUpdatedAtNative(listingGlyfadaPenthouse.getId(), sharedTime);
        setUpdatedAtNative(listingKifisiaMaisonette.getId(), sharedTime);
        setUpdatedAtNative(listingRejectedMaisonette.getId(), sharedTime);

        assertThat(listingService.getListings())
                .extracting(Listing::getId)
                .containsExactly(
                        listingKypseliFlat.getId(),
                        listingKifisiaMaisonette.getId(),
                        listingGlyfadaPenthouse.getId(),
                        listingPanormouStudio.getId()
                );
    }

    @Test
    @DisplayName("Local public listings exclude non-approved and external rows")
    void getLocalListings_ExcludesNonApprovedAndExternal() {
        assertThat(listingService.getLocalListings())
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    @Test
    @DisplayName("Pending and Rejected listings are never returned even when search matches their fields")
    void filter_UnapprovedListings_NeverReturned() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Solonos"); // matches listingPendingApartment

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEmpty();

        filter.setSearch("Inappropriate"); // matches listingRejectedMaisonette
        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEmpty();
    }

    /* Keyword Search */

    @Test
    @DisplayName("Search keyword matches title case-insensitively")
    void filter_Search_MatchesTitleCaseInsensitively() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("pEnThOuSe");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingGlyfadaPenthouse.getId());
    }

    @Test
    @DisplayName("Search keyword matches subtitle case-insensitively")
    void filter_Search_MatchesSubtitleCaseInsensitively() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("aMbElOkIpI");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());
    }

    @Test
    @DisplayName("Search keyword matches address case-insensitively")
    void filter_Search_MatchesAddressCaseInsensitively() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("drosopoulou");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKypseliFlat.getId());
    }

    @Test
    @DisplayName("Search keyword matches description case-insensitively")
    void filter_Search_MatchesDescriptionCaseInsensitively() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("GaRdEn");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKifisiaMaisonette.getId());
    }

    @Test
    @DisplayName("Multi-token search requires ALL tokens to match across searchable fields")
    void filter_Search_MultiTokenRequiresAllTokensToMatch() {
        ListingFilterDTO filter = new ListingFilterDTO();
        // "Studio" is in title, "Metro" is in subtitle
        filter.setSearch("Studio Metro");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());

        // "Studio" matches Panormou, but "Glyfada" does not match Panormou
        filter.setSearch("Studio Glyfada");
        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Search keyword with leading/trailing and redundant whitespace is properly tokenized")
    void filter_Search_HandlesWhitespaceCorrectly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("   Panormou     Studio   ");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());
    }

    @Test
    @DisplayName("Search keyword with no match returns empty list")
    void filter_Search_NoMatchReturnsEmpty() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("NonExistentKeywordXYZ");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEmpty();
    }

    /* Title Fallback Search (When 'search' is not provided) */

    @Test
    @DisplayName("Title filter matches title, subtitle, or address when search param is null")
    void filter_TitleFallback_WhenSearchNull() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setTitle("Maisonette");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKifisiaMaisonette.getId());
    }

    @Test
    @DisplayName("Title filter matches when search param is blank")
    void filter_TitleFallback_WhenSearchBlank() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("   ");
        filter.setTitle("Riviera");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingGlyfadaPenthouse.getId());
    }

    /* Price Filtering (minPrice, maxPrice, and ranges) */

    @Test
    @DisplayName("minPrice filters listings with price >= minPrice")
    void filter_MinPriceOnly_FiltersLowerBound() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinPrice(1500);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingGlyfadaPenthouse.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    @Test
    @DisplayName("maxPrice filters listings with price <= maxPrice")
    void filter_MaxPriceOnly_FiltersUpperBound() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxPrice(450);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingKypseliFlat.getId()
                );
    }

    @Test
    @DisplayName("Price range filters listings inclusive of both boundaries")
    void filter_PriceRange_FiltersBothBounds() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinPrice(400);
        filter.setMaxPrice(1600);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingGlyfadaPenthouse.getId()
                );
    }

    /* Property Type Matching */

    @Test
    @DisplayName("PropertyType filters exact enum match")
    void filter_PropertyType_MatchesExactEnum() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setType(PropertyType.STUDIO);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());

        filter.setType(PropertyType.APARTMENT);
        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingGlyfadaPenthouse.getId(),
                        listingKypseliFlat.getId()
                );
    }

    /* Municipality and District Filtering */

    @Test
    @DisplayName("Municipality filters address case-insensitively")
    void filter_Municipality_FiltersAddress() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMunicipality("athens");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingKypseliFlat.getId()
                );

        filter.setMunicipality("kifisia");
        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKifisiaMaisonette.getId());
    }

    @Test
    @DisplayName("District filters address or subtitle case-insensitively")
    void filter_District_FiltersAddressOrSubtitle() {
        ListingFilterDTO filter = new ListingFilterDTO();
        // "Fokionos Negri" is in subtitle of Kypseli flat
        filter.setDistrict("fokionos");

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKypseliFlat.getId());

        // "Poseidonos" is in address of Glyfada penthouse
        filter.setDistrict("poseidonos");
        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingGlyfadaPenthouse.getId());
    }

    /* Bedrooms, Bathrooms, and Year Built Ranges */

    @Test
    @DisplayName("Bedrooms range filters listings inclusive of bounds")
    void filter_BedroomsRange_FiltersCorrectly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBedrooms(3);
        filter.setMaxBedrooms(4);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingGlyfadaPenthouse.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    @Test
    @DisplayName("Bathrooms range filters listings inclusive of bounds")
    void filter_BathroomsRange_FiltersCorrectly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBathrooms(2);
        filter.setMaxBathrooms(3);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingGlyfadaPenthouse.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    @Test
    @DisplayName("YearBuilt range filters listings inclusive of bounds")
    void filter_YearBuiltRange_FiltersCorrectly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinYear(2000);
        filter.setMaxYear(2015);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    /* External vs Local Origin Filtering */

    @Test
    @DisplayName("externalOnly = true returns only scraped listings")
    void filter_ExternalOnlyTrue_ReturnsScrapedOnly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setExternalOnly(true);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingGlyfadaPenthouse.getId(),
                        listingKypseliFlat.getId()
                );
    }

    @Test
    @DisplayName("externalOnly = false returns only direct / platform listings")
    void filter_ExternalOnlyFalse_ReturnsDirectOnly() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setExternalOnly(false);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingKifisiaMaisonette.getId()
                );
    }

    /* Updated At Date Filtering */

    @Test
    @DisplayName("updatedAfter and updatedBefore filter listings by updatedAt timestamp")
    void filter_UpdatedDates_FiltersRangeCorrectly() {
        Instant now = Instant.now();
        // Set historical dates
        setUpdatedAtNative(listingKypseliFlat.getId(), now.minus(30, ChronoUnit.DAYS));
        setUpdatedAtNative(listingKifisiaMaisonette.getId(), now.minus(15, ChronoUnit.DAYS));
        setUpdatedAtNative(listingPanormouStudio.getId(), now.minus(5, ChronoUnit.DAYS));
        setUpdatedAtNative(listingGlyfadaPenthouse.getId(), now.minus(1, ChronoUnit.DAYS));

        // Filter updated between 20 days ago and 10 days ago
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setUpdatedAfter(LocalDate.now().minusDays(20));
        filter.setUpdatedBefore(LocalDate.now().minusDays(10));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingKifisiaMaisonette.getId());

        // Filter updated in the last 7 days
        filter = new ListingFilterDTO();
        filter.setUpdatedAfter(LocalDate.now().minusDays(7));
        filter.setUpdatedBefore(LocalDate.now());

        result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactlyInAnyOrder(
                        listingPanormouStudio.getId(),
                        listingGlyfadaPenthouse.getId()
                );
    }

    /* Multi-Criteria Combined Filter */

    @Test
    @DisplayName("Combined filter with search, price, property type, bedrooms, and origin finds exact match")
    void filter_CombinedMultiCriteria_FindsExactListing() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Studio");
        filter.setMinPrice(400);
        filter.setMaxPrice(600);
        filter.setType(PropertyType.STUDIO);
        filter.setMunicipality("Athens");
        filter.setMinBedrooms(1);
        filter.setMaxBedrooms(1);
        filter.setMinBathrooms(1);
        filter.setMaxBathrooms(1);
        filter.setMinYear(2000);
        filter.setMaxYear(2010);
        filter.setExternalOnly(false);

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result)
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());
    }

    @Test
    @DisplayName("Combined filter with contradictory criteria returns empty list")
    void filter_CombinedMultiCriteria_ContradictoryReturnsEmpty() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Studio");
        filter.setType(PropertyType.APARTMENT); // Contradicts studio

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEmpty();
    }

    /* Owner and pending approval filters */

    @Test
    @DisplayName("Owner filter is scoped to the owner and applies status and shared criteria")
    void filterOwnerListings_ScopedToOwnerAndStatus() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setStatus(ListingStatus.APPROVED);
        filter.setType(PropertyType.STUDIO);

        assertThat(listingService.filterOwnerListings(owner, filter))
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());

        filter = new ListingFilterDTO();
        filter.setStatus(ListingStatus.PENDING);

        assertThat(listingService.filterOwnerListings(owner, filter))
                .extracting(Listing::getId)
                .containsExactly(listingPendingApartment.getId());

        assertThat(listingService.filterOwnerListings(otherOwner, new ListingFilterDTO()))
                .extracting(Listing::getId)
                .containsExactly(listingGlyfadaPenthouse.getId());
    }

    @Test
    @DisplayName("Pending approval filter keeps the PENDING status and applies shared criteria")
    void filterPendingListings_FixedStatusAndCriteria() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Center");

        assertThat(listingService.filterPendingListings(filter))
                .extracting(Listing::getId)
                .containsExactly(listingPendingApartment.getId());

        filter = new ListingFilterDTO();
        filter.setStatus(ListingStatus.APPROVED); // ignored by the pending approval query

        assertThat(listingService.filterPendingListings(filter))
                .extracting(Listing::getId)
                .containsExactly(listingPendingApartment.getId());
    }

    @Test
    @DisplayName("Listing id filter selects one listing and still respects page scope")
    void filter_Id_SelectsExactListing() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setId(listingKypseliFlat.getId());

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(listingKypseliFlat.getId());

        filter = new ListingFilterDTO();
        filter.setId(listingPendingApartment.getId());

        assertThat(listingService.filterPendingListings(filter))
                .extracting(Listing::getId)
                .containsExactly(listingPendingApartment.getId());

        /* An approved listing id must not leak into the pending approval queue */
        filter = new ListingFilterDTO();
        filter.setId(listingKypseliFlat.getId());

        assertThat(listingService.filterPendingListings(filter)).isEmpty();

        /* A pending listing id must not leak into the public filter */
        filter = new ListingFilterDTO();
        filter.setId(listingPendingApartment.getId());

        assertThat(listingService.filterListings(filter, unpaged()).getContent()).isEmpty();

        /* An owner finds their own listing by id, but not another owner's */
        assertThat(listingService.filterOwnerListings(owner, filter))
                .extracting(Listing::getId)
                .containsExactly(listingPendingApartment.getId());
        assertThat(listingService.filterOwnerListings(otherOwner, filter)).isEmpty();
    }

    @Test
    void findApprovedPriceStats_shouldComputeWeightedAverageInputs() {
        var stats = listingRepository.findApprovedPriceStats();

        assertThat(stats).isNotNull();
        assertThat(stats.getListingCount()).isEqualTo(4L);
        double expectedPrice = listingPanormouStudio.getPricePerM2()
                + listingKifisiaMaisonette.getPricePerM2()
                + listingKypseliFlat.getPricePerM2()
                + listingGlyfadaPenthouse.getPricePerM2();
        double expectedWeighted = (listingPanormouStudio.getPricePerM2() * listingPanormouStudio.getSizeM2())
                + (listingKifisiaMaisonette.getPricePerM2() * listingKifisiaMaisonette.getSizeM2())
                + (listingKypseliFlat.getPricePerM2() * listingKypseliFlat.getSizeM2())
                + (listingGlyfadaPenthouse.getPricePerM2() * listingGlyfadaPenthouse.getSizeM2());
        double expectedArea = listingPanormouStudio.getSizeM2()
                + listingKifisiaMaisonette.getSizeM2()
                + listingKypseliFlat.getSizeM2()
                + listingGlyfadaPenthouse.getSizeM2();

        assertThat(stats.getTotalPrice().doubleValue()).isEqualTo(expectedPrice);
        assertThat(stats.getTotalWeighted().doubleValue()).isEqualTo(expectedWeighted);
        assertThat(stats.getTotalArea().doubleValue()).isEqualTo(expectedArea);
    }

    @Test
    @DisplayName("Search treats percent and underscore as literal characters")
    void filter_Search_EscapesLikeWildcards() {
        Listing percentLiteral = createListing(
                "100% Sunny Flat",
                "Center view",
                "Contains literal percent",
                700, 60, PropertyType.APARTMENT,
                "Wildcard 1, Athens 11111",
                2, 1, 2015, false, ListingStatus.APPROVED
        );
        createListing(
                "100 Sunny Flat",
                "Center view",
                "No percent character",
                710, 60, PropertyType.APARTMENT,
                "Wildcard 2, Athens 11111",
                2, 1, 2015, false, ListingStatus.APPROVED
        );
        Listing underscoreLiteral = createListing(
                "Offer Flat",
                "Special_offer view",
                "Contains literal underscore",
                720, 60, PropertyType.APARTMENT,
                "Wildcard 3, Athens 11111",
                2, 1, 2015, false, ListingStatus.APPROVED
        );
        createListing(
                "Offer Flat",
                "SpecialXoffer view",
                "No underscore character",
                730, 60, PropertyType.APARTMENT,
                "Wildcard 4, Athens 11111",
                2, 1, 2015, false, ListingStatus.APPROVED
        );
        entityManager.flush();
        entityManager.clear();

        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("100%");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(percentLiteral.getId());

        filter = new ListingFilterDTO();
        filter.setSearch("special_offer");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(underscoreLiteral.getId());
    }

    @Test
    @DisplayName("Search ignores tokens after the tenth token")
    void filter_Search_CapsTokenCount() {
        ListingFilterDTO filter = new ListingFilterDTO();
        // First 10 tokens match Panormou studio
        StringBuilder tokens = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            tokens.append("Panormou").append(" ");
        }
        tokens.append("NOMATCH");
        filter.setSearch(tokens.toString());

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(listingPanormouStudio.getId());
    }

    @Test
    @DisplayName("Search treats backslash as a literal character")
    void filter_Search_EscapesBackslash() {
        Listing literal = createListing(
                "Loft C:\\temp",
                "Center",
                "Contains literal backslash",
                740, 60, PropertyType.LOFT,
                "Wildcard 5, Athens 11111",
                1, 1, 2017, false, ListingStatus.APPROVED
        );
        entityManager.flush();
        entityManager.clear();

        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("C:\\temp");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(literal.getId());
    }

    @Test
    @DisplayName("Legacy title search also escapes wildcard characters")
    void filter_Title_EscapesLikeWildcards() {
        Listing literal = createListing(
                "Sale_Deal Loft",
                "Center",
                "Legacy title search target",
                900, 55, PropertyType.LOFT,
                "Legacy 2, Athens 11112",
                1, 1, 2018, false, ListingStatus.APPROVED
        );
        createListing(
                "SaleXDeal Loft",
                "Center",
                "Should not match escaped underscore",
                910, 55, PropertyType.LOFT,
                "Legacy 3, Athens 11112",
                1, 1, 2018, false, ListingStatus.APPROVED
        );
        entityManager.flush();
        entityManager.clear();

        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setTitle("sale_deal");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(literal.getId());
    }

    @Test
    @DisplayName("Municipality and district filters escape LIKE wildcard characters")
    void filter_MunicipalityAndDistrict_EscapeLikeWildcards() {
        Listing municipalityLiteral = createListing(
                "Athens Percent",
                "Center",
                "Municipality literal percent",
                800, 60, PropertyType.APARTMENT,
                "Main 1, Athens_100% 11113",
                1, 1, 2010, false, ListingStatus.APPROVED
        );
        createListing(
                "Athens Decoy",
                "Center",
                "Municipality wildcard decoy",
                810, 60, PropertyType.APARTMENT,
                "Main 1, AthensX100Y 11113",
                1, 1, 2010, false, ListingStatus.APPROVED
        );
        Listing districtLiteral = createListing(
                "District Literal",
                "Area_50%",
                "District literal underscore and percent",
                820, 60, PropertyType.APARTMENT,
                "Side 2, Athens 11114",
                1, 1, 2011, false, ListingStatus.APPROVED
        );
        createListing(
                "District Decoy",
                "AreaX50Y",
                "District wildcard decoy",
                830, 60, PropertyType.APARTMENT,
                "Side 3, Athens 11114",
                1, 1, 2011, false, ListingStatus.APPROVED
        );
        entityManager.flush();
        entityManager.clear();

        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMunicipality("Athens_100%");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(municipalityLiteral.getId());

        filter = new ListingFilterDTO();
        filter.setDistrict("Area_50%");

        assertThat(listingService.filterListings(filter, unpaged()).getContent())
                .extracting(Listing::getId)
                .containsExactly(districtLiteral.getId());
    }
}
