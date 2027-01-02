package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.PracticeActivity;

public interface PracticeActivityRepository extends JpaRepository<PracticeActivity, Long> {

    Optional<PracticeActivity> findByCandidateEmailIgnoreCaseAndActivityDate(String candidateEmail, LocalDate day);

    List<PracticeActivity> findByCandidateEmailIgnoreCaseOrderByActivityDateAsc(String candidateEmail);

    interface LastDay {
        String getCandidateEmail();

        LocalDate getLastDay();
    }

    /** Admin only: the last day each candidate practised. */
    @Query("select a.candidateEmail as candidateEmail, max(a.activityDate) as lastDay from PracticeActivity a "
            + "group by a.candidateEmail")
    List<LastDay> findLastDays();
}
