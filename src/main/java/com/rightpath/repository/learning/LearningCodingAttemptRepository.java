package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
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

    /** An attempt without its questions and code. */
    interface CodingRow {
        String getCandidateEmail();

        String getJobPrefix();

        String getKind();

        String getStatus();

        String getAssignedBy();

        LocalDateTime getDueAt();

        LocalDateTime getStartedAt();

        LocalDateTime getSubmittedAt();

        Integer getScore();
    }

    /** Admin only: every candidate's attempts. */
    @Query("select a.candidateEmail as candidateEmail, a.jobPrefix as jobPrefix, a.kind as kind, a.status as status, "
            + "a.assignedBy as assignedBy, a.dueAt as dueAt, a.startedAt as startedAt, "
            + "a.submittedAt as submittedAt, a.score as score from LearningCodingAttempt a")
    List<CodingRow> findAllRows();

    /** Assigned, not opened, not reminded yet, and closing in this window. */
    @Query("select a from LearningCodingAttempt a where a.status = 'STARTED' and a.startedAt is null "
            + "and a.assignedBy is not null and a.remindedAt is null and a.dueAt > :from and a.dueAt <= :to")
    List<LearningCodingAttempt> findToRemind(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Only this column, so a candidate opening the test at the same moment is not overwritten. */
    @Transactional
    @Modifying
    @Query("update LearningCodingAttempt a set a.remindedAt = :at where a.id = :id")
    void markReminded(@Param("id") Long id, @Param("at") LocalDateTime at);
}
