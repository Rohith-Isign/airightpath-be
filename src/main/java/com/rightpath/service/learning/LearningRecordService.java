package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.LearningDtos.NoteView;
import com.rightpath.dto.learning.LearningRecordDtos.AnswerSheet;
import com.rightpath.dto.learning.LearningRecordDtos.AnswerSheetView;
import com.rightpath.dto.learning.LearningRecordDtos.AnsweredQuestion;
import com.rightpath.dto.learning.LearningRecordDtos.CodingPart;
import com.rightpath.dto.learning.LearningRecordDtos.ConversationMessage;
import com.rightpath.dto.learning.LearningRecordDtos.ConversationRow;
import com.rightpath.entity.learning.LearningChatMessage;
import com.rightpath.entity.learning.LearningPlan;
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
import com.rightpath.service.learning.practice.PracticeCatalog;

/**
 * What a candidate was asked and answered in the Learning module, for the admin's candidate profile. Read-only.
 * Callers check the admin permission. Tests still open are left out: their answers are not in yet.
 */
@Service
@Transactional(readOnly = true)
public class LearningRecordService {

    static final String QUICK = "QUICK";
    static final String REASSESSMENT = "REASSESSMENT";
    private static final int PASS_MARK = 70;
    /** What the title falls back to once a rebuilt roadmap has dropped the topic. */
    private static final String OLD_TOPIC = "Topic from an earlier roadmap";

    private final LearningTopicTestRepository tests;
    private final ReassessmentAttemptRepository reassessments;
    private final LearningPracticeQuestionRepository quickQuestions;
    private final LearningTopicRepository topics;
    private final LearningPlanRepository plans;
    private final LearningNoteRepository notes;
    private final LearningChatMessageRepository chats;
    private final LearningAi ai;

    public LearningRecordService(LearningTopicTestRepository tests, ReassessmentAttemptRepository reassessments,
            LearningPracticeQuestionRepository quickQuestions, LearningTopicRepository topics,
            LearningPlanRepository plans, LearningNoteRepository notes, LearningChatMessageRepository chats,
            LearningAi ai) {
        this.tests = tests;
        this.reassessments = reassessments;
        this.quickQuestions = quickQuestions;
        this.topics = topics;
        this.plans = plans;
        this.notes = notes;
        this.chats = chats;
        this.ai = ai;
    }

    // ── Tests and quick questions ─────────────────────────────────────────

