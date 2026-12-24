package com.rightpath.enums;

/**
 * Which interview a candidate is sitting.
 *
 * <p>The AI interview was a single session walking six {@link InterviewPhase}
 * values, so "technical" and "behavioural" were stretches of one conversation
 * rather than separate events. A round is the event: it is scheduled on its own,
 * has its own deadline, its own prompt and its own result.</p>
 *
 * <p>Phases still exist inside a round — the model decides its own ordering
 * within the script it is given — so the two are not alternatives. A round says
 * which interview; a phase says where you are inside one.</p>
 */
public enum InterviewRound {

    /** Basic to intermediate technical screen, kept short (see {@code interview.l2.max-duration-minutes}). */
    L2_TECHNICAL("L2 — Technical", PromptType.INTERVIEW_L2_TECHNICAL, true),

    /**
     * The deeper, advanced technical round for candidates who passed L2: expert questions and coding, taken from the
     * job description and from what L2 already showed, ending in a verdict on whether the person suits the role.
     */
    L3_ADVANCED_TECHNICAL("L3 — Advanced Technical", PromptType.INTERVIEW_L3_ADVANCED_TECHNICAL, true),

    /** Behavioural, leadership and culture-fit round, the one often called the HR / manager round. */
    L4_MANAGERIAL("L4 — Managerial", PromptType.INTERVIEW_L4_MANAGERIAL, false);

    /**
     * The round a schedule belongs to when it does not say.
     *
     * <p>Every interview booked before rounds existed is a technical one: that
     * was the only interview there was. Rows with a null round therefore read as
     * L2, which keeps historic results where reviewers expect them instead of
     * silently reclassifying them.</p>
     */
    public static final InterviewRound DEFAULT = L2_TECHNICAL;

    private final String displayName;
    private final PromptType promptType;
    private final boolean technical;

    InterviewRound(String displayName, PromptType promptType, boolean technical) {
        this.displayName = displayName;
        this.promptType = promptType;
        this.technical = technical;
    }

    /**
     * Whether this round tests technical skill: it is marked on technical grading rules and the candidate may be asked
     * to write code. False for the managerial round.
     */
    public boolean isTechnical() {
        return technical;
    }

    /** "L2", "L3" or "L4": the tag used in emails, reports and integrations. */
    public String shortName() {
        return name().substring(0, 2);
    }

    /** The round that must be passed before this one is offered, or null for the first round. */
    public InterviewRound previous() {
        return switch (this) {
            case L2_TECHNICAL -> null;
            case L3_ADVANCED_TECHNICAL -> L2_TECHNICAL;
            case L4_MANAGERIAL -> L3_ADVANCED_TECHNICAL;
        };
    }

    /** Label for screens and emails. */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * The prompt type holding this round's instructions.
     *
     * <p>Callers should fall back to {@link PromptType#INTERVIEW} when no prompt
     * of this type is configured, so a job set up before rounds existed still
     * interviews with the prompt it has.</p>
     */
    public PromptType getPromptType() {
        return promptType;
    }

    /** Null-safe read, for schedules written before the column existed. */
    public static InterviewRound orDefault(InterviewRound round) {
        return round == null ? DEFAULT : round;
    }
}
