package gr.hua.dit.dras.services.domain;

/* imports */
import gr.hua.dit.dras.entities.Listing;
import gr.hua.dit.dras.model.enums.ListingStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ListingResponseMapperTest {

    private final ListingResponseMapper mapper = new ListingResponseMapper(
            new ListingImagePolicy(false, "target/test-images")
    );

    @Test
    void map_setsExternalTrueForExternalListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 1);
        listing.setStatus(ListingStatus.APPROVED);
        listing.setExternal(true);

        Map<String, Object> result = mapper.map(listing);

        assertThat(result.get("external")).isEqualTo(true);
    }

    @Test
    void map_setsExternalFalseForLocalListing() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 2);
        listing.setStatus(ListingStatus.APPROVED);
        listing.setExternal(false);

        Map<String, Object> result = mapper.map(listing);

        assertThat(result.get("external")).isEqualTo(false);
    }

    @Test
    void map_includesVersionForStaleEditChecks() {
        Listing listing = new Listing();
        ReflectionTestUtils.setField(listing, "id", 3);
        ReflectionTestUtils.setField(listing, "version", 7);
        listing.setStatus(ListingStatus.APPROVED);

        Map<String, Object> result = mapper.map(listing);

        assertThat(result.get("version")).isEqualTo(7);
    }
}
