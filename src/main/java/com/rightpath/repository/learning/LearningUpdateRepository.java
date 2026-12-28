package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningUpdate;

public interface LearningUpdateRepository extends JpaRepository<LearningUpdate, Long> {

    Optional<LearningUpdate> findByUpdateKey(String updateKey);

    Optional<LearningUpdate> findByUpdateKeyAndCandidateEmailIgnoreCase(String updateKey, String candidateEmail);

    List<LearningUpdate> findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(String candidateEmail);

    List<LearningUpdate> findByCandidateEmailIgnoreCaseAndJobPrefixOrderByPeriodDateDescCreatedAtDesc(
            String candidateEmail, String jobPrefix);
}
