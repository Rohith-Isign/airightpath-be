package com.rightpath.dto.voice;

import java.time.LocalDateTime;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResumeResponse {
    private boolean hasActiveSession;
    private Long scheduleId;
    private int currentQuestionIndex;
    private int warningCount;
    private String interviewerName;
    /** Explicit non-resumable reason when hasActiveSession is false (e.g. ALREADY_COMPLETED, TIME_EXPIRED, NOT_STARTED, NOT_FOUND). */
    private String reason;
    private String attemptStatus;
    private String completionReason;
    private LocalDateTime startedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime serverTime;
    private List<ConversationEntryDTO> conversationHistory;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConversationEntryDTO {
        private String role;
        private String content;
        private String timestamp;
        private String codeContent;
        private String codeLanguage;
        private String codeOutput;
        private String turnKind;
    }
}
