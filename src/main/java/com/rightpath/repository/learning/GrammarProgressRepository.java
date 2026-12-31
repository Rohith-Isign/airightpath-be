package com.rightpath.repository.learning;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.GrammarProgress;

public interface GrammarProgressRepository extends JpaRepository<GrammarProgress, Long> {

    Optional<GrammarProgress> findByCandidateEmailIgnoreCase(String candidateEmail);
}
