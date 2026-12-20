package gr.hua.dit.dras.repositories;

/* imports */
import gr.hua.dit.dras.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Integer> {

    Optional<User> findByUsername(String username);
    Optional<User> findByEmail(String name);

    @EntityGraph(attributePaths = "roles")
    @Query("select u from User u where u.email = :email")
    Optional<User> findByEmailWithRoles(@Param("email") String email);

    /* Updates only the login timestamp. A bulk update does not touch the
       @Version column, so a login cannot conflict with a concurrent edit. */
    @Modifying
    @Transactional
    @Query("update User u set u.lastLogin = :lastLogin where u.id = :userId")
    int updateLastLogin(@Param("userId") Integer userId, @Param("lastLogin") LocalDateTime lastLogin);

    /* Counts real platform accounts: excludes administrators and the
       synthetic user that owns externally imported listings. */
    @Query("""
            select count(distinct u)
            from User u
            where not exists (
                select admin.id
                from User admin
                join admin.roles role
                where admin.id = u.id and role.name = 'ADMIN'
            )
            and not exists (
                select owner.id
                from Owner owner
                where owner.user = u and owner.systemOwner = true
            )
            """)
    long countPlatformUsers();

}
