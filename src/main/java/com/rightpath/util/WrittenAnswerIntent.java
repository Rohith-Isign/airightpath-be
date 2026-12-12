package com.rightpath.util;

import java.util.regex.Pattern;

/** Explicit requests for a written answer, without treating spoken explanations as coding tasks. */
public final class WrittenAnswerIntent {
    private WrittenAnswerIntent() {}

    private static final Pattern REQUEST = Pattern.compile(
            "(?:^|[.!?]\\s+|[,;:]\\s+|\\b(?:please|now|then)\\s+)"
            + "(?:(?:could|can|would|will)\\s+you\\s+(?:please\\s+)?)?"
            + "(?:write|implement|code up|create|develop|fix|correct|rewrite|debug|type|enter|provide|submit|draft|complete|fill in)"
            + "\\b[^.!?\\n]{0,100}\\b"
            + "(?:function|program|method|class|script|query|algorithm|snippet|code|logic|pseudo[ -]?code|"
            + "solution|expression|output|input|test cases?|configuration|json|sql)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NOTEPAD = Pattern.compile(
            "(?:^|[.!?]\\s+|[,;:]\\s+|\\b(?:please|now|then)\\s+)"
            + "(?:(?:could|can|would|will)\\s+you\\s+(?:please\\s+)?)?"
            + "(?:write|type|enter|put|fill|complete|submit)\\b[^.!?\\n]{0,100}"
            + "\\b(?:in|into|using)\\s+(?:the\\s+|your\\s+)?(?:notepad|editor|text box)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern OPEN_NOTEPAD = Pattern.compile(
            "(?:^|[.!?]\\s+|\\bplease\\s+)(?:(?:could|can|would)\\s+you\\s+)?"
            + "(?:use|open)\\s+(?:the\\s+|your\\s+)?(?:notepad|editor)\\b", Pattern.CASE_INSENSITIVE);

    public static boolean requiresWriting(String text) {
        if (text == null || text.isBlank()) return false;
        String clean = text.replaceAll("\\[[A-Z_ -]+(?::[^\\]]*)?]", " ").strip();
        return REQUEST.matcher(clean).find() || NOTEPAD.matcher(clean).find() || OPEN_NOTEPAD.matcher(clean).find();
    }
}
