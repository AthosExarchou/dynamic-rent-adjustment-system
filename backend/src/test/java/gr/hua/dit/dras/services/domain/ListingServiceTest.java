package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.dto.ListingFilterDTO;
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.entities.Owner;
import gr.hua.dit.dras.entities.Tenant;
import gr.hua.dit.dras.repositories.ListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import gr.hua.dit.dras.model.enums.PropertyType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.data.domain.Pageable.unpaged;

import org.springframework.security.access.AccessDeniedException;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.entities.Role;
import gr.hua.dit.dras.entities.User;
import org.junit.jupiter.api.DisplayName;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
public class ListingServiceTest {

    @Mock
    private ListingRepository listingRepository;

    @Mock
    private OwnerService ownerService;

    @Mock
    private TenantService tenantService;

    @Mock
    private ImageStorageService imageStorageService;

    @InjectMocks
    private ListingService listingService;

    @Test
    void getListing_shouldReturnListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        Listing result = listingService.getListing(1);

        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1);
    }

    @Test
    void getListing_shouldThrowWhenNotFound() {
        when(listingRepository.findById(1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listingService.getListing(1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void saveListing_externalWithoutDateScraped_shouldSetDateScraped() {
        Listing listing = new Listing();
        listing.setExternal(true);
        listing.setDateScraped(null);

        listingService.saveListing(listing);

        assertThat(listing.getDateScraped()).isNotNull();
        verify(listingRepository).save(listing);
    }

    @Test
    void saveListing_local_shouldClearDateScraped() {
        Listing listing = new Listing();
        listing.setExternal(false);
        listing.setDateScraped(Instant.now());

        listingService.saveListing(listing);

        assertThat(listing.getDateScraped()).isNull();
        verify(listingRepository).save(listing);
    }

    @Test
    void deleteListing_shouldThrowIfExternal() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setExternal(true);
        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> listingService.deleteListing(1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("External listings cannot be deleted manually");
    }

    @Test
    void deleteListing_shouldDeleteAndUnassign() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setExternal(false);

        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 10);
        listing.setTenant(tenant);

        Owner owner = new Owner();
        ReflectionTestUtils.setField(owner, "id", 20);
        owner.setListings(new ArrayList<>(List.of(listing)));
        listing.setOwner(owner);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.deleteListing(1);

        verify(tenantService).unassignTenantFromListing(1, 10);
        verify(ownerService).unassignOwnerFromListing(1);
        verify(listingRepository).delete(listing);
        assertThat(owner.getListings()).doesNotContain(listing);
    }

    @Test
    void deleteListing_shouldDeleteUploadedImages() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setExternal(false);
        listing.setImages(List.of("/images/owned.jpg"));

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.deleteListing(1);

        verify(imageStorageService).deleteImages(List.of("/images/owned.jpg"));
    }

    @Test
    void filterListings_shouldCallRepositoryWithSpecification() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setTitle("Test");
        filter.setMinPrice(100);
        filter.setMaxPrice(500);

        List<Listing> expectedListings = List.of(new Listing(), new Listing());
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class))).thenReturn(new PageImpl<>(expectedListings));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEqualTo(expectedListings);
        verify(listingRepository).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_withSearchKeyword_shouldCallRepositoryWithSpecification() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Athens Studio");

        List<Listing> expectedListings = List.of(new Listing());
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class))).thenReturn(new PageImpl<>(expectedListings));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEqualTo(expectedListings);
        verify(listingRepository).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldClampPageSizeAndRejectUnknownSort() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        listingService.filterListings(filter, PageRequest.of(2, 5000, Sort.by("password")));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        Pageable used = captor.getValue();
        assertThat(used.getPageNumber()).isEqualTo(2);
        assertThat(used.getPageSize()).isEqualTo(100);
        assertThat(used.getSort()).isEqualTo(Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id")));
    }

    @Test
    void filterListings_shouldKeepWhitelistedSort() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        listingService.filterListings(filter, PageRequest.of(0, 5, Sort.by("price").ascending()));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        assertThat(captor.getValue().getSort()).isEqualTo(Sort.by(Sort.Order.asc("price"), Sort.Order.desc("id")));
        assertThat(captor.getValue().getPageSize()).isEqualTo(5);
    }

    @Test
    void filterListings_shouldNormalizeUnpagedInput() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        listingService.filterListings(filter, org.springframework.data.domain.Pageable.unpaged());

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        Pageable used = captor.getValue();
        assertThat(used.isPaged()).isTrue();
        assertThat(used.getPageNumber()).isEqualTo(0);
        assertThat(used.getPageSize()).isEqualTo(100);
        assertThat(used.getSort()).isEqualTo(Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id")));
    }

    @Test
    void filterListings_shouldClampNegativePageAndDefaultInvalidSize() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        Pageable badPageable = mock(Pageable.class);
        when(badPageable.isUnpaged()).thenReturn(false);
        when(badPageable.getPageNumber()).thenReturn(-3);
        when(badPageable.getPageSize()).thenReturn(0);
        when(badPageable.getSort()).thenReturn(Sort.unsorted());

        listingService.filterListings(filter, badPageable);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        Pageable used = captor.getValue();
        assertThat(used.getPageNumber()).isEqualTo(0);
        assertThat(used.getPageSize()).isEqualTo(20);
        assertThat(used.getSort()).isEqualTo(Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id")));
    }

    @Test
    void filterListings_shouldNormalizeNullPageable() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        listingService.filterListings(filter, null);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        Pageable used = captor.getValue();
        assertThat(used.getPageNumber()).isEqualTo(0);
        assertThat(used.getPageSize()).isEqualTo(100);
        assertThat(used.getSort()).isEqualTo(Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id")));
    }

    @Test
    void filterListings_shouldAppendIdTiebreakerForCustomSort() {
        ListingFilterDTO filter = new ListingFilterDTO();
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Listing())));

        listingService.filterListings(filter, PageRequest.of(0, 10, Sort.by("price").ascending()));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findAll(anyListingSpecification(), captor.capture());
        assertThat(captor.getValue().getSort()).isEqualTo(Sort.by(Sort.Order.asc("price"), Sort.Order.desc("id")));
    }

    @Test
    void getApprovedAveragePricePerM2_shouldReturnNullWhenNoStats() {
        when(listingRepository.findApprovedPriceStats()).thenReturn(null);

        assertThat(listingService.getApprovedAveragePricePerM2()).isNull();
    }

    @Test
    void getApprovedAveragePricePerM2_shouldUseWeightedAverageWhenAreaExists() {
        gr.hua.dit.dras.repositories.ListingRepository.ApprovedPriceStats stats =
                mock(gr.hua.dit.dras.repositories.ListingRepository.ApprovedPriceStats.class);
        when(stats.getListingCount()).thenReturn(2L);
        when(stats.getTotalPrice()).thenReturn(30.0);
        when(stats.getTotalWeighted()).thenReturn(7000.0);
        when(stats.getTotalArea()).thenReturn(100.0);
        when(listingRepository.findApprovedPriceStats()).thenReturn(stats);

        assertThat(listingService.getApprovedAveragePricePerM2()).isEqualTo(70.0);
    }

    @Test
    void getApprovedAveragePricePerM2_shouldFallbackToSimpleMeanWhenAreaIsZero() {
        gr.hua.dit.dras.repositories.ListingRepository.ApprovedPriceStats stats =
                mock(gr.hua.dit.dras.repositories.ListingRepository.ApprovedPriceStats.class);
        when(stats.getListingCount()).thenReturn(2L);
        when(stats.getTotalPrice()).thenReturn(30.0);
        when(stats.getTotalWeighted()).thenReturn(0.0);
        when(stats.getTotalArea()).thenReturn(0.0);
        when(listingRepository.findApprovedPriceStats()).thenReturn(stats);

        assertThat(listingService.getApprovedAveragePricePerM2()).isEqualTo(15.0);
    }

    @Test
    void filterListings_shouldThrowOnInvalidPriceRange() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinPrice(500);
        filter.setMaxPrice(100);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid price range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowOnInvalidUpdatedDateRange() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setUpdatedAfter(LocalDate.of(2026, 6, 20));
        filter.setUpdatedBefore(LocalDate.of(2026, 6, 19));

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid date range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenUpdatedAfterEqualsUpdatedBefore() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setUpdatedAfter(LocalDate.of(2026, 6, 20));
        filter.setUpdatedBefore(LocalDate.of(2026, 6, 20));

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid date range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenUpdatedAfterIsInFuture() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setUpdatedAfter(LocalDate.now().plusDays(2));

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be in the future");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowOnInvalidBedroomsRange() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBedrooms(4);
        filter.setMaxBedrooms(2);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid bedroom range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowOnInvalidBathroomsRange() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBathrooms(3);
        filter.setMaxBathrooms(1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid bathroom range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowOnInvalidYearBuiltRange() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinYear(2020);
        filter.setMaxYear(2010);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid year built range");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinPriceNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinPrice(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Minimum price must be between 0 and 20000.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinPriceExceeds20000() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinPrice(20001);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Minimum price must be between 0 and 20000.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxPriceNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxPrice(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Maximum price must be between 0 and 20000.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxPriceExceeds20000() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxPrice(20001);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Maximum price must be between 0 and 20000.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinBedroomsNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBedrooms(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bedrooms must be between 0 and 10.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinBedroomsExceeds10() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBedrooms(11);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bedrooms must be between 0 and 10.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxBedroomsNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxBedrooms(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bedrooms must be between 0 and 10.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxBedroomsExceeds10() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxBedrooms(11);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bedrooms must be between 0 and 10.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinBathroomsNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBathrooms(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bathrooms must be between 0 and 5.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinBathroomsExceeds5() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinBathrooms(6);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bathrooms must be between 0 and 5.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxBathroomsNegative() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxBathrooms(-1);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bathrooms must be between 0 and 5.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxBathroomsExceeds5() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxBathrooms(6);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bathrooms must be between 0 and 5.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinYearLessThan1800() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMinYear(1799);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Year built must be between 1800 and");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMinYearExceedsLimit() {
        ListingFilterDTO filter = new ListingFilterDTO();
        int futureYear = Year.now().getValue() + 6;
        filter.setMinYear(futureYear);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Year built must be between 1800 and");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxYearLessThan1800() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setMaxYear(1799);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Year built must be between 1800 and");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenMaxYearExceedsLimit() {
        ListingFilterDTO filter = new ListingFilterDTO();
        int futureYear = Year.now().getValue() + 6;
        filter.setMaxYear(futureYear);

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Year built must be between 1800 and");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_shouldThrowWhenUpdatedBeforeIsInFuture() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setUpdatedBefore(LocalDate.now().plusDays(1));

        assertThatThrownBy(() -> listingService.filterListings(filter, unpaged()).getContent())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Updated Before date cannot be in the future.");
        verify(listingRepository, never()).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_withAllFilterFieldsSet_shouldBuildSpecificationAndFindAll() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setSearch("Athens Luxury Penthouse");
        filter.setMinPrice(500);
        filter.setMaxPrice(2500);
        filter.setType(PropertyType.APARTMENT);
        filter.setMunicipality("Athens");
        filter.setDistrict("Kolonaki");
        filter.setMinBedrooms(2);
        filter.setMaxBedrooms(4);
        filter.setMinBathrooms(1);
        filter.setMaxBathrooms(3);
        filter.setMinYear(1990);
        filter.setMaxYear(2022);
        filter.setUpdatedAfter(LocalDate.now().minusDays(30));
        filter.setUpdatedBefore(LocalDate.now().minusDays(1));
        filter.setExternalOnly(true);

        List<Listing> expected = List.of(new Listing());
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class))).thenReturn(new PageImpl<>(expected));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEqualTo(expected);
        verify(listingRepository).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_withTitleFallback_shouldBuildSpecificationAndFindAll() {
        ListingFilterDTO filter = new ListingFilterDTO();
        filter.setTitle("Cozy Studio Center");
        filter.setExternalOnly(false);

        List<Listing> expected = List.of(new Listing());
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class))).thenReturn(new PageImpl<>(expected));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEqualTo(expected);
        verify(listingRepository).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    void filterListings_withEmptyFilter_shouldBuildSpecificationAndFindAll() {
        ListingFilterDTO filter = new ListingFilterDTO();

        List<Listing> expected = List.of(new Listing(), new Listing());
        when(listingRepository.findAll(anyListingSpecification(), any(Pageable.class))).thenReturn(new PageImpl<>(expected));

        List<Listing> result = listingService.filterListings(filter, unpaged()).getContent();

        assertThat(result).isEqualTo(expected);
        verify(listingRepository).findAll(anyListingSpecification(), any(Pageable.class));
    }

    @Test
    @DisplayName("Owner filter rejects a missing owner before querying")
    void filterOwnerListings_shouldRejectMissingOwner() {
        assertThatThrownBy(() -> listingService.filterOwnerListings(null, new ListingFilterDTO()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Owner is required");
        verifyNoInteractions(listingRepository);
    }

    @Test
    @DisplayName("Should approve listing")
    void shouldApproveListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(ListingStatus.PENDING);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.approveListing(1);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.APPROVED);
        verify(listingRepository).save(listing);
    }

    @Test
    @DisplayName("Should reject listing")
    void shouldRejectListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(ListingStatus.PENDING);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.rejectListing(1);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.REJECTED);
        verify(listingRepository).save(listing);
    }

    @Test
    @DisplayName("Should disable listing")
    void shouldDisableListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(ListingStatus.APPROVED);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.disableListing(1);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.DISABLED);
        verify(listingRepository).save(listing);
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"PENDING", "REJECTED"})
    @DisplayName("Should not disable a listing that is not approved")
    void shouldNotDisableUnapprovedListing(ListingStatus status) {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(status);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> listingService.disableListing(1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only approved listings can be disabled");

        assertThat(listing.getStatus()).isEqualTo(status);
        verify(listingRepository, never()).save(any(Listing.class));
    }

    @Test
    @DisplayName("Should enable listing")
    void shouldEnableListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(ListingStatus.DISABLED);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.enableListing(1);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.APPROVED);
        verify(listingRepository).save(listing);
    }

    @Test
    @DisplayName("Should allow admin to modify any listing")
    void shouldAllowAdminToModifyAnyListing() {
        User adminUser = new User();
        adminUser.setRoles(Set.of(new Role("ADMIN")));
        Listing listing = new Listing();

        listingService.validateListingModificationRights(listing, adminUser);
    }

    @Test
    @DisplayName("Should allow listing owner to modify available listing")
    void shouldAllowOwnerToModifyOwnAvailableListing() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Listing listing = new Listing();
        listing.setStatus(ListingStatus.APPROVED);
        listing.setOwner(owner);

        listingService.validateListingModificationRights(listing, ownerUser);
    }

    @Test
    @DisplayName("Should throw when non-owner modifies listing")
    void shouldThrowWhenNonOwnerModifiesListing() {
        User regularUser = new User();
        regularUser.setRoles(Set.of(new Role("USER")));
        Listing listing = new Listing();

        assertThatThrownBy(() -> listingService.validateListingModificationRights(listing, regularUser))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Not an owner");
    }

    @Test
    @DisplayName("Should throw when modifying rented listing")
    void shouldThrowWhenModifyingRentedListing() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Listing listing = new Listing();
        listing.setStatus(ListingStatus.RENTED);
        listing.setOwner(owner);

        assertThatThrownBy(() -> listingService.validateListingModificationRights(listing, ownerUser))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot modify a rented listing");
    }

    private Listing createOwnedListing(Integer id, String title, ListingStatus status, Owner owner) {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", id);
        listing.setTitle(title);
        listing.setStatus(status);
        listing.setOwner(owner);
        return listing;
    }

    private User createOwnerUser(String... roleNames) {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", 1);
        Set<Role> roles = new HashSet<>();
        for (String roleName : roleNames) {
            roles.add(new Role(roleName));
        }
        user.setRoles(roles);

        Owner owner = new Owner();
        owner.setUser(user);
        user.setOwner(owner);
        return user;
    }

    @Test
    @DisplayName("Should name the listing when deleting a rented listing")
    void shouldNameListingWhenDeletingRentedListing() {
        User user = createOwnerUser("USER", "OWNER");
        Listing listing = createOwnedListing(12, "Studio in Kypseli", ListingStatus.RENTED, user.getOwner());

        assertThatThrownBy(() -> listingService.validateListingDeletionRights(listing, user))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("You cannot delete the listing \"Studio in Kypseli\" (ID 12) while it is rented. "
                        + "Unassign its tenant from the listing's Applications page first.");
    }

    @Test
    @DisplayName("Should allow owner to delete a listing that is not rented")
    void shouldAllowDeletingListingThatIsNotRented() {
        User user = createOwnerUser("USER", "OWNER");
        Listing listing = createOwnedListing(12, "Studio", ListingStatus.APPROVED, user.getOwner());

        listingService.validateListingDeletionRights(listing, user);
    }

    @Test
    @DisplayName("Should name only the rented listings when they block account deletion")
    void shouldNameRentedListingsThatBlockAccountDeletion() {
        User user = createOwnerUser("USER", "OWNER");
        Owner owner = user.getOwner();
        when(listingRepository.findByOwner(owner)).thenReturn(List.of(
                createOwnedListing(15, "Loft", ListingStatus.RENTED, owner),
                createOwnedListing(13, "Free House", ListingStatus.APPROVED, owner),
                createOwnedListing(12, "Studio", ListingStatus.RENTED, owner)));

        assertThatThrownBy(() -> listingService.validateNoRentedListings(user))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("You cannot delete your account while you have rented listings: "
                        + "\"Studio\" (ID 12), \"Loft\" (ID 15). "
                        + "Unassign the tenant from each listing's Applications page first.");
    }

    @Test
    @DisplayName("Should refer a revoked owner to an administrator when rented listings block account deletion")
    void shouldReferRevokedOwnerToAdministrator() {
        User user = createOwnerUser("USER");
        Owner owner = user.getOwner();
        when(listingRepository.findByOwner(owner)).thenReturn(List.of(
                createOwnedListing(12, "Studio", ListingStatus.RENTED, owner)));

        assertThatThrownBy(() -> listingService.validateNoRentedListings(user))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("\"Studio\" (ID 12)")
                .hasMessageContaining("contact an administrator");
    }

    @Test
    @DisplayName("Should allow account deletion without rented listings or an owner profile")
    void shouldAllowAccountDeletionWithoutRentedListings() {
        User user = createOwnerUser("USER", "OWNER");
        Owner owner = user.getOwner();
        when(listingRepository.findByOwner(owner)).thenReturn(List.of(
                createOwnedListing(12, "Studio", ListingStatus.APPROVED, owner)));

        listingService.validateNoRentedListings(user);
        listingService.validateNoRentedListings(new User());
    }

    @Test
    @DisplayName("Should allow owner to view own rented listing")
    void shouldAllowOwnerToViewOwnRentedListing() {
        User ownerUser = new User();
        ReflectionTestUtils.setField(ownerUser, "id", 1);
        ownerUser.setRoles(Set.of(new Role("OWNER")));

        Owner owner = new Owner();
        owner.setUser(ownerUser);

        Listing listing = new Listing();
        listing.setStatus(ListingStatus.RENTED);
        listing.setOwner(owner);

        listingService.validateListingOwnership(listing, ownerUser);
    }

    @Test
    @DisplayName("Should reject applicant from listing")
    void shouldRejectApplicant() {
        Listing listing = new Listing();
        Tenant tenant = new Tenant();
        ReflectionTestUtils.setField(tenant, "id", 1);

        listing.setApplicants(new HashSet<>());
        listing.addApplicant(tenant);

        listingService.rejectApplicant(listing, tenant);

        assertThat(listing.getApplicants()).doesNotContain(tenant);
        assertThat(tenant.getAppliedListings()).doesNotContain(listing);
        verify(listingRepository).save(listing);
    }

    @Test
    @DisplayName("Should throw when rejecting non-applicant")
    void shouldThrowWhenRejectingNonApplicant() {
        Listing listing = new Listing();
        listing.setApplicants(new HashSet<>());
        Tenant tenant = new Tenant();

        assertThatThrownBy(() -> listingService.rejectApplicant(listing, tenant))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tenant did not apply for this listing");
    }

    @Test
    @DisplayName("Should delete listing with no tenant and no owner")
    void shouldDeleteListingWithNoTenantAndNoOwner() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setExternal(false);
        listing.setTenant(null);
        listing.setOwner(null);

        when(listingRepository.findById(1)).thenReturn(Optional.of(listing));

        listingService.deleteListing(1);

        verify(listingRepository).delete(listing);
        verifyNoInteractions(tenantService, ownerService);
    }

    @SuppressWarnings("unchecked")
    private Specification<Listing> anyListingSpecification() {
        return any(Specification.class);
    }
}
