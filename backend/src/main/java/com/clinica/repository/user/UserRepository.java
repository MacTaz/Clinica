package com.clinica.repository.user;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    /** Row lock so concurrent guesses cannot race past the failed-attempt counter. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.username = :username")
    Optional<User> findByUsernameForUpdate(@Param("username") String username);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    boolean existsByRole(Role role);

    boolean existsByUsername(String username);

    boolean existsByDoctorIdAndIdNot(Long doctorId, Long id);

    long countByRoleAndEnabled(Role role, boolean enabled);

    List<User> findAllByOrderByFullNameAsc();

    Optional<User> findByDoctorId(Long doctorId);
}
