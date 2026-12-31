package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Persisted Grammar Studio progress (mastered topics, points, streak, read
 * lessons, and best scores) for a candidate so it syncs across devices and is
 * visible to admins/reviewers.
 */
@Entity
@Table(name = "learning_grammar_progress",
        uniqueConstraints = @UniqueConstraint(name = "uk_grammar_progress_email",
                columnNames = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class GrammarProgress {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(nullable = false)
    private int points = 0;

    @Column(nullable = false)
    private int streak = 0;

    @Column(name = "read_topic_ids_json", columnDefinition = "TEXT")
    private String readTopicIdsJson;

    @Column(name = "mastered_topic_ids_json", columnDefinition = "TEXT")
    private String masteredTopicIdsJson;

    @Column(name = "best_scores_json", columnDefinition = "TEXT")
    private String bestScoresJson;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
