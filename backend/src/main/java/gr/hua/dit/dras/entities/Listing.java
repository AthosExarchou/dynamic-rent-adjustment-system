package gr.hua.dit.dras.entities;

/* imports */
import com.fasterxml.jackson.annotation.JsonIgnore;
import gr.hua.dit.dras.model.enums.ListingStatus;
import gr.hua.dit.dras.model.enums.PropertyType;
import gr.hua.dit.dras.model.enums.RentalDuration;
import jakarta.persistence.*;
import gr.hua.dit.dras.model.validation.ValidYearBuilt;
import jakarta.validation.constraints.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Entity
@Table(name = "listings")
public class Listing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Integer id;

    @Version
    @Column(nullable = false)
    private Integer version;

    @Column(name = "date_scraped")
    private Instant dateScraped;

    @NotBlank
    @Size(max = 150)
    @Column(nullable = false, length = 150)
    private String title;

    @Size(max = 250)
    @Column(length = 250)
    private String subtitle;

    @NotBlank
    @Size(max = 5000)
    @Column(nullable = false, length = 5000)
    private String description;

    @NotNull
    @Min(0)
    @Max(20000)
    @Column(nullable = false)
    private Integer price;

    @NotNull
    @Min(0)
    @Max(200) // 0-200 €/m2
    @Column(nullable = false)
    private Integer pricePerM2;

    @NotBlank
    @Size(max = 255)
    @Column(nullable = false)
    private String address;

    @NotNull
    @Min(5)
    @Max(1000)
    @Column(nullable = false)
    private Integer sizeM2;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PropertyType propertyType;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RentalDuration rentalDuration;

    @Min(-3)
    @Max(100)
    @Column
    private Integer floor;

    @ValidYearBuilt
    @Column
    private Integer yearBuilt;

    @Min(0)
    @Max(10)
    @Column
    private Integer bedrooms;

    @Min(0)
    @Max(5)
    @Column
    private Integer bathrooms;

    @Size(max = 500)
    @Column(name = "source_url",unique = true, length = 500)
    private String sourceUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ListingStatus status = ListingStatus.PENDING;

    @ElementCollection
    @CollectionTable(
            name = "listing_images",
            joinColumns = @JoinColumn(name = "listing_id")
    )
    @Column(name = "image_url", length = 1000)
    private List<String> images = new ArrayList<>();

    @Column(nullable = false)
    private boolean external = false;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    /* Listing-Owner relationship */
    @ManyToOne(cascade = {CascadeType.PERSIST, CascadeType.MERGE,
            CascadeType.DETACH, CascadeType.REFRESH})
    @JoinColumn(name = "owner_id")
    private Owner owner;

    /* Listing-Tenant relationship */
    @OneToOne(cascade = {CascadeType.PERSIST, CascadeType.MERGE,
            CascadeType.DETACH, CascadeType.REFRESH})
    @JoinColumn(name = "tenant_id", referencedColumnName = "id", unique = true)
    private Tenant tenant;

    /* Tenant applications relationship */
    @OneToMany(mappedBy = "listing", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<ListingApplication> applications = new HashSet<>();

    /* Users who added this listing to their favourites */
    @JsonIgnore
    @ManyToMany(mappedBy = "favouriteListings")
    private Set<User> favouritedByUsers = new HashSet<>();

    public Listing(
            Integer id,
            Instant dateScraped,
            String title,
            String subtitle,
            String description,
            Integer price,
            Integer pricePerM2,
            String address,
            Integer sizeM2,
            PropertyType propertyType,
            RentalDuration rentalDuration,
            Integer floor,
            Integer yearBuilt,
            Integer bedrooms,
            Integer bathrooms,
            String sourceUrl,
            ListingStatus status,
            boolean external,
            Instant createdAt,
            Instant updatedAt,
            Owner owner,
            Tenant tenant
    ) {
        this.id = id;
        this.dateScraped = dateScraped;
        this.title = title;
        this.subtitle = subtitle;
        this.description = description;
        this.price = price;
        this.pricePerM2 = pricePerM2;
        this.address = address;
        this.sizeM2 = sizeM2;
        this.propertyType = propertyType;
        this.rentalDuration = rentalDuration;
        this.floor = floor;
        this.yearBuilt = yearBuilt;
        this.bedrooms = bedrooms;
        this.bathrooms = bathrooms;
        this.sourceUrl = sourceUrl;
        this.status = status;
        this.external = external;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.owner = owner;
        this.tenant = tenant;
    }

    public Listing() {
    }

    public Integer getId() {
        return id;
    }

    public Integer getVersion() {
        return version;
    }

    public Instant getDateScraped() {
        return dateScraped;
    }

    public void setDateScraped(Instant dateScraped) {
        this.dateScraped = dateScraped;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getPrice() {
        return price;
    }

    public void setPrice(Integer price) {
        this.price = price;
    }

    public Integer getPricePerM2() {
        return pricePerM2;
    }

    public void setPricePerM2(Integer pricePerM2) {
        this.pricePerM2 = pricePerM2;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public Integer getSizeM2() {
        return sizeM2;
    }

    public void setSizeM2(Integer sizeM2) {
        this.sizeM2 = sizeM2;
    }

    public PropertyType getPropertyType() {
        return propertyType;
    }

    public void setPropertyType(PropertyType propertyType) {
        this.propertyType = propertyType;
    }

    public RentalDuration getRentalDuration() {
        return rentalDuration;
    }

    public void setRentalDuration(RentalDuration rentalDuration) {
        this.rentalDuration = rentalDuration;
    }

    public Integer getFloor() {
        return floor;
    }

    public void setFloor(Integer floor) {
        this.floor = floor;
    }

    public Integer getYearBuilt() {
        return yearBuilt;
    }

    public void setYearBuilt(Integer yearBuilt) {
        this.yearBuilt = yearBuilt;
    }

    public Integer getBedrooms() {
        return bedrooms;
    }

    public void setBedrooms(Integer bedrooms) {
        this.bedrooms = bedrooms;
    }

    public Integer getBathrooms() {
        return bathrooms;
    }

    public void setBathrooms(Integer bathrooms) {
        this.bathrooms = bathrooms;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public List<String> getImages() {
        return images;
    }

    public void setImages(List<String> images) {
        this.images = images;
    }

    public Owner getOwner() {
        return owner;
    }

    public void setOwner(Owner owner) {
        this.owner = owner;
    }

    public ListingStatus getStatus() {
        return status;
    }

    public void setStatus(ListingStatus status) {
        this.status = status;
    }

    public boolean isApproved() {
        return status == ListingStatus.APPROVED;
    }

    public boolean isPending() {
        return status == ListingStatus.PENDING;
    }

    public boolean isDisabled() {
        return status == ListingStatus.DISABLED;
    }

    public boolean isRejected() {
        return status == ListingStatus.REJECTED;
    }

    public boolean isRented() {
        return status == ListingStatus.RENTED || tenant != null;
    }

    public boolean isExternal() {
        return external;
    }

    public void setExternal(boolean external) {
        this.external = external;
    }

    public void setTenant(Tenant tenant) {
        this.tenant = tenant;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Set<ListingApplication> getApplications() {
        return applications;
    }

    public void setApplications(Set<ListingApplication> applications) {
        this.applications = applications != null ? applications : new HashSet<>();
    }

    public Set<Tenant> getApplicants() {
        return applications.stream()
                .map(ListingApplication::getTenant)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    public void setApplicants(Set<Tenant> applicants) {
        this.applications.clear();
        if (applicants != null) {
            for (Tenant tenant : applicants) {
                addApplicant(tenant);
            }
        }
    }

    public boolean hasApplicant(Tenant tenant) {
        if (tenant == null) return false;
        return applications.stream().anyMatch(a -> {
            if (a.getTenant() == null) return false;
            if (a.getTenant() == tenant) return true;
            return tenant.equals(a.getTenant());
        });
    }

    public void addApplicant(Tenant tenant, String notes) {
        if (!hasApplicant(tenant)) {
            ListingApplication application = new ListingApplication(tenant, this, notes);
            this.applications.add(application);
            if (!tenant.hasAppliedToListing(this)) {
                tenant.getApplications().add(application);
            }
        }
    }

    public void addApplicant(Tenant tenant) {
        addApplicant(tenant, null);
    }

    public void disable() {
        if (this.status == ListingStatus.RENTED) {
            throw new IllegalStateException("Cannot disable rented listing");
        }
        this.status = ListingStatus.DISABLED;
    }

    public void enable() {
        if (this.status == ListingStatus.RENTED) {
            throw new IllegalStateException("Cannot enable rented listing");
        }
        if (this.status != ListingStatus.DISABLED) {
            throw new IllegalStateException("Only disabled listings can be enabled");
        }
        this.status = ListingStatus.APPROVED;
    }

    public void approve() {
        if (!isPending()) {
            throw new IllegalStateException("Only pending listings can be approved");
        }
        this.status = ListingStatus.APPROVED;
        this.rejectionReason = null;
    }

    public void reject(String reason) {
        if (!isPending()) {
            throw new IllegalStateException("Only pending listings can be rejected");
        }
        if (reason == null || reason.trim().isBlank()) {
            throw new IllegalArgumentException("Rejection reason is required");
        }
        if (reason.trim().length() > 500) {
            throw new IllegalArgumentException("Rejection reason cannot exceed 500 characters");
        }
        this.status = ListingStatus.REJECTED;
        this.rejectionReason = reason.trim();
    }

    public void reject() {
        reject("Listing does not meet publication criteria");
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public void setRejectionReason(String rejectionReason) {
        this.rejectionReason = rejectionReason;
    }

    public void makeAvailable() {
        if (status == ListingStatus.RENTED) {
            throw new IllegalStateException("Cannot make rented listing available");
        }
        this.status = ListingStatus.APPROVED;
    }

    public void removeApplicant(Tenant tenant) {
        if (tenant == null)
            return;
        this.applications.removeIf(a -> {
            boolean match = (a.getTenant() == tenant || tenant.equals(a.getTenant()));
            if (match && a.getTenant() != null) {
                a.getTenant().getApplications().remove(a);
            }
            return match;
        });
    }

    /**
     * Domain Logic: The listing manages its own rental state.
     */
    public List<Tenant> rentTo(Tenant winningTenant) {

        if (this.status != ListingStatus.APPROVED) {
            throw new IllegalStateException("Only approved listings can be rented");
        }

        if (!hasApplicant(winningTenant)) {
            throw new IllegalStateException("Tenant did not apply");
        }

        if (this.tenant != null) {
            throw new IllegalStateException("Listing is already rented.");
        }

        this.tenant = winningTenant;
        this.status = ListingStatus.RENTED;

        winningTenant.rent(this);

        List<Tenant> rejected = this.applications.stream()
                .map(ListingApplication::getTenant)
                .filter(t -> t != null && t != winningTenant && !t.equals(winningTenant))
                .distinct()
                .collect(Collectors.toList());

        // Sync inverse side: remove this listing from each applicant's applications
        for (ListingApplication app : new ArrayList<>(this.applications)) {
            if (app.getTenant() != null) {
                app.getTenant().getApplications().remove(app);
            }
        }
        this.applications.clear();

        return rejected;
    }

    public Set<User> getFavouritedByUsers() {
        return favouritedByUsers;
    }

    public void setFavouritedByUsers(Set<User> favouritedByUsers) {
        this.favouritedByUsers = favouritedByUsers;
    }

    @PreRemove
    private void removeListingFromFavourites() {
        if (favouritedByUsers != null) {
            for (User user : new ArrayList<>(favouritedByUsers)) {
                if (user.getFavouriteListings() != null) {
                    user.getFavouriteListings().remove(this);
                }
            }
            favouritedByUsers.clear();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (o == null || getClass() != o.getClass())
            return false;

        Listing listing = (Listing) o;
        return id != null && id.equals(listing.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "Listing{" +
                "id=" + id +
                ", dateScraped=" + dateScraped +
                ", title='" + title + '\'' +
                ", price=" + price +
                ", pricePerM2=" + pricePerM2 +
                ", address='" + address + '\'' +
                ", sizeM2=" + sizeM2 +
                ", floor=" + floor +
                ", yearBuilt=" + yearBuilt +
                ", bedrooms=" + bedrooms +
                ", bathrooms=" + bathrooms +
                ", propertyType=" + propertyType +
                ", rentalDuration=" + rentalDuration +
                ", sourceUrl='" + sourceUrl + '\'' +
                ", status=" + status +
                ", external=" + external +
                ", createdAt=" + createdAt +
                '}';
    }

    /* Automatic Sanitization */
    @PrePersist
    @PreUpdate
    private void sanitize() {
        this.title = safeTrim(this.title);
        this.subtitle = safeTrim(this.subtitle);
        this.description = safeTrim(this.description);
        this.address = safeTrim(this.address);
        this.sourceUrl = safeTrim(this.sourceUrl);
        this.rejectionReason = safeTrim(this.rejectionReason);
    }

    private String safeTrim(String s) {
        return s == null ? null : s.trim();
    }

}
