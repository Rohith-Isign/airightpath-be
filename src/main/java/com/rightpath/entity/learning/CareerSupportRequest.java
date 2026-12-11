package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A Career-tier candidate asking the iSignTech team for help, and the team's
 * handling of it: who has it, where it stands, and the follow-up given.
 */
@Entity
@Table(name = "learning_career_requests",
        indexes = {
                @Index(name = "idx_career_request_email", columnList = "candidate_email"),
                @Index(name = "idx_career_request_status", columnList = "status") })
@Getter
@Setter
@NoArgsConstructor
public class CareerSupportRequest {

    public static final String OPEN = "OPEN";
    public static final String ASSIGNED = "ASSIGNED";
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String RESOLVED = "RESOLVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(length = 64)
    private String jobPrefix;

    /** RESUME_REVIEW, MOCK_INTERVIEW, CAREER_GUIDANCE, JOB_REFERRAL or OTHER. */
    @Column(length = 32, nullable = false)
    private String category;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String message;

    @Column(length = 16, nullable = false)
    private String status = OPEN;

    @Column(length = 191)
    private String assignedTo;

    /** What the team told the candidate, visible to them. */
    @Column(columnDefinition = "TEXT")
    private String followUp;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime resolvedAt;
}
