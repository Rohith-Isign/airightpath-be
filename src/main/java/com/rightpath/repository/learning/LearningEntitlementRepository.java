package com.rightpath.repository.learning;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.LearningEntitlement;

public interface LearningEntitlementRepository extends JpaRepository<LearningEntitlement, Long> {

    Optional<LearningEntitlement> findByCandidateEmailIgnoreCase(String candidateEmail);

    List<LearningEntitlement> findByCandidateEmailIn(Collection<String> candidateEmails);
}
