package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.entity.learning.LearningChatMessage;
import com.rightpath.entity.learning.LearningPracticeQuestion;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.entity.learning.ReassessmentAttempt;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningChatMessageRepository;
import com.rightpath.repository.learning.LearningNoteRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPracticeQuestionRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.ReassessmentAttemptRepository;

/** What the admin sees of a candidate's answers. */
class LearningRecordServiceTest {

    private static final String ME = "me@example.com";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 10, 0);
    private static final String QUESTIONS = """
            [{"id":"q1","topicTitle":"Loops","skillName":"Java","prompt":"P1","options":["a","b"],"correctIndex":1,"explanation":"why"},
             {"id":"q2","topicTitle":"Loops","skillName":"Java","prompt":"P2","options":["a","b"],"correctIndex":0}]""";

    private final ObjectMapper mapper = new ObjectMapper();
    private final LearningTopicTestRepository tests = mock(LearningTopicTestRepository.class);
    private final ReassessmentAttemptRepository reassessments = mock(ReassessmentAttemptRepository.class);
    private final LearningPracticeQuestionRepository quick = mock(LearningPracticeQuestionRepository.class);
    private final LearningTopicRepository topics = mock(LearningTopicRepository.class);
    private final LearningChatMessageRepository chats = mock(LearningChatMessageRepository.class);
    private final LearningAi ai = mock(LearningAi.class);
    private final LearningRecordService service = new LearningRecordService(tests, reassessments, quick, topics,
            mock(LearningPlanRepository.class), mock(LearningNoteRepository.class), chats, ai);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(ai.fromJson(any(), any(Class.class)))
                .thenAnswer(i -> mapper.readValue(i.<String>getArgument(0), JsonNode.class));
        when(ai.fromJson(any(), any(TypeReference.class)))
                .thenAnswer(i -> mapper.readValue(i.<String>getArgument(0), i.<TypeReference<Object>>getArgument(1)));
        LearningTopic topic = new LearningTopic();
        topic.setTopicKey("t1");
        topic.setTitle("Java loops");
        when(topics.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(topic));
    }

    private LearningTopicTest test(String status) {
        LearningTopicTest t = new LearningTopicTest();
        t.setTestKey("k");
        t.setTopicKey("t1");
        t.setPlanId(1L);
        t.setKind(LearningTopicTest.KIND_TOPIC);
        t.setStatus(status);
        t.setQuestionsJson(QUESTIONS);
        t.setAnswersJson("{\"q1\":0}");
        t.setTotalQuestions(2);
        t.setScore(0);
        t.setSubmittedAt(NOW);
        when(tests.findByTestKeyAndCandidateEmailIgnoreCase("k", ME)).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void aTestShowsWhatWasChosenAndWhatWasRight() {
        test(LearningTopicTest.SUBMITTED);
        var view = service.sheet(ME, "TOPIC", "k");
        assertEquals("Java loops", view.sheet().title());
        assertEquals(0, view.questions().get(0).selectedIndex());
        assertEquals(1, view.questions().get(0).correctIndex());
        assertEquals("why", view.questions().get(0).explanation());
        assertNull(view.questions().get(1).selectedIndex(), "left blank");
        assertThrows(ResourceNotFoundException.class, () -> service.sheet("other@example.com", "TOPIC", "k"));
    }

    @Test
    void anOpenTestIsNotShown() {
        test(LearningTopicTest.GENERATED);
        assertThrows(ResourceNotFoundException.class, () -> service.sheet(ME, "TOPIC", "k"));
    }

    @Test
    void anOldReassessmentSaysItsAnswersWereNotKept() {
        ReassessmentAttempt r = new ReassessmentAttempt();
        r.setAttemptKey("r");
        r.setStatus(ReassessmentAttempt.SUBMITTED);
        r.setQuestionsJson(QUESTIONS);
        when(reassessments.findByAttemptKeyAndCandidateEmailIgnoreCase("r", ME)).thenReturn(Optional.of(r));
        assertFalse(service.sheet(ME, "REASSESSMENT", "r").answersKept());
        r.setAnswersJson("{\"q1\":1}");
        var view = service.sheet(ME, "REASSESSMENT", "r");
        assertTrue(view.answersKept());
        assertEquals(1, view.sheet().correct());
        assertEquals("Java", view.questions().get(0).topic());
    }

    @Test
    void everyKindIsListedNewestFirst() {
        LearningTopicTest done = test(LearningTopicTest.SUBMITTED);
        when(tests.findByCandidateEmailIgnoreCaseAndStatus(ME, LearningTopicTest.SUBMITTED))
                .thenReturn(List.of(done));
        LearningPracticeQuestion answered = new LearningPracticeQuestion();
        answered.setTopicKey("t1");
        answered.setSelectedIndex(1);
        answered.setCorrect(true);
        answered.setAnsweredAt(NOW.plusDays(1));
        LearningPracticeQuestion skipped = new LearningPracticeQuestion();
        skipped.setTopicKey("t1");
        when(quick.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(answered, skipped));
        var sheets = service.sheets(ME);
        assertEquals(List.of("QUICK", "TOPIC"), sheets.stream().map(s -> s.kind()).toList());
        assertEquals(1, sheets.get(0).total(), "only answered questions count");
    }

    @Test
    void conversationsAreGroupedAndNamed() {
        when(chats.findByCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(ME)).thenReturn(List.of(
                message("t1", null, "candidate", 1), message("t1", null, "assistant", 2),
                message("ASSISTANT", "JOB", "candidate", 3), message("CHAPTER", "java/java-loops", "candidate", 4)));
        var rows = service.conversations(ME);
        assertEquals(3, rows.size());
        assertTrue(rows.get(0).title().startsWith("Java: Loops"));
        assertEquals("Learning assistant, JOB", rows.get(1).title());
        assertEquals("Java loops", rows.get(2).title());
        assertEquals(2, service.conversation(ME, "t1", "").size());
    }

    private static LearningChatMessage message(String topic, String ref, String role, int minute) {
        LearningChatMessage m = new LearningChatMessage();
        m.setTopicKey(topic);
        m.setJobPrefix(ref);
        m.setRole(role);
        m.setContent("text");
        m.setCreatedAt(NOW.plusMinutes(minute));
        return m;
    }
}
