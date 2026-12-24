package com.rightpath.repository.learning;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.PracticeActivity;

public interface PracticeActivityRepository extends JpaRepository<PracticeActivity, Long> {

    Optional<PracticeActivity> findByCandidateEmailIgnoreCaseAndActivityDate(String candidateEmail, LocalDate day);

    List<PracticeActivity> findByCandidateEmailIgnoreCaseOrderByActivityDateAsc(String candidateEmail);
}
