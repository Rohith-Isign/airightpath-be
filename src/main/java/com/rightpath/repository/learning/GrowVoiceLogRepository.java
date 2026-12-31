package com.rightpath.repository.learning;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.GrowVoiceLog;

public interface GrowVoiceLogRepository extends JpaRepository<GrowVoiceLog, Long> {

    Optional<GrowVoiceLog> findByCandidateEmailIgnoreCaseAndScopeKey(String candidateEmail, String scopeKey);

    List<GrowVoiceLog> findByCandidateEmailIgnoreCase(String candidateEmail);
}
