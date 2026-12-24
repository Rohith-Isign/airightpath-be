package com.rightpath.exceptions;

import com.rightpath.enums.LearningTier;

/**
 * The administrator has not enabled the plan (Learn, Grow or Career) the candidate asked for.
 *
 * <p>Answered as 403 with code {@code LEARNING_ACCESS_DENIED} and the tier that
 * would unlock it, so the screen can say what to ask for rather than showing a
 * generic "forbidden".</p>
 */
public class LearningAccessException extends RuntimeException {

    private final LearningTier requiredTier;

    public LearningAccessException(LearningTier requiredTier) {
        super("The " + label(requiredTier) + " plan is not enabled for you. Ask the iSignTech team to enable it.");
        this.requiredTier = requiredTier;
    }

    private static String label(LearningTier tier) {
        String name = tier.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    public LearningTier getRequiredTier() {
        return requiredTier;
    }
}
