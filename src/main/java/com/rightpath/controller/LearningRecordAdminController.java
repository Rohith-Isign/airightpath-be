package com.rightpath.controller;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.rightpath.dto.learning.CommunicationDtos.AttemptSummary;
import com.rightpath.dto.learning.CommunicationDtos.AttemptView;
import com.rightpath.dto.learning.LearningDtos.NoteView;
import com.rightpath.dto.learning.LearningDtos.ProfessorSessionView;
import com.rightpath.dto.learning.LearningRecordDtos.AnswerSheet;
import com.rightpath.dto.learning.LearningRecordDtos.AnswerSheetView;
import com.rightpath.dto.learning.LearningRecordDtos.ConversationMessage;
import com.rightpath.dto.learning.LearningRecordDtos.ConversationRow;
import com.rightpath.dto.learning.PracticeDtos.ItemView;
import com.rightpath.dto.learning.PracticeDtos.PracticeRecordRow;
import com.rightpath.service.learning.LearningRecordService;
import com.rightpath.service.learning.ProfessorService;
import com.rightpath.service.learning.communication.CommunicationService;
import com.rightpath.service.learning.practice.PracticeService;

/**
 * Admin → User Management → candidate profile: what the candidate did in the
 * Learning module, down to each answer. Read-only. The roadmap comes from
 * {@link LearningAdminController} and coding tests from {@link LearningCodingTestAdminController}.
 */
@RestController
@RequestMapping("/api/learning/admin/record")
@PreAuthorize("hasAuthority('LEARNING_MANAGE')")
public class LearningRecordAdminController {

    private final PracticeService practice;
    private final ProfessorService interviews;
    private final CommunicationService communication;
    private final LearningRecordService record;

    public LearningRecordAdminController(PracticeService practice, ProfessorService interviews,
            CommunicationService communication, LearningRecordService record) {
        this.practice = practice;
        this.interviews = interviews;
        this.communication = communication;
        this.record = record;
    }

    /** Topic tests, re-tests, final tests, reassessments and quick questions, newest first. */
    @GetMapping("/answers")
    public List<AnswerSheet> answers(@RequestParam String email) {
        return record.sheets(email);
    }

    @GetMapping("/answers/{id}")
    public AnswerSheetView answerSheet(@PathVariable String id, @RequestParam String kind,
            @RequestParam String email) {
        return record.sheet(email, kind, id);
    }

    @GetMapping("/notes")
    public List<NoteView> notes(@RequestParam String email) {
        return record.notes(email);
    }

    @GetMapping("/chats")
    public List<ConversationRow> chats(@RequestParam String email) {
        return record.conversations(email);
    }

    @GetMapping("/chats/messages")
    public List<ConversationMessage> chat(@RequestParam String email, @RequestParam String topic,
            @RequestParam(defaultValue = "") String ref) {
        return record.conversation(email, topic, ref);
    }

    @GetMapping("/practice")
    public List<PracticeRecordRow> practice(@RequestParam String email) {
        return practice.recordForAdmin(email);
    }

    @GetMapping("/practice/{id}")
    public ItemView practiceItem(@PathVariable String id, @RequestParam String email) {
        return practice.itemForAdmin(email, id);
    }

    @GetMapping("/interviews")
    public List<ProfessorSessionView> interviews(@RequestParam String email) {
        return interviews.historyForAdmin(email);
    }

    @GetMapping("/interviews/{id}")
    public ProfessorSessionView interview(@PathVariable String id, @RequestParam String email) {
        return interviews.getForAdmin(email, id);
    }

    @GetMapping("/communication")
    public List<AttemptSummary> communication(@RequestParam String email) {
        return communication.historyForAdmin(email);
    }

    @GetMapping("/communication/{id}")
    public AttemptView communicationAttempt(@PathVariable String id, @RequestParam String email) {
        return communication.attemptForAdmin(email, id);
    }
}
