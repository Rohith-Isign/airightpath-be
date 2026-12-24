package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.ResultVisibilityOverride;

public interface ResultVisibilityOverrideRepository extends JpaRepository<ResultVisibilityOverride, Long> {

    Optional<ResultVisibilityOverride> findByCandidateEmailIgnoreCaseAndJobPrefix(String candidateEmail,
            String jobPrefix);

    List<ResultVisibilityOverride> findByCandidateEmailIgnoreCase(String candidateEmail);
}
