package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningPracticeQuestion;

public interface LearningPracticeQuestionRepository extends JpaRepository<LearningPracticeQuestion, Long> {

    List<LearningPracticeQuestion> findByTopicKeyAndCandidateEmailIgnoreCaseOrderByPositionAsc(String topicKey,
            String candidateEmail);

    Optional<LearningPracticeQuestion> findByQuestionKeyAndCandidateEmailIgnoreCase(String questionKey,
            String candidateEmail);

    List<LearningPracticeQuestion> findByCandidateEmailIgnoreCase(String candidateEmail);
}
