package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningEntitlement;

public interface LearningEntitlementRepository extends JpaRepository<LearningEntitlement, Long> {

    Optional<LearningEntitlement> findByCandidateEmailIgnoreCase(String candidateEmail);

    List<LearningEntitlement> findByCandidateEmailIn(Collection<String> candidateEmails);

    /** Only this column: what an admin saved, and when, stays as it is. */
    @Modifying
    @Query("update LearningEntitlement e set e.alertsSeenAt = :at where lower(e.candidateEmail) = lower(:email)")
    void markAlertsSeen(@Param("email") String email, @Param("at") LocalDateTime at);
}
