package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningTopicTest;

/** Every read is scoped by candidate email, so one candidate never sees another's tests. */
public interface LearningTopicTestRepository extends JpaRepository<LearningTopicTest, Long> {

    Optional<LearningTopicTest> findByTestKeyAndCandidateEmailIgnoreCase(String testKey, String candidateEmail);

    List<LearningTopicTest> findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(String topicKey,
            String candidateEmail);

    List<LearningTopicTest> findByCandidateEmailIgnoreCaseAndStatus(String candidateEmail, String status);

    List<LearningTopicTest> findByPlanIdAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(Long planId,
            String candidateEmail);

    List<LearningTopicTest> findByPlanIdAndKindAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(Long planId,
            String kind, String candidateEmail);

    /** A submitted test without its questions and answers. */
    interface TestRow {
        Long getPlanId();

        String getTopicKey();

        String getKind();

        Integer getScore();

        Boolean getPassed();

        LocalDateTime getSubmittedAt();
    }

    /** Admin only: every candidate's submitted tests. */
    @Query("select t.planId as planId, t.topicKey as topicKey, t.kind as kind, t.score as score, "
            + "t.passed as passed, t.submittedAt as submittedAt from LearningTopicTest t where t.status = 'SUBMITTED'")
    List<TestRow> findSubmittedRows();
}
