package gr.hua.dit.dras.dto;

/* imports */
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public class ListingFilterDTO {

    @Size(max = 150)
    private String title;

    @Size(max = 150)
    private String search;

    @Min(0)
    @Max(20000)
    private Integer minPrice;

    @Min(0)
    @Max(20000)
    private Integer maxPrice;

    private PropertyType type;

    @Size(max = 255)
    private String municipality;

    @Size(max = 250)
    private String district;

    @Min(0)
    @Max(10)
    private Integer minBedrooms;

    @Min(0)
    @Max(10)
    private Integer maxBedrooms;

    @Min(0)
    @Max(5)
    private Integer minBathrooms;

    @Min(0)
    @Max(5)
    private Integer maxBathrooms;

    @Min(1800)
    private Integer minYear;

    private Integer maxYear;

    @PastOrPresent
    private LocalDate updatedAfter;

    @PastOrPresent
    private LocalDate updatedBefore;

    private Boolean externalOnly;

    private ListingStatus status;

    @Min(1)
    private Integer id;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSearch() {
        return search;
    }

    public void setSearch(String search) {
        this.search = search;
    }

    public LocalDate getUpdatedBefore() {
        return updatedBefore;
    }

    public void setUpdatedBefore(LocalDate updatedBefore) {
        this.updatedBefore = updatedBefore;
    }

    public LocalDate getUpdatedAfter() {
        return updatedAfter;
    }

    public void setUpdatedAfter(LocalDate updatedAfter) {
        this.updatedAfter = updatedAfter;
    }

    public Integer getMaxYear() {
        return maxYear;
    }

    public void setMaxYear(Integer maxYear) {
        this.maxYear = maxYear;
    }

    public Integer getMinYear() {
        return minYear;
    }

    public void setMinYear(Integer minYear) {
        this.minYear = minYear;
    }

    public Integer getMaxBathrooms() {
        return maxBathrooms;
    }

    public void setMaxBathrooms(Integer maxBathrooms) {
        this.maxBathrooms = maxBathrooms;
    }

    public Integer getMinBathrooms() {
        return minBathrooms;
    }

    public void setMinBathrooms(Integer minBathrooms) {
        this.minBathrooms = minBathrooms;
    }

    public Integer getMaxBedrooms() {
        return maxBedrooms;
    }

    public void setMaxBedrooms(Integer maxBedrooms) {
        this.maxBedrooms = maxBedrooms;
    }

    public Integer getMinBedrooms() {
        return minBedrooms;
    }

    public void setMinBedrooms(Integer minBedrooms) {
        this.minBedrooms = minBedrooms;
    }

    public String getDistrict() {
        return district;
    }

    public void setDistrict(String district) {
        this.district = district;
    }

    public String getMunicipality() {
        return municipality;
    }

    public void setMunicipality(String municipality) {
        this.municipality = municipality;
    }

    public PropertyType getType() {
        return type;
    }

    public void setType(PropertyType type) {
        this.type = type;
    }

    public Integer getMaxPrice() {
        return maxPrice;
    }

    public void setMaxPrice(Integer maxPrice) {
        this.maxPrice = maxPrice;
    }

    public Integer getMinPrice() {
        return minPrice;
    }

    public void setMinPrice(Integer minPrice) {
        this.minPrice = minPrice;
    }

    public Boolean getExternalOnly() {
        return externalOnly;
    }

    public void setExternalOnly(Boolean externalOnly) {
        this.externalOnly = externalOnly;
    }

    public ListingStatus getStatus() {
        return status;
    }

    public void setStatus(ListingStatus status) {
        this.status = status;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }
}
