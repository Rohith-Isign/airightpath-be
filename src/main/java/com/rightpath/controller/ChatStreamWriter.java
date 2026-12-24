package com.rightpath.controller;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Writes a chat reply as it is generated: one JSON object per line
 * ({@code {"t":"…"}} for each piece, then {@code {"done":{…saved message…}}} or
 * {@code {"error":"…"}}). Headers are written with the first piece, so a check that
 * fails earlier (quota, plan) still returns a normal JSON error.
 */
final class ChatStreamWriter {

    private final HttpServletResponse response;
    private final ObjectMapper mapper;
    private boolean started;

    ChatStreamWriter(HttpServletResponse response, ObjectMapper mapper) {
        this.response = response;
        this.mapper = mapper;
    }

    boolean started() {
        return started;
    }

    void token(String text) {
        line(Map.of("t", text));
    }

    void done(Object message) {
        line(Map.of("done", message));
    }

    void error(String message) {
        line(Map.of("error", message == null ? "The reply stopped early. Please try again." : message));
    }

    private void line(Object value) {
        try {
            if (!started) {
                started = true;
                response.setStatus(HttpServletResponse.SC_OK);
                response.setContentType("application/x-ndjson");
                response.setCharacterEncoding("UTF-8");
                response.setHeader("Cache-Control", "no-cache");
                response.setHeader("X-Accel-Buffering", "no");
            }
            response.getWriter().write(mapper.writeValueAsString(value) + "\n");
            response.getWriter().flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
