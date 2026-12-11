package com.rightpath.repository.learning;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.CommunicationAttempt;

public interface CommunicationAttemptRepository extends JpaRepository<CommunicationAttempt, Long> {

    Optional<CommunicationAttempt> findByAttemptKeyAndCandidateEmailIgnoreCase(String attemptKey, String email);

    List<CommunicationAttempt> findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(String email);

    List<CommunicationAttempt> findTop5ByCandidateEmailIgnoreCaseAndTaskTypeOrderByCreatedAtDesc(String email,
            String taskType);

    long countByCandidateEmailIgnoreCaseAndCreatedAtAfter(String email, LocalDateTime after);
}
