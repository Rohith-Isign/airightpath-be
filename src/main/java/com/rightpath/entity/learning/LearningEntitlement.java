package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import com.rightpath.enums.LearningTier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * What an administrator has released to one candidate, set from User Management
 * → Manage Access.
 *
 * <p>Two groups of switches:</p>
 * <ul>
 *   <li><b>Plans</b> — Learn, Grow and Career, each on or off on its own, with an
 *       optional end date after which all three are off.</li>
 *   <li><b>Result visibility</b> — L1 to L4, the candidate's default for every
 *       job. {@link ResultVisibilityOverride} can change it for one job.</li>
 * </ul>
 *
 * <p>All switches are nullable so rows written before they existed still mean
 * what they meant: a null plan switch follows the old cumulative {@code tier},
 * and a null result switch follows the system default
 * ({@code rightpath.learning.results-visible-by-default}). A candidate with no
 * row has every plan off and the default result visibility.</p>
 */
@Entity
@Table(name = "learning_entitlements",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_entitlement_email", columnNames = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class LearningEntitlement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    /** Legacy cumulative tier; only read when a plan switch below is null. */
    private LearningTier tier = LearningTier.FREE;

    private Boolean learnEnabled;
    private Boolean growEnabled;
    private Boolean careerEnabled;

    private Boolean showL1;
    private Boolean showL2;
    private Boolean showL3;
    private Boolean showL4;

    /** After this every plan is off. Null means no end date. Result visibility does not expire. */
    private LocalDateTime expiresAt;

    @Column(columnDefinition = "TEXT")
    private String adminNote;

    @Column(length = 191)
    private String updatedBy;

    /** When the candidate last opened the bell; learning news up to then is read. */
    private LocalDateTime alertsSeenAt;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
