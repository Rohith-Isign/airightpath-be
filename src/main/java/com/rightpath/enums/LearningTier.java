package com.rightpath.enums;

/**
 * A candidate's learning plan tier. Each tier includes everything below it.
 *
 * <ul>
 *   <li>{@link #FREE} — every candidate, with no record needed: their own results,
 *       the evidence-based skill gap report and the topic roadmap built from it.</li>
 *   <li>{@link #LEARN} — lessons, the AI tutor chat, notes and practice questions.</li>
 *   <li>{@link #GROW} — adds one-to-one AI Professor coaching sessions.</li>
 *   <li>{@link #CAREER} — adds role readiness, reassessment and career support requests.</li>
 * </ul>
 *
 * <p>The server checks the tier on every call (see LearningEntitlementService);
 * the screen hiding a locked module is a convenience, not the control.</p>
 */
public enum LearningTier {
    FREE,
    LEARN,
    GROW,
    CAREER;

    /** Whether this tier includes {@code required}. */
    public boolean includes(LearningTier required) {
        return this.ordinal() >= required.ordinal();
    }
}
