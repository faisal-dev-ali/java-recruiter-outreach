package com.faisal.outreach.web;

import com.faisal.outreach.core.OutreachException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** Sends user-facing problems back as {"message", "code"}. Anything else is left to Spring. */
@RestControllerAdvice(assignableTypes = {ApiController.class, AuthController.class, OutreachController.class,
        TickController.class})
public class ApiErrorHandler {

    @ExceptionHandler(OutreachException.class)
    public ResponseEntity<Map<String, String>> handle(OutreachException e) {
        int status = switch (e.kind()) {
            case INVALID -> 400;
            case NOT_FOUND -> 404;
            case CONFLICT, DUPLICATE -> 409;
            case LIMIT -> 429;
            case UNAVAILABLE -> 503;
        };
        return ResponseEntity.status(status).body(Map.of("message", e.getMessage(), "code", e.kind().name()));
    }
}
