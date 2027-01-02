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
 * One graded multiple-choice test on the learning platform, and its result.
 *
 * <p>Three kinds, all stored the same way:</p>
 * <ul>
 *   <li>{@link #KIND_TOPIC} — the test at the end of a topic. Passing it is what
 *       completes the topic.</li>
 *   <li>{@link #KIND_RETEST} — taken again on a completed topic, with fresh
 *       questions, to check the learning stuck.</li>
 *   <li>{@link #KIND_FINAL} — one test across every topic of a plan, once all of
 *       them are completed. {@code topicKey} is null; each question carries its
 *       own topic so the result can be broken down per topic.</li>
 * </ul>
 *
 * <p>{@code questionsJson} holds the correct answers and explanations. They are
 * sent to the client only after submission, so the test cannot be read off
 * the network tab.</p>
 */
@Entity
@Table(name = "learning_topic_tests",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_test_key", columnNames = "test_key"),
        indexes = {
                @Index(name = "idx_learning_test_topic_email", columnList = "topic_key, candidate_email"),
                @Index(name = "idx_learning_test_plan_email", columnList = "plan_id, candidate_email")
        })
@Getter
@Setter
@NoArgsConstructor
public class LearningTopicTest {

    public static final String KIND_TOPIC = "TOPIC";
    public static final String KIND_RETEST = "RETEST";
    public static final String KIND_FINAL = "FINAL";

    public static final String GENERATED = "GENERATED";
    public static final String SUBMITTED = "SUBMITTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The id the client sees; the numeric id never leaves the server. */
    @Column(name = "test_key", nullable = false, length = 36)
    private String testKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    /** Null for a FINAL test, which covers the whole plan. */
    @Column(name = "topic_key", length = 36)
    private String topicKey;

    @Column(nullable = false, length = 16)
    private String kind;

    @Column(nullable = false, length = 16)
    private String status = GENERATED;

    /** JSON array of questions, answers included. Server-side only until submitted. */
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String questionsJson;

    /** JSON object of question id to chosen option index, once submitted. */
    @Column(columnDefinition = "TEXT")
    private String answersJson;

    /** 0-100, null until submitted. */
    /** FINAL only: the coding problems of the test, as JSON (practice item ids). Null on other tests. */
    @Column(name = "coding_json", columnDefinition = "TEXT")
    private String codingJson;

    private Integer score;
    private Integer correctCount;
    private int totalQuestions;
    private Boolean passed;

    /** Proctored tests only: warnings the exam screen counted. Null when the test was not proctored. */
    private Integer warnings;
    /** Proctored tests only: why the exam ended itself; null when the candidate submitted. */
    @Column(name = "end_reason", length = 300)
    private String endReason;

    private LocalDateTime createdAt;
    private LocalDateTime submittedAt;
}
