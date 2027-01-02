package com.rightpath.repository.learning;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.rightpath.entity.learning.LearningTopic;

public interface LearningTopicRepository extends JpaRepository<LearningTopic, Long> {

    List<LearningTopic> findByPlanIdOrderByPositionAsc(Long planId);

    /** A topic, only if it belongs to this candidate: every topic read goes through here. */
    Optional<LearningTopic> findByTopicKeyAndCandidateEmailIgnoreCase(String topicKey, String candidateEmail);

    List<LearningTopic> findByCandidateEmailIgnoreCase(String candidateEmail);

    @Modifying
    @Query("delete from LearningTopic t where t.planId = :planId")
    void deleteByPlanId(@Param("planId") Long planId);

    /** A topic without its lesson. */
    interface TopicRow {
        Long getPlanId();

        String getTopicKey();

        String getTitle();

        String getSkillName();

        String getStatus();

        LocalDateTime getStartedAt();

        LocalDateTime getCompletedAt();
    }

    /** Admin only: the topics of every plan, in plan order. */
    @Query("select t.planId as planId, t.topicKey as topicKey, t.title as title, t.skillName as skillName, "
            + "t.status as status, t.startedAt as startedAt, t.completedAt as completedAt "
            + "from LearningTopic t order by t.planId, t.position")
    List<TopicRow> findAllRows();
}
