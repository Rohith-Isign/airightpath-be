package com.rightpath.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NonAnswerDetectorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Yes sir, I didn't have an idea on this concept particularly. Can you skip it for me?",
            "I don't know.",
            "Sorry, I don’t know the answer to this question.",
            "No idea, sir.",
            "I'm not sure about this one.",
            "Can we move to the next question, please?",
            "Please skip this question.",
            "I have not worked on this topic.",
    })
    void admissionsAndSkipRequestsAreNotAnswers(String answer) {
        assertTrue(NonAnswerDetector.isNonAnswer(answer), answer);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "I don't know the exact formula, but IDs beat classes.",
            "I'm not sure, maybe inheritance.",
            "You can skip rendering an element with display none.",
            "The pass keyword does nothing in Python.",
            "No.",
            "Specificity decides which rule is applied.",
            "I don't know\n\n[CODE (java)]\nreturn a + b;",
    })
    void anythingWithContentIsAnAnswer(String answer) {
        assertFalse(NonAnswerDetector.isNonAnswer(answer), answer);
    }
}
