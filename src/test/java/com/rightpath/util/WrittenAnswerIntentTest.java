package com.rightpath.util;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.rightpath.service.InterviewConductPolicy;

class WrittenAnswerIntentTest {
    private final InterviewReplyParser parser = new InterviewReplyParser(
            new InterviewConductPolicy(new PromptInjectionGuard()));

    @Test
    void explicitWrittenAnswersOpenNotepadIncludingWrongTheoryTags() {
        for (String question : List.of(
                "Write the logic to check a palindrome.",
                "Could you please write pseudocode for this solution?",
                "Please type the expected output.",
                "[THEORY] Write the SQL query for the second highest salary.",
                "Using Java, implement a method to reverse a list.",
                "Enter your answer in the notepad.",
                "Please use the notepad for your answer.",
                "Please correct your code to handle an empty input.")) {
            assertTrue(parser.parse(question).spokenText().startsWith("[CODING]"), question);
        }
    }

    @Test
    void spokenExplanationsDoNotOpenNotepad() {
        for (String question : List.of(
                "Explain the logic behind dependency injection.",
                "[THEORY] Explain how you would write a class that is thread safe.",
                "What is the output of this program?",
                "How would you implement a cache?",
                "Explain how you would write a function in the editor.",
                "You do not need to write any code. Explain your approach.")) {
            assertFalse(parser.parse(question).spokenText().startsWith("[CODING]"), question);
        }
    }
}
