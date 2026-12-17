package com.familywealth.auth.repository;

import com.familywealth.auth.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    @Query("select u from User u where lower(u.email) = lower(?1)")
    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
    java.util.List<User> findByHouseholdIdOrderByIdAsc(Long householdId);
    long countByHouseholdId(Long householdId);
}
