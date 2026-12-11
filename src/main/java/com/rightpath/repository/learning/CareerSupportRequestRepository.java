package com.rightpath.repository.learning;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.CareerSupportRequest;

public interface CareerSupportRequestRepository extends JpaRepository<CareerSupportRequest, Long> {

    List<CareerSupportRequest> findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(String candidateEmail);

    List<CareerSupportRequest> findAllByOrderByCreatedAtDesc();

    List<CareerSupportRequest> findByStatusOrderByCreatedAtDesc(String status);
}
