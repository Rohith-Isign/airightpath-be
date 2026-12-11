package com.rightpath.enums;

/**
 * The four assessment levels a candidate's results are released by.
 *
 * <ul>
 *   <li>L1 — aptitude and coding assessment ({@code Result} rows)</li>
 *   <li>L2 — technical AI interview ({@link InterviewRound#L2_TECHNICAL})</li>
 *   <li>L3 — advanced technical interview ({@link InterviewRound#L3_ADVANCED_TECHNICAL})</li>
 *   <li>L4 — final round ({@link InterviewRound#L4_MANAGERIAL})</li>
 * </ul>
 * An administrator switches each level on or off per candidate (and, if needed,
 * per job). A level that is off is withheld everywhere the candidate could read
 * it: score, report and feedback.
 */
public enum ResultLevel {
    L1, L2, L3, L4;

    /** The level an interview round's result belongs to. A schedule with no round is technical, so L2. */
    public static ResultLevel of(InterviewRound round) {
        return switch (InterviewRound.orDefault(round)) {
            case L2_TECHNICAL -> L2;
            case L3_ADVANCED_TECHNICAL -> L3;
            case L4_MANAGERIAL -> L4;
        };
    }

    /** The level of a gap-report stage name such as {@code L1_CODING} or {@code L3_ADVANCED_TECHNICAL}. */
    public static ResultLevel ofStage(String stage) {
        if (stage == null || stage.length() < 2) {
            return null;
        }
        try {
            return valueOf(stage.substring(0, 2));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
