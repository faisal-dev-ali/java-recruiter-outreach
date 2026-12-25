package com.faisal.outreach.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One recruiter contact and everything that happened with it.
 *
 * <p>Instances held by {@link ApplicationStore} are never handed out directly:
 * callers always get a copy, and changes go through {@code store.update(...)}.
 * Public fields keep this plain data holder short and readable by Jackson.
 */
public final class JobApplication {

    private static final int MAX_EVENTS = 60;

    public String id;
    public String recruiterName;
    public String recruiterEmail;
    public String companyName;
    public String jobTitle = "";
    public String jobLink = "";
    public String notes = "";
    public boolean doNotContact;

    public PipelineStage stage = PipelineStage.APPLIED;
    public OutreachStatus status = OutreachStatus.PENDING;
    public OutreachType lastAction = OutreachType.INITIAL;
    public String details = "";

    public String templateId;
    public String resumeId;

    /** Content of the most recent send (or preview, if never sent). */
    public String subject;
    public String body;

    /** Content and Message-ID of the first successful send, used for resends and threading. */
    public String initialSubject;
    public String initialBody;
    public String messageId;

    public int attempts;
    public int followUpCount;

    public Instant createdAt;
    public Instant updatedAt;
    public Instant firstSentAt;
    public Instant lastSentAt;
    public Instant followUpAt;

    /** Set while an email is waiting to go out (scheduled or queued). */
    public OutreachType pendingAction;
    public String pendingTemplateId;
    public Instant scheduledAt;
    public boolean queued;
    /** Set just before a queued email leaves; still set afterwards only if the server stopped midway. */
    public Instant sendingSince;

    /** Wording frozen for the next send, so what was reviewed is what goes out. */
    public OutreachType draftKind;
    public String draftSubject;
    public String draftBody;

    public List<ApplicationEvent> events = new ArrayList<>();

    public JobApplication copy() {
        JobApplication c = new JobApplication();
        c.id = id;
        c.recruiterName = recruiterName;
        c.recruiterEmail = recruiterEmail;
        c.companyName = companyName;
        c.jobTitle = jobTitle;
        c.jobLink = jobLink;
        c.notes = notes;
        c.doNotContact = doNotContact;
        c.stage = stage;
        c.status = status;
        c.lastAction = lastAction;
        c.details = details;
        c.templateId = templateId;
        c.resumeId = resumeId;
        c.subject = subject;
        c.body = body;
        c.initialSubject = initialSubject;
        c.initialBody = initialBody;
        c.messageId = messageId;
        c.attempts = attempts;
        c.followUpCount = followUpCount;
        c.createdAt = createdAt;
        c.updatedAt = updatedAt;
        c.firstSentAt = firstSentAt;
        c.lastSentAt = lastSentAt;
        c.followUpAt = followUpAt;
        c.pendingAction = pendingAction;
        c.pendingTemplateId = pendingTemplateId;
        c.scheduledAt = scheduledAt;
        c.queued = queued;
        c.sendingSince = sendingSince;
        c.draftKind = draftKind;
        c.draftSubject = draftSubject;
        c.draftBody = draftBody;
        c.events = events == null ? new ArrayList<>() : new ArrayList<>(events);
        return c;
    }

    void addEvent(Instant at, String type, String message, String eventSubject, String eventBody) {
        events.add(new ApplicationEvent(at, type, message, eventSubject, eventBody));
        while (events.size() > MAX_EVENTS) {
            events.remove(0);
        }
        updatedAt = at;
    }

    void addEvent(Instant at, String type, String message) {
        addEvent(at, type, message, null, null);
    }

    void clearPending() {
        pendingAction = null;
        pendingTemplateId = null;
        scheduledAt = null;
        queued = false;
    }

    void clearDraft() {
        draftKind = null;
        draftSubject = null;
        draftBody = null;
    }
}
