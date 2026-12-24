package com.rightpath.exceptions;

import com.rightpath.enums.ResultLevel;

/**
 * The candidate asked for a result the administrator has not released to them.
 *
 * <p>Answered as 403 {@code RESULT_NOT_RELEASED}. The message is the same
 * whether the result exists or not, so the refusal itself says nothing about
 * how the candidate did.</p>
 */
public class ResultNotReleasedException extends RuntimeException {

    private final ResultLevel level;

    public ResultNotReleasedException(ResultLevel level) {
        super("This result has not been released to you yet. The hiring team will share it when it is ready.");
        this.level = level;
    }

    public ResultLevel getLevel() {
        return level;
    }
}
