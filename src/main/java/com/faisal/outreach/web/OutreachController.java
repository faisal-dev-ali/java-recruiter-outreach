package com.faisal.outreach.web;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.faisal.outreach.core.OutreachApi;
import com.faisal.outreach.core.Workspaces;

/** The original one-shot endpoint, kept so existing scripts keep working. */
@RestController
@RequestMapping("/api/outreach")
public class OutreachController {

    public record OutreachRequest(String recruiterName, String recruiterEmail, String companyName) {
    }

    private final Workspaces workspaces;

    public OutreachController(Workspaces workspaces) {
        this.workspaces = workspaces;
    }

    @PostMapping("/send")
    public ResponseEntity<OutreachApi.LegacyResult> sendEmail(@RequestBody OutreachRequest body,
                                                              HttpServletRequest request) {
        String account = (String) request.getAttribute(AccessFilter.ACCOUNT);
        return ResponseEntity.ok(workspaces.api(account).legacySend(
                body.recruiterName(), body.recruiterEmail(), body.companyName()));
    }
}
