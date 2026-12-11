package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningPlan;

public interface LearningPlanRepository extends JpaRepository<LearningPlan, Long> {

    Optional<LearningPlan> findByCandidateEmailIgnoreCaseAndJobPrefix(String candidateEmail, String jobPrefix);

    List<LearningPlan> findByCandidateEmailIgnoreCaseOrderByGeneratedAtDesc(String candidateEmail);
}
