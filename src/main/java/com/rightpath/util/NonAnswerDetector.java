package com.rightpath.util;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Whether a spoken answer is only the candidate saying they cannot answer, or asking to move on.
 *
 * <p>Decided here and not left to the model: "I didn't have an idea on this concept, can you skip it?" was rated
 * 3/10, and the report then invented something the candidate had got right to explain the mark.</p>
 *
 * <p>Deliberately strict. An answer counts as a non-answer only when it says so <em>and</em> nothing but politeness
 * is left once that is taken out, so "I don't know the exact formula, but IDs beat classes" is still an answer.</p>
 */
public final class NonAnswerDetector {

    private static final Pattern ADMISSION = Pattern.compile("\\b("
            + "(i )?(do not|did not|does not) (really |actually |exactly )?(know|remember|recall|understand)"
            + "|(i )?(do not|did not) (have|get) (any |an |much |the )?(idea|knowledge|clue)"
            + "|(i )?(have|got) (no|not any) (idea|knowledge|clue)"
            + "|no (idea|clue)"
            + "|(i am |am )?not (sure|aware|familiar)"
            + "|(i )?(have not|never) (learned|learnt|studied|used|worked on|worked with|heard of|prepared)"
            + "|(i )?(cannot|can not|am unable to|am not able to) (answer|explain|recall|remember)"
            + "|((can|could|shall|may) (you|we|i) )?(please )?(skip|pass)( on)?( to)?( the)?( next)?"
            + "( (it|this|that|question|one))?"
            + "|((can|could) (you|we) )?(please )?(move|go) (on )?(to )?(the )?next( (question|one))?"
            + "|next question"
            + ")\\b");

    /** Words that carry no answer of their own. */
    private static final Set<String> FILLER = Set.of(("yes yeah no ok okay so sir madam maam mam sorry actually "
            + "basically honestly really exactly particularly particular uh um hmm well and but i am a an the this "
            + "that it one about on of to for me my in with at all much too very now right currently yet please "
            + "kindly concept topic question answer area part can could you we thank thanks just here")
            .split(" "));

    private NonAnswerDetector() {
    }

    /** @param answer the stored or spoken answer; one that carries code is always an answer */
    public static boolean isNonAnswer(String answer) {
        if (answer == null || answer.contains("[CODE (")) {
            return false;
        }
        String text = answer.toLowerCase(Locale.ROOT)
                .replace((char) 0x2019, '\'')
                .replaceAll("\\bcan't\\b", "cannot")
                .replaceAll("\\bdon'?t\\b", "do not")
                .replaceAll("\\bdidn'?t\\b", "did not")
                .replaceAll("\\bdoesn'?t\\b", "does not")
                .replaceAll("\\bhaven'?t\\b", "have not")
                .replaceAll("\\bi'?m\\b", "i am")
                .replaceAll("\\bi've\\b", "i have")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        if (!ADMISSION.matcher(text).find()) {
            return false;
        }
        for (String word : ADMISSION.matcher(text).replaceAll(" ").trim().split("\\s+")) {
            if (!word.isEmpty() && !FILLER.contains(word)) {
                return false;
            }
        }
        return true;
    }
}