    /** Every finished test and every topic with quick questions answered, newest first. */
    public List<AnswerSheet> sheets(String email) {
        Map<String, String> titles = topicTitles(email);
        Map<Long, String> jobs = plans.findByCandidateEmailIgnoreCaseOrderByGeneratedAtDesc(email).stream()
                .collect(Collectors.toMap(LearningPlan::getId, LearningPlan::getJobPrefix));
        List<AnswerSheet> out = new ArrayList<>();
        tests.findByCandidateEmailIgnoreCaseAndStatus(email, LearningTopicTest.SUBMITTED)
                .forEach(t -> out.add(sheet(t, titles, jobs)));
        reassessments.findByCandidateEmailIgnoreCaseAndStatus(email, ReassessmentAttempt.SUBMITTED)
                .forEach(r -> out.add(sheet(r)));
        quickByTopic(email).forEach((topic, list) -> out.add(quickSheet(topic, list, titles)));
        out.sort(Comparator.comparing(AnswerSheet::answeredAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .reversed());
        return out;
    }

    /** One of them with its questions, the options chosen and the right answers. */
    public AnswerSheetView sheet(String email, String kind, String id) {
        if (QUICK.equals(kind)) {
            List<LearningPracticeQuestion> list = quickByTopic(email).get(id);
            if (list == null) {
                throw new ResourceNotFoundException("Questions not found");
            }
            Map<String, String> titles = topicTitles(email);
            return new AnswerSheetView(quickSheet(id, list, titles), true, list.stream()
                    .map(q -> new AnsweredQuestion(null, q.getPrompt(), strings(q.getOptionsJson()),
                            q.getSelectedIndex(), q.getCorrectIndex(), q.getExplanation()))
                    .toList(), List.of(), null, null);
        }
        if (REASSESSMENT.equals(kind)) {
            ReassessmentAttempt r = reassessments.findByAttemptKeyAndCandidateEmailIgnoreCase(id, email)
                    .filter(x -> ReassessmentAttempt.SUBMITTED.equals(x.getStatus()))
                    .orElseThrow(() -> new ResourceNotFoundException("Reassessment not found"));
            return new AnswerSheetView(sheet(r), r.getAnswersJson() != null,
                    questions(r.getQuestionsJson(), r.getAnswersJson(), "skillName"), List.of(), null, null);
        }
        LearningTopicTest t = tests.findByTestKeyAndCandidateEmailIgnoreCase(id, email)
                .filter(x -> LearningTopicTest.SUBMITTED.equals(x.getStatus()))
                .orElseThrow(() -> new ResourceNotFoundException("Test not found"));
        Map<Long, String> jobs = new LinkedHashMap<>();
        plans.findById(t.getPlanId()).ifPresent(p -> jobs.put(p.getId(), p.getJobPrefix()));
        List<CodingPart> coding = new ArrayList<>();
        items(t.getCodingJson())
                .forEach(c -> coding.add(new CodingPart(c.path("itemId").asText(), c.path("title").asText())));
        return new AnswerSheetView(sheet(t, topicTitles(email), jobs), true,
                questions(t.getQuestionsJson(), t.getAnswersJson(), "topicTitle"), coding,
                t.getWarnings(), t.getEndReason());
    }

    private static AnswerSheet sheet(LearningTopicTest t, Map<String, String> titles, Map<Long, String> jobs) {
        String title = t.getTopicKey() == null ? "Final test" : titles.getOrDefault(t.getTopicKey(), OLD_TOPIC);
        return new AnswerSheet(t.getTestKey(), t.getKind(), title, jobs.get(t.getPlanId()), t.getScore(),
                t.getCorrectCount() == null ? 0 : t.getCorrectCount(), t.getTotalQuestions(), t.getPassed(),
                t.getSubmittedAt());
    }

    private AnswerSheet sheet(ReassessmentAttempt r) {
        List<AnsweredQuestion> asked = questions(r.getQuestionsJson(), r.getAnswersJson(), "skillName");
        int correct = (int) asked.stream().filter(LearningRecordService::right).count();
        return new AnswerSheet(r.getAttemptKey(), REASSESSMENT, "Career reassessment", r.getJobPrefix(), r.getScore(),
                correct, asked.size(), r.getScore() == null ? null : r.getScore() >= PASS_MARK, r.getSubmittedAt());
    }

    private static AnswerSheet quickSheet(String topic, List<LearningPracticeQuestion> list,
            Map<String, String> titles) {
        int correct = (int) list.stream().filter(q -> Boolean.TRUE.equals(q.getCorrect())).count();
        LocalDateTime last = list.stream().map(LearningPracticeQuestion::getAnsweredAt).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        return new AnswerSheet(topic, QUICK, titles.getOrDefault(topic, OLD_TOPIC), null,
                Math.round(correct * 100f / list.size()), correct, list.size(), null, last);
    }

    /** Answered ones only, by topic, in the order they were asked. */
    private Map<String, List<LearningPracticeQuestion>> quickByTopic(String email) {
        return quickQuestions.findByCandidateEmailIgnoreCase(email).stream()
                .filter(q -> q.getSelectedIndex() != null)
                .sorted(Comparator.comparingInt(LearningPracticeQuestion::getPosition))
                .collect(Collectors.groupingBy(LearningPracticeQuestion::getTopicKey, LinkedHashMap::new,
                        Collectors.toList()));
    }

    private List<AnsweredQuestion> questions(String questionsJson, String answersJson, String topicField) {
        JsonNode answers = answersJson == null ? null : ai.fromJson(answersJson, JsonNode.class);
        List<AnsweredQuestion> out = new ArrayList<>();
        for (JsonNode q : items(questionsJson)) {
            JsonNode chosen = answers == null ? null : answers.get(q.path("id").asText());
            List<String> options = new ArrayList<>();
            q.path("options").forEach(o -> options.add(o.asText()));
            out.add(new AnsweredQuestion(q.path(topicField).asText(null), q.path("prompt").asText(), options,
                    chosen == null || chosen.isNull() ? null : Integer.valueOf(chosen.asInt()),
                    q.path("correctIndex").asInt(), q.path("explanation").asText(null)));
        }
        return out;
    }

    private static boolean right(AnsweredQuestion q) {
        return q.selectedIndex() != null && q.selectedIndex() == q.correctIndex();
    }

    // ── Notes and conversations ───────────────────────────────────────────

    public List<NoteView> notes(String email) {
        Map<String, String> titles = topicTitles(email);
        return notes.findByCandidateEmailIgnoreCaseOrderByUpdatedAtDesc(email).stream()
                .filter(n -> n.getContent() != null && !n.getContent().isBlank())
                .map(n -> new NoteView(n.getTopicKey(), titles.getOrDefault(n.getTopicKey(), OLD_TOPIC),
                        n.getContent(), n.getUpdatedAt()))
                .toList();
    }

    /** Each AI tutor, chapter and assistant conversation, latest first. */
    public List<ConversationRow> conversations(String email) {
        Map<String, String> titles = topicTitles(email);
        Map<List<String>, List<LearningChatMessage>> byChat = chats
                .findByCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(email).stream()
                .collect(Collectors.groupingBy(m -> List.of(m.getTopicKey(), ref(m)), LinkedHashMap::new,
                        Collectors.toList()));
        return byChat.entrySet().stream().map(e -> {
            List<LearningChatMessage> messages = e.getValue();
            String topic = e.getKey().get(0);
            String ref = e.getKey().get(1);
            return new ConversationRow(topic, ref, chatTitle(topic, ref, titles),
                    (int) messages.stream().filter(m -> "candidate".equals(m.getRole())).count(),
                    messages.get(messages.size() - 1).getCreatedAt());
        }).sorted(Comparator.comparing(ConversationRow::lastAt).reversed()).toList();
    }

    public List<ConversationMessage> conversation(String email, String topic, String ref) {
        return chats.findByCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(email).stream()
                .filter(m -> m.getTopicKey().equals(topic) && ref(m).equals(ref == null ? "" : ref))
                .map(m -> new ConversationMessage(m.getRole(), m.getContent(), m.getCreatedAt())).toList();
    }

    private static String ref(LearningChatMessage m) {
        return m.getJobPrefix() == null ? "" : m.getJobPrefix();
    }

    private static String chatTitle(String topic, String ref, Map<String, String> titles) {
        if (LearningChatMessage.ASSISTANT_KEY.equals(topic)) {
            return "Learning assistant, " + ref;
        }
        if (LearnTutorService.CHAPTER_KEY.equals(topic)) {
            String[] parts = ref.split("/", 2);
            return PracticeCatalog.subject(parts[0])
                    .map(s -> s.title() + ": " + (parts.length < 2 ? ""
                            : s.topic(parts[1]).map(PracticeCatalog.Topic::title).orElse(parts[1])))
                    .orElse(ref);
        }
        return titles.getOrDefault(topic, OLD_TOPIC);
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private Map<String, String> topicTitles(String email) {
        return topics.findByCandidateEmailIgnoreCase(email).stream()
                .collect(Collectors.toMap(LearningTopic::getTopicKey, LearningTopic::getTitle, (a, b) -> a));
    }

    private Iterable<JsonNode> items(String json) {
        JsonNode node = json == null ? null : ai.fromJson(json, JsonNode.class);
        return node == null ? List.of() : node;
    }

    private List<String> strings(String json) {
        List<String> list = ai.fromJson(json, new TypeReference<List<String>>() {
        });
        return list == null ? List.of() : list;
    }
}
