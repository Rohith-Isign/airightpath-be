package com.rightpath.repository.learning;

import org.springframework.data.jpa.repository.Query;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningUpdate;

public interface LearningUpdateRepository extends JpaRepository<LearningUpdate, Long> {

    Optional<LearningUpdate> findByUpdateKey(String updateKey);

    Optional<LearningUpdate> findByUpdateKeyAndCandidateEmailIgnoreCase(String updateKey, String candidateEmail);

    List<LearningUpdate> findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(String candidateEmail);

    List<LearningUpdate> findByCandidateEmailIgnoreCaseAndJobPrefixOrderByPeriodDateDescCreatedAtDesc(
            String candidateEmail, String jobPrefix);

    interface LastTime {
        String getCandidateEmail();

        LocalDateTime getLastAt();
    }

    /** Admin only: when each candidate last wrote a learning update. */
    @Query("select u.candidateEmail as candidateEmail, max(u.createdAt) as lastAt from LearningUpdate u "
            + "group by u.candidateEmail")
    List<LastTime> findLastTimes();
}
