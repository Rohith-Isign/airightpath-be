package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningNote;

public interface LearningNoteRepository extends JpaRepository<LearningNote, Long> {

    Optional<LearningNote> findByTopicKeyAndCandidateEmailIgnoreCase(String topicKey, String candidateEmail);

    List<LearningNote> findByCandidateEmailIgnoreCaseOrderByUpdatedAtDesc(String candidateEmail);
}
