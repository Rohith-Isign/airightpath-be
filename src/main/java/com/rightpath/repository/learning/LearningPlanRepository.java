package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningPlan;

public interface LearningPlanRepository extends JpaRepository<LearningPlan, Long> {

    Optional<LearningPlan> findByCandidateEmailIgnoreCaseAndJobPrefix(String candidateEmail, String jobPrefix);

    List<LearningPlan> findByCandidateEmailIgnoreCaseOrderByGeneratedAtDesc(String candidateEmail);

    /** A plan without its gap report. */
    interface PlanRow {
        Long getId();

        String getCandidateEmail();

        String getJobPrefix();

        String getJobTitle();
    }

    /** Admin only: every candidate's plans. */
    @Query("select p.id as id, p.candidateEmail as candidateEmail, p.jobPrefix as jobPrefix, p.jobTitle as jobTitle "
            + "from LearningPlan p")
    List<PlanRow> findAllRows();
}
