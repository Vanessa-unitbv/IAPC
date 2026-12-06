package com.edupulse.retrievalpre.search;

import com.edupulse.retrievalpre.filter.InvalidFilterException;
import com.edupulse.retrievalpre.filter.MetadataFilterParser;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Invalid requests get 400 with what was wrong; an invalid filter also gets the list of valid fields. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(InvalidFilterException.class)
    public ResponseEntity<Map<String, Object>> invalidFilter(InvalidFilterException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", 400);
        body.put("error", "Invalid filter");
        body.put("details", e.errors());
        body.putAll(MetadataFilterParser.describeWhitelist());
        body.put("timestamp", Instant.now().toString());
        return badRequest(body);
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<Map<String, Object>> invalidRequest(InvalidRequestException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", 400);
        body.put("error", "Invalid request");
        body.put("details", List.of(e.getMessage()));
        body.put("timestamp", Instant.now().toString());
        return badRequest(body);
    }

    private static ResponseEntity<Map<String, Object>> badRequest(Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(new MediaType("application", "json", java.nio.charset.StandardCharsets.UTF_8))
                .body(body);
    }
}
