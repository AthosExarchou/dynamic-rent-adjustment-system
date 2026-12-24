package gr.hua.dit.dras.entities;

/* imports */
import gr.hua.dit.dras.model.validation.ProfileValidation;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table
public class Owner {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Integer id;

    @Column(name = "first_name")
    @NotBlank
    @Size(max = ProfileValidation.NAME_MAX_LENGTH)
    private String firstName;

    @Column(name = "last_name")
    @NotBlank
    @Size(max = ProfileValidation.NAME_MAX_LENGTH)
    private String lastName;

    @Column(nullable = false, unique = true)
    @NotBlank(message = "Phone number is required")
    @Pattern(regexp = ProfileValidation.PHONE_NUMBER_PATTERN, message = "Invalid phone number format")
    private String phoneNumber; // accepts phone numbers worldwide

    @Column(nullable = false)
    private boolean systemOwner = false;

    /* Owner-Listing relationship */
    @OneToMany(mappedBy = "owner", cascade = {CascadeType.PERSIST, CascadeType.MERGE,
            CascadeType.REFRESH, CascadeType.DETACH})
    private List<Listing> listings = new ArrayList<>();

    /* Owner-User relationship */
    @OneToOne(cascade = {
            CascadeType.PERSIST, CascadeType.MERGE, CascadeType.REFRESH, CascadeType.DETACH
    })
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    public Owner(String firstName, String lastName, String phoneNumber,  boolean systemOwner) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.phoneNumber = phoneNumber;
        this.systemOwner = systemOwner;
    }

    public Owner() {
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public List<Listing> getListings() {
        return listings;
    }

    public void setListings(List<Listing> listings) {
        this.listings = listings;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public boolean isSystemOwner() {
        return systemOwner;
    }

    public void setSystemOwner(boolean systemOwner) {
        this.systemOwner = systemOwner;
    }

    @Override
    public String toString() {
        return "Owner{" +
                "id=" + id +
                ", firstName='" + firstName + '\'' +
                ", lastName='" + lastName + '\'' +
                ", phoneNumber='" + phoneNumber + '\'' +
                ", systemOwner=" + systemOwner +
                '}';
    }
}
