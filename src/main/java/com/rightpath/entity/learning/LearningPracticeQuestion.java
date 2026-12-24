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
 * A practice question on one topic, and the candidate's answer to it.
 *
 * <p>The correct option and its explanation stay on the server until the
 * candidate has answered; the client is only ever sent the prompt and options
 * before that.</p>
 */
@Entity
@Table(name = "learning_practice_questions",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_practice_key", columnNames = "question_key"),
        indexes = @Index(name = "idx_learning_practice_topic_email", columnList = "topic_key, candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class LearningPracticeQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "question_key", nullable = false, length = 36)
    private String questionKey;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    private int position;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String prompt;

    /** JSON array of strings. */
    @Column(columnDefinition = "TEXT", nullable = false)
    private String optionsJson;

    private int correctIndex;

    @Column(columnDefinition = "TEXT")
    private String explanation;

    @Column(length = 16)
    private String difficulty;

    /** Null until answered. */
    private Integer selectedIndex;
    private Boolean correct;
    private LocalDateTime answeredAt;

    private LocalDateTime createdAt;
}
