package com.faisal.outreach.web;

import com.faisal.outreach.core.Workspaces;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * For the host's scheduler (see {@code vercel.json}): sends scheduled emails that are due while
 * nobody has the app open. It can only send what a user already scheduled.
 */
@RestController
@RequestMapping("/api")
public class TickController {

    private static final Duration BUDGET = Duration.ofSeconds(50);

    private final Workspaces workspaces;

    public TickController(Workspaces workspaces) {
        this.workspaces = workspaces;
    }

    @GetMapping("/tick")
    public ResponseEntity<Map<String, Boolean>> tick(HttpServletRequest request) {
        // Vercel sends CRON_SECRET, when it is set, with every scheduled call.
        if (!workspaces.scheduledRunAllowed(System.getenv("CRON_SECRET"), request.getHeader("Authorization"))) {
            return ResponseEntity.status(429).body(Map.of("ok", false));
        }
        workspaces.runDue(BUDGET);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
