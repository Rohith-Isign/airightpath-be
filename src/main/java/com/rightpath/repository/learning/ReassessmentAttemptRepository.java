package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.ReassessmentAttempt;

public interface ReassessmentAttemptRepository extends JpaRepository<ReassessmentAttempt, Long> {

    Optional<ReassessmentAttempt> findByAttemptKeyAndCandidateEmailIgnoreCase(String attemptKey,
            String candidateEmail);

    List<ReassessmentAttempt> findByCandidateEmailIgnoreCaseAndStatus(String candidateEmail, String status);

    List<ReassessmentAttempt> findByCandidateEmailIgnoreCaseAndJobPrefixAndStatusOrderBySubmittedAtDesc(
            String candidateEmail, String jobPrefix, String status);
}
