package com.rightpath.entity.learning;

import java.time.LocalDate;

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
 * A candidate's practice on one calendar day (business time zone). One row per
 * candidate per day; the streak and the week strip are read from these rows.
 *
 * <p>A day counts towards the streak when at least one question was
 * <b>solved</b> that day, so opening a page or a wrong answer does not keep a
 * streak alive.</p>
 */
@Entity
@Table(name = "practice_activity",
        uniqueConstraints = @UniqueConstraint(name = "uk_practice_activity_day",
                columnNames = { "candidate_email", "activity_date" }))
@Getter
@Setter
@NoArgsConstructor
public class PracticeActivity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 150)
    private String candidateEmail;

    @Column(name = "activity_date", nullable = false)
    private LocalDate activityDate;

    @Column(name = "solved_count", nullable = false)
    private int solvedCount;

    @Column(name = "attempted_count", nullable = false)
    private int attemptedCount;
}
