package com.rightpath.exceptions;

/**
 * The candidate has sent as many AI chat messages today as their learning tier
 * allows.
 *
 * <p>Every chat message is a paid model call, so the allowance bounds the cost
 * of one account and stops a script from draining it. Answered as 429 with code
 * {@code LEARNING_DAILY_LIMIT}; the allowance resets on a rolling 24 hours.</p>
 */
public class LearningQuotaException extends RuntimeException {

    public LearningQuotaException(int limit) {
        super("You have used today's " + limit + " AI chat messages. The allowance resets within 24 hours.");
    }

    /** Any other daily AI allowance (e.g. practice question generation), worded by the caller. */
    public LearningQuotaException(String message) {
        super(message);
    }
}
