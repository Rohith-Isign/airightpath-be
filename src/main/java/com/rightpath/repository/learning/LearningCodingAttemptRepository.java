package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningCodingAttempt;

/** Every read is scoped by candidate email, so one candidate never sees another's attempts. */
public interface LearningCodingAttemptRepository extends JpaRepository<LearningCodingAttempt, Long> {

    Optional<LearningCodingAttempt> findByAttemptKeyAndCandidateEmailIgnoreCase(String attemptKey,
            String candidateEmail);

    List<LearningCodingAttempt> findByCandidateEmailIgnoreCaseAndJobPrefixOrderByCreatedAtDesc(String candidateEmail,
            String jobPrefix);

    List<LearningCodingAttempt> findByCandidateEmailIgnoreCase(String candidateEmail);
}
