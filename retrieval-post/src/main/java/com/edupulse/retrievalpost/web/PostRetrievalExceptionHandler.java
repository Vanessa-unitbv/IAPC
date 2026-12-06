package com.edupulse.retrievalpost.web;

import com.edupulse.retrievalpost.candidate.UpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Invalid requests get 400 with what was wrong. When retrieval-pre rejects the request (for example an unknown
 * filter) its explanation is passed on with 400; when it is down the answer is 502.
 */
@RestControllerAdvice
public class PostRetrievalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(PostRetrievalExceptionHandler.class);

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<Map<String, Object>> invalidRequest(InvalidRequestException e) {
        return error(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(UpstreamException.class)
    public ResponseEntity<Map<String, Object>> upstream(UpstreamException e) {
        if (e.isClientError()) {
            return error(HttpStatus.BAD_REQUEST, "Rejected by retrieval-pre", e.getMessage());
        }
        log.error("Candidate retrieval failed: {}", e.getMessage());
        return error(HttpStatus.BAD_GATEWAY, "Candidate retrieval failed", e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String error, String detail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("error", error);
        body.put("details", List.of(detail == null ? "" : detail));
        body.put("timestamp", Instant.now().toString());
        return ResponseEntity.status(status)
                .contentType(new MediaType("application", "json", StandardCharsets.UTF_8))
                .body(body);
    }
}
