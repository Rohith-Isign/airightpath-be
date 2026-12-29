package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningCodingAttempt;

/** Candidate reads are scoped by email, so one never sees another's attempts. */
public interface LearningCodingAttemptRepository extends JpaRepository<LearningCodingAttempt, Long> {

    Optional<LearningCodingAttempt> findByAttemptKeyAndCandidateEmailIgnoreCase(String attemptKey,
            String candidateEmail);

    /** Admin only: not scoped to a candidate. */
    Optional<LearningCodingAttempt> findByAttemptKey(String attemptKey);

    List<LearningCodingAttempt> findByCandidateEmailIgnoreCaseAndJobPrefixOrderByCreatedAtDesc(String candidateEmail,
            String jobPrefix);

    List<LearningCodingAttempt> findByCandidateEmailIgnoreCase(String candidateEmail);
}
