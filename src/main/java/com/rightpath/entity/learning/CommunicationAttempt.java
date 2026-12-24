package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One communication exercise a candidate took: a listening, reading, speaking or
 * writing task, a quick assessment, or a full exam.
 *
 * <p>As with practice questions the content is split in two: {@code taskJson} is
 * what the candidate sees (passage, questions, prompt); {@code answerJson} holds
 * the correct answers and never leaves the server. After submission the response
 * and the graded result (score, feedback, corrections) are stored, so progress is
 * built from real attempts only.</p>
 */
@Entity
@Table(name = "communication_attempts",
        uniqueConstraints = @UniqueConstraint(name = "uk_comm_attempt_key", columnNames = "attempt_key"),
        indexes = {
                @Index(name = "idx_comm_email_skill", columnList = "candidate_email, skill"),
                @Index(name = "idx_comm_email_created", columnList = "candidate_email, created_at")
        })
@Getter
@Setter
@NoArgsConstructor
public class CommunicationAttempt {

    public static final String CREATED = "CREATED";
    public static final String SUBMITTED = "SUBMITTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Public id used in URLs. */
    @Column(name = "attempt_key", nullable = false, length = 36)
    private String attemptKey;

    @Column(name = "candidate_email", nullable = false, length = 150)
    private String candidateEmail;

    /** LISTENING, SPEAKING, READING, WRITING, ASSESSMENT or EXAM. */
    @Column(nullable = false, length = 20)
    private String skill;

    /** BEGINNER, INTERMEDIATE or ADVANCED. */
    @Column(nullable = false, length = 20)
    private String level;

    @Column(name = "task_type", nullable = false, length = 40)
    private String taskType;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "task_json", nullable = false, columnDefinition = "LONGTEXT")
    private String taskJson;

    @Column(name = "answer_json", columnDefinition = "LONGTEXT")
    private String answerJson;

    @Column(name = "response_json", columnDefinition = "LONGTEXT")
    private String responseJson;

    @Column(name = "result_json", columnDefinition = "LONGTEXT")
    private String resultJson;

    /** 0-100 once submitted. */
    private Integer score;

    @Column(nullable = false, length = 20)
    private String status = CREATED;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    public boolean isSubmitted() {
        return SUBMITTED.equals(status);
    }
}
