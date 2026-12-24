package com.faisal.outreach.web;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.faisal.outreach.core.OutreachException;

/** Sends user-facing problems back as {"message", "code"}. Anything else is left to Spring. */
@RestControllerAdvice(assignableTypes = {ApiController.class, AuthController.class, OutreachController.class})
public class ApiErrorHandler {

    @ExceptionHandler(OutreachException.class)
    public ResponseEntity<Map<String, String>> handle(OutreachException e) {
        int status = switch (e.kind()) {
            case INVALID -> 400;
            case NOT_FOUND -> 404;
            case CONFLICT, DUPLICATE -> 409;
            case LIMIT -> 429;
        };
        return ResponseEntity.status(status).body(Map.of("message", e.getMessage(), "code", e.kind().name()));
    }
}
