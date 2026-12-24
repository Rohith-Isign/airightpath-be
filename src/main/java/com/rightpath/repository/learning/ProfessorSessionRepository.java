package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.ProfessorSession;

public interface ProfessorSessionRepository extends JpaRepository<ProfessorSession, Long> {

    Optional<ProfessorSession> findBySessionKeyAndCandidateEmailIgnoreCase(String sessionKey, String candidateEmail);

    List<ProfessorSession> findByCandidateEmailIgnoreCaseOrderByStartedAtDesc(String candidateEmail);
}
