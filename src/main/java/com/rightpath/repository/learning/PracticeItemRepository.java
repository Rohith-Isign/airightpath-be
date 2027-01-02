package com.rightpath.repository.learning;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.PracticeItem;

/** Every read is scoped by candidate email, so one candidate never sees another's questions. */
public interface PracticeItemRepository extends JpaRepository<PracticeItem, Long> {

    Optional<PracticeItem> findByItemKeyAndCandidateEmailIgnoreCase(String itemKey, String candidateEmail);

    List<PracticeItem> findByCandidateEmailIgnoreCase(String candidateEmail);

    List<PracticeItem> findByCandidateEmailIgnoreCaseAndSubjectKeyOrderByTopicKeyAscPositionAsc(String candidateEmail,
            String subjectKey);

    List<PracticeItem> findByCandidateEmailIgnoreCaseAndSubjectKeyAndTopicKeyOrderByPositionAsc(String candidateEmail,
            String subjectKey, String topicKey);

    List<PracticeItem> findTop200ByKindAndSubjectKeyOrderByIdDesc(String kind, String subjectKey);

    long countByCandidateEmailIgnoreCaseAndCreatedAtAfter(String candidateEmail, LocalDateTime after);
}
