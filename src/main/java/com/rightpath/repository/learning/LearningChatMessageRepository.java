package com.rightpath.repository.learning;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningChatMessage;

public interface LearningChatMessageRepository extends JpaRepository<LearningChatMessage, Long> {

    List<LearningChatMessage> findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(String topicKey,
            String candidateEmail);

    /** The learning assistant's conversation for one job (topic key {@code ASSISTANT}). */
    List<LearningChatMessage> findByTopicKeyAndJobPrefixAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(
            String topicKey, String jobPrefix, String candidateEmail);

    List<LearningChatMessage> findByCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(String candidateEmail);

    /** Messages a candidate sent since a moment, across tutor and assistant: the daily allowance. */
    long countByCandidateEmailIgnoreCaseAndRoleAndCreatedAtAfter(String candidateEmail, String role,
            LocalDateTime after);
}
