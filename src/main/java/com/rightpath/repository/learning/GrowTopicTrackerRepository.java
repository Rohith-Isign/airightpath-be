package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.GrowTopicTracker;

public interface GrowTopicTrackerRepository extends JpaRepository<GrowTopicTracker, Long> {

    List<GrowTopicTracker> findByCandidateEmailIgnoreCase(String candidateEmail);

    List<GrowTopicTracker> findByCandidateEmailIgnoreCaseAndPlanId(String candidateEmail, Long planId);

    Optional<GrowTopicTracker> findByCandidateEmailIgnoreCaseAndTopicKey(String candidateEmail, String topicKey);
}
