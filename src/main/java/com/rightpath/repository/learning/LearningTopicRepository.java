package com.rightpath.repository.learning;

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
}
