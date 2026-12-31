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
 * Persists unscored Grow voice/doubt conversations — e.g. {@code speak} for the
 * open-ended Speak with AI studio, {@code __general__} for pre-session doubts,
 * or a coaching {@code sessionKey} for unscored side doubts inside AI Professor.
 */
@Entity
@Table(name = "learning_grow_voice_logs",
        uniqueConstraints = @UniqueConstraint(name = "uk_grow_voice_log_email_scope",
                columnNames = { "candidate_email", "scope_key" }),
        indexes = @Index(name = "idx_grow_voice_log_email", columnList = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class GrowVoiceLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "scope_key", nullable = false, length = 80)
    private String scopeKey;

    @Column(name = "messages_json", columnDefinition = "LONGTEXT")
    private String messagesJson;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
