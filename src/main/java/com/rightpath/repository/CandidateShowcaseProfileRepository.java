package com.rightpath.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.rightpath.entity.CandidateShowcaseProfile;

@Repository
public interface CandidateShowcaseProfileRepository extends JpaRepository<CandidateShowcaseProfile, Long> {

	Optional<CandidateShowcaseProfile> findByCandidateEmailIgnoreCase(String candidateEmail);

	Optional<CandidateShowcaseProfile> findByPublicSlugIgnoreCase(String publicSlug);

	boolean existsByPublicSlugIgnoreCase(String publicSlug);

	List<CandidateShowcaseProfile> findAllByIsPublicTrueOrderByPublishedAtDesc();
}
