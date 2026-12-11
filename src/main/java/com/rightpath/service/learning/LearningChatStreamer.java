package com.rightpath.service.learning;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.rightpath.service.OpenAiStreamingService;

/**
 * Streams the tutor's and assistant's replies from OpenAI piece by piece, so the
 * candidate sees the answer start in about a second instead of waiting for all of it.
 * Chat uses a faster model ({@code rightpath.learning.chat-model}, gpt-4o-mini by
 * default). If streaming fails before any text arrives, it falls back to one normal call.
 */
@Component
public class LearningChatStreamer {

    private static final Logger log = LoggerFactory.getLogger(LearningChatStreamer.class);
    private static final int MAX_TOKENS = 700;

    private final OpenAiStreamingService streaming;
    private final LearningAi ai;
    private final String model;

    public LearningChatStreamer(OpenAiStreamingService streaming, LearningAi ai,
            @Value("${rightpath.learning.chat-model:gpt-4o-mini}") String model) {
        this.streaming = streaming;
        this.ai = ai;
        this.model = model;
    }

    /** Streams the reply to {@code onToken} and returns all of it. */
    public String stream(String prompt, int timeoutSeconds, Consumer<String> onToken) {
        try {
            String reply = streaming.streamChat(List.of(
                    Map.of("role", "system", "content", LearningAi.GUARDRAILS),
                    Map.of("role", "user", "content", prompt)), model, MAX_TOKENS, 0.5, onToken);
            if (!reply.isBlank()) {
                return reply;
            }
        } catch (IllegalStateException e) {
            log.warn("Chat streaming unavailable, answering in one piece: {}", e.getMessage());
        }
        String reply = ai.askText(prompt, timeoutSeconds);
        onToken.accept(reply);
        return reply;
    }
}
