package com.faisal.outreach.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Every rule about who gets which email, and when.
 * Nothing here depends on Spring, so it can be tested with the JDK alone.
 */
public final class OutreachService {

    /** What happened to one delivery attempt. */
    public enum Outcome { SENT, PREVIEW, FAILED, SKIPPED, LIMIT }

    public record Delivery(JobApplication application, Outcome outcome) {
    }

    public record Composed(
            String subject,
            String body,
            List<String> problems,
            List<String> warnings,
            List<Prior> duplicates,
            boolean threaded,
            String templateId) {
    }

    public record Prior(String id, String recruiterName, String companyName, Instant lastSentAt,
                        boolean doNotContact) {
    }

    private record Contact(String name, String email, String company, String title, String link) {
    }

    private static final Set<String> PERSONAL_DOMAINS =
            Set.of("gmail.com", "yahoo.com", "outlook.com", "hotmail.com", "live.com", "icloud.com");
    private static final Duration MAX_SCHEDULE_AHEAD = Duration.ofDays(90);

    private final ApplicationStore apps;
    private final TemplateStore templates;
    private final ResumeStore resumes;
    private final SettingsStore settings;
    private final SendLedger ledger;
    private final MailGateway mail;
    private final OutreachLogService log;
    private final Clock clock;
    private final TemplateRenderer renderer = new TemplateRenderer();
    private final Object createLock = new Object();

    OutreachService(ApplicationStore apps, TemplateStore templates, ResumeStore resumes, SettingsStore settings,
                    SendLedger ledger, MailGateway mail, OutreachLogService log, Clock clock) {
        this.apps = apps;
        this.templates = templates;
        this.resumes = resumes;
        this.settings = settings;
        this.ledger = ledger;
        this.mail = mail;
        this.log = log;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ preview

    /** Renders an email exactly as it would be sent, without saving anything. */
    public Composed preview(Requests.Compose request) {
        Settings s = settings.get();
        Contact c = contact(request.recruiterName(), request.recruiterEmail(), request.companyName(),
                request.jobTitle(), request.jobLink());
        Contact shown = new Contact(
                c.name.isEmpty() ? "[recruiter name]" : c.name,
                c.email,
                c.company.isEmpty() ? "[company]" : c.company,
                c.title, c.link);
        EmailTemplate t = templates.resolve(request.templateId(), s.applicationTemplateId(), TemplateKind.APPLICATION);
        TemplateRenderer.Rendered r = render(t, request.subject(), request.body(), shown, s);

        List<Prior> duplicates = new ArrayList<>();
        List<String> warnings = new ArrayList<>(contentWarnings(r));
        if (Text.isEmail(c.email)) {
            apps.byEmail(c.email).forEach(a -> duplicates.add(prior(a)));
            if (PERSONAL_DOMAINS.contains(c.email.substring(c.email.indexOf('@') + 1).toLowerCase(Locale.ROOT))) {
                warnings.add("This is a personal mailbox, not a company address.");
            }
        }
        if (!c.company.isEmpty()) {
            apps.all().stream()
                    .filter(a -> a.companyName.equalsIgnoreCase(c.company)
                            && !a.recruiterEmail.equalsIgnoreCase(c.email)
                            && a.firstSentAt != null)
                    .findFirst()
                    .ifPresent(a -> warnings.add("You already emailed " + a.recruiterName + " at "
                            + a.companyName + " on " + day(a.lastSentAt) + "."));
        }
        return new Composed(r.subject(), r.body(), r.problems(), warnings, duplicates, false, t.id());
    }

    /** Renders the follow-up for an existing application. */
    public Composed previewFollowUp(String id, Requests.FollowUp request) {
        JobApplication app = apps.require(id);
        Settings s = settings.get();
        EmailTemplate t = templates.resolve(request.templateId(), s.followUpTemplateId(), TemplateKind.FOLLOW_UP);
        TemplateRenderer.Rendered r = render(t, request.subject(), request.body(), contactOf(app), s);
        boolean threaded = threads(app, s);
        String subject = threaded ? replySubject(app.initialSubject) : r.subject();
        return new Composed(subject, r.body(), r.problems(), contentWarnings(r), List.of(), threaded, t.id());
    }

    private static List<String> contentWarnings(TemplateRenderer.Rendered r) {
        List<String> warnings = new ArrayList<>();
        if (r.subject().length() > 70) {
            warnings.add("The subject is " + r.subject().length() + " characters. Phones often cut it short.");
        }
        int words = r.body().isBlank() ? 0 : r.body().trim().split("\\s+").length;
        if (words > 200) {
            warnings.add("The message is " + words + " words. Consider trimming it.");
        }
        return warnings;
    }

    // ------------------------------------------------------------------ new applications

    public Delivery submit(Requests.Compose request) {
        String mode = Text.isBlank(request.mode()) ? "send" : request.mode();
        switch (mode) {
            case "logged" -> {
                return new Delivery(logAlreadySent(request), Outcome.SKIPPED);
            }
            case "draft" -> {
                return new Delivery(create(request), Outcome.SKIPPED);
            }
            case "schedule" -> {
                Instant at = validSchedule(request.scheduledAt());
                requireAccountIfLive();
                JobApplication app = create(request);
                return new Delivery(scheduleExisting(app.id, OutreachType.INITIAL, at), Outcome.SKIPPED);
            }
            case "send" -> {
                requireSendingPossible();
                JobApplication app = create(request);
                return deliver(app.id, OutreachType.INITIAL, false);
            }
            default -> throw OutreachException.invalid("Unknown send mode: " + mode);
        }
    }

    /** Validates and stores a new application with its wording frozen. Sends nothing. */
    JobApplication create(Requests.Compose request) {
        Settings s = settings.get();
        Contact c = validContact(request.recruiterName(), request.recruiterEmail(), request.companyName(),
                request.jobTitle(), request.jobLink());
        EmailTemplate t = templates.resolve(request.templateId(), s.applicationTemplateId(), TemplateKind.APPLICATION);
        TemplateRenderer.Rendered r = requireClean(render(t, request.subject(), request.body(), c, s));
        ResumeFile resume = resumes.resolve(request.resumeId(), s.resumeId());

        synchronized (createLock) {
            refuseDuplicate(c.email, Boolean.TRUE.equals(request.allowDuplicate()));
            JobApplication a = newApplication(c);
            a.templateId = t.id();
            a.resumeId = resume.id();
            a.subject = r.subject();
            a.body = r.body();
            a.draftKind = OutreachType.INITIAL;
            a.draftSubject = r.subject();
            a.draftBody = r.body();
            a.details = "Saved, not sent yet";
            a.addEvent(clock.instant(), "CREATED", "Added");
            apps.add(a);
            return a.copy();
        }
    }

    /** Records an application the user sent some other way, so follow-ups can be tracked. */
    private JobApplication logAlreadySent(Requests.Compose request) {
        Settings s = settings.get();
        Contact c = validContact(request.recruiterName(), request.recruiterEmail(), request.companyName(),
                request.jobTitle(), request.jobLink());
        Instant now = clock.instant();
        Instant sentAt = request.sentAt() == null ? now : request.sentAt();
        if (sentAt.isAfter(now.plusSeconds(60)) || sentAt.isBefore(now.minus(Duration.ofDays(730)))) {
            throw OutreachException.invalid("Choose a sent date within the last two years.");
        }
        synchronized (createLock) {
            refuseDuplicate(c.email, Boolean.TRUE.equals(request.allowDuplicate()));
            JobApplication a = newApplication(c);
            a.status = OutreachStatus.SENT;
            a.createdAt = sentAt;
            a.firstSentAt = sentAt;
            a.lastSentAt = sentAt;
            a.followUpAt = s.rules().maxFollowUps() > 0
                    ? sentAt.plus(Duration.ofDays(s.rules().followUpDays())) : null;
            a.details = "Added by you as already sent";
            a.addEvent(now, "LOGGED", "Added as sent on " + day(sentAt));
            apps.add(a);
            return a.copy();
        }
    }

    private JobApplication newApplication(Contact c) {
        Instant now = clock.instant();
        JobApplication a = new JobApplication();
        a.id = UUID.randomUUID().toString();
        a.recruiterName = c.name;
        a.recruiterEmail = c.email;
        a.companyName = c.company;
        a.jobTitle = c.title;
        a.jobLink = c.link;
        a.createdAt = now;
        a.updatedAt = now;
        return a;
    }

    private void refuseDuplicate(String email, boolean allowed) {
        List<JobApplication> existing = apps.byEmail(email);
        if (existing.stream().anyMatch(a -> a.doNotContact)) {
            throw OutreachException.conflict("You marked " + email + " as do not contact.");
        }
        if (!allowed && !existing.isEmpty()) {
            JobApplication a = existing.get(0);
            throw new OutreachException(OutreachException.Kind.DUPLICATE,
                    "You already have " + email + " under " + a.companyName
                            + (a.lastSentAt == null ? "." : ", last emailed on " + day(a.lastSentAt) + "."));
        }
    }

    // ------------------------------------------------------------------ actions on existing applications

    /** Sends a saved, previewed or failed application. Re-sending a delivered one needs confirmation. */
    public Delivery send(String id, Requests.Send request) {
        JobApplication app = apps.require(id);
        requireIdle(app);
        requireContactAllowed(app);
        OutreachType action;
        if (app.firstSentAt == null) {
            action = app.status == OutreachStatus.FAILED ? OutreachType.RESEND : OutreachType.INITIAL;
        } else {
            if (request == null || !Boolean.TRUE.equals(request.confirmResend())) {
                throw OutreachException.conflict("They already received this. Confirm to send it again.");
            }
            action = OutreachType.RESEND;
        }
        if (request != null && request.scheduledAt() != null) {
            Instant at = validSchedule(request.scheduledAt());
            requireAccountIfLive();
            return new Delivery(scheduleExisting(id, action, at), Outcome.SKIPPED);
        }
        requireSendingPossible();
        return deliver(id, action, false);
    }

    /** Repeats whatever failed last: a failed follow-up retries the follow-up, not the application. */
    public Delivery retry(String id) {
        JobApplication app = apps.require(id);
        requireIdle(app);
        requireContactAllowed(app);
        if (app.status != OutreachStatus.FAILED) {
            throw OutreachException.conflict("Only a failed email can be retried.");
        }
        requireSendingPossible();
        return deliver(id, app.lastAction == OutreachType.FOLLOW_UP ? OutreachType.FOLLOW_UP : OutreachType.RESEND,
                false);
    }

    public Delivery followUp(String id, Requests.FollowUp request) {
        JobApplication app = apps.require(id);
        requireIdle(app);
        requireContactAllowed(app);
        Settings s = settings.get();
        if (app.firstSentAt == null) {
            throw OutreachException.conflict("Send the application first, then follow up.");
        }
        if (app.stage == PipelineStage.REJECTED || app.stage == PipelineStage.CLOSED) {
            throw OutreachException.conflict("This application is closed. Change its stage to follow up.");
        }
        if (app.followUpCount >= s.rules().maxFollowUps() && !Boolean.TRUE.equals(request.force())) {
            throw new OutreachException(OutreachException.Kind.LIMIT,
                    "You have already followed up " + app.followUpCount + " times. Confirm to send another.");
        }
        Instant at = request.scheduledAt() == null ? null : validSchedule(request.scheduledAt());
        if (at == null) {
            requireSendingPossible();
        } else {
            requireAccountIfLive();
        }
        freezeFollowUp(id, request.templateId(), request.subject(), request.body());
        return at == null
                ? deliver(id, OutreachType.FOLLOW_UP, false)
                : new Delivery(scheduleExisting(id, OutreachType.FOLLOW_UP, at), Outcome.SKIPPED);
    }

    private void freezeFollowUp(String id, String templateId, String subject, String body) {
        Settings s = settings.get();
        JobApplication app = apps.require(id);
        EmailTemplate t = templates.resolve(templateId, s.followUpTemplateId(), TemplateKind.FOLLOW_UP);
        TemplateRenderer.Rendered r = requireClean(render(t, subject, body, contactOf(app), s));
        apps.update(id, a -> {
            a.pendingTemplateId = t.id();
            a.draftKind = OutreachType.FOLLOW_UP;
            a.draftSubject = r.subject();
            a.draftBody = r.body();
        });
    }

    private JobApplication scheduleExisting(String id, OutreachType action, Instant at) {
        return apps.update(id, a -> {
            a.pendingAction = action;
            a.scheduledAt = at;
            a.queued = false;
            a.addEvent(clock.instant(), "SCHEDULED", label(action) + " scheduled for " + stamp(at));
        });
    }

    public JobApplication cancelSchedule(String id) {
        JobApplication app = apps.require(id);
        if (app.pendingAction == null) {
            throw OutreachException.conflict("Nothing is waiting to be sent.");
        }
        requireNotBusy(id);
        return apps.update(id, a -> {
            a.clearPending();
            a.addEvent(clock.instant(), "CANCELLED", "Scheduled send cancelled");
        });
    }

    public JobApplication setStage(String id, PipelineStage stage) {
        if (stage == null) {
            throw OutreachException.invalid("Choose a stage.");
        }
        Settings s = settings.get();
        return apps.update(id, a -> {
            if (a.stage == stage) {
                return;
            }
            a.stage = stage;
            a.addEvent(clock.instant(), "STAGE", "Moved to " + pretty(stage));
            if (stage != PipelineStage.APPLIED) {
                a.followUpAt = null;
                if (a.pendingAction == OutreachType.FOLLOW_UP) {
                    a.clearPending();
                    a.addEvent(clock.instant(), "CANCELLED", "Waiting follow-up cancelled");
                }
            } else if (a.lastSentAt != null && a.followUpCount < s.rules().maxFollowUps()) {
                Instant due = a.lastSentAt.plus(Duration.ofDays(s.rules().followUpDays()));
                a.followUpAt = due.isBefore(clock.instant()) ? clock.instant() : due;
            }
        });
    }

    public JobApplication snooze(String id, Integer days) {
        if (days == null || days < 1 || days > 90) {
            throw OutreachException.invalid("Snooze for 1 to 90 days.");
        }
        JobApplication app = apps.require(id);
        if (app.firstSentAt == null || app.stage != PipelineStage.APPLIED) {
            throw OutreachException.conflict("There is no follow-up to snooze.");
        }
        Instant next = clock.instant().plus(Duration.ofDays(days));
        return apps.update(id, a -> {
            a.followUpAt = next;
            a.addEvent(clock.instant(), "SNOOZED", "Follow-up moved to " + day(next));
        });
    }

    public JobApplication editDetails(String id, Requests.Details r) {
        JobApplication app = apps.require(id);
        Contact c = validContact(
                r.recruiterName() == null ? app.recruiterName : r.recruiterName(),
                r.recruiterEmail() == null ? app.recruiterEmail : r.recruiterEmail(),
                r.companyName() == null ? app.companyName : r.companyName(),
                r.jobTitle() == null ? app.jobTitle : r.jobTitle(),
                r.jobLink() == null ? app.jobLink : r.jobLink());
        boolean wordingChanges = !c.name.equals(app.recruiterName) || !c.company.equals(app.companyName)
                || !c.title.equals(app.jobTitle);
        boolean addressChanges = !c.email.equalsIgnoreCase(app.recruiterEmail);
        if ((wordingChanges || addressChanges) && (app.pendingAction != null || apps.isBusy(id))) {
            throw OutreachException.conflict("Cancel the waiting send before changing who it goes to.");
        }
        return apps.update(id, a -> {
            a.recruiterName = c.name;
            a.recruiterEmail = c.email;
            a.companyName = c.company;
            a.jobTitle = c.title;
            a.jobLink = c.link;
            if (r.notes() != null) {
                a.notes = Text.block(r.notes(), 4000);
            }
            if (r.doNotContact() != null) {
                a.doNotContact = r.doNotContact();
                if (a.doNotContact) {
                    a.followUpAt = null;
                    a.clearPending();
                }
            }
            if (wordingChanges) {
                // Frozen wording would still carry the old name, so build it again at the next send.
                a.clearDraft();
                a.initialBody = null;
            }
            if (addressChanges) {
                a.messageId = null;
            }
            a.updatedAt = clock.instant();
        });
    }

    public void delete(String id) {
        apps.remove(id);
    }

    // ------------------------------------------------------------------ batches and scheduling

    public boolean isDue(JobApplication a) {
        return a.firstSentAt != null
                && a.stage == PipelineStage.APPLIED
                && !a.doNotContact
                && a.status != OutreachStatus.FAILED
                && a.pendingAction == null
                && a.followUpAt != null
                && !a.followUpAt.isAfter(clock.instant())
                && a.followUpCount < settings.get().rules().maxFollowUps();
    }

    /** Freezes wording for each due follow-up and returns the jobs for the queue. */
    List<SendQueue.Job> prepareFollowUps(List<String> ids) {
        requireSendingPossible();
        List<SendQueue.Job> jobs = new ArrayList<>();
        for (String id : ids == null ? List.<String>of() : ids) {
            JobApplication app = apps.find(id).orElse(null);
            if (app == null || !isDue(app) || apps.isBusy(id)) {
                continue;
            }
            freezeFollowUp(id, null, null, null);
            apps.update(id, a -> {
                a.pendingAction = OutreachType.FOLLOW_UP;
                a.queued = true;
            });
            jobs.add(new SendQueue.Job(id, OutreachType.FOLLOW_UP));
        }
        return jobs;
    }

    SendQueue.Job markQueued(String id, OutreachType action) {
        apps.update(id, a -> {
            a.pendingAction = action;
            a.queued = true;
            a.scheduledAt = null;
        });
        return new SendQueue.Job(id, action);
    }

    /** Moves scheduled emails whose time has come into the queue. */
    List<SendQueue.Job> takeDueScheduled() {
        Instant now = clock.instant();
        List<SendQueue.Job> jobs = new ArrayList<>();
        for (JobApplication a : apps.all()) {
            if (a.pendingAction != null && a.scheduledAt != null && !a.scheduledAt.isAfter(now)) {
                jobs.add(markQueued(a.id, a.pendingAction));
            }
        }
        return jobs;
    }

    void markSending(String id) {
        apps.find(id).ifPresent(found -> apps.update(id, a -> a.sendingSince = clock.instant()));
    }

    void clearSending(String id) {
        apps.find(id).filter(a -> a.sendingSince != null)
                .ifPresent(found -> apps.update(id, a -> a.sendingSince = null));
    }

    /** Whether a scheduled email is due, or a stopped server left something half done. */
    boolean needsAttention(Set<String> waiting) {
        Instant now = clock.instant();
        return apps.all().stream().anyMatch(a -> a.sendingSince != null
                || (a.queued && !waiting.contains(a.id))
                || (a.pendingAction != null && a.scheduledAt != null && !a.scheduledAt.isAfter(now)));
    }

    /**
     * For servers that can stop at any moment; call only while nothing else is sending. An email
     * that was on its way is never sent again by itself, because it may well have arrived.
     *
     * @param waiting what the queue still holds
     * @return queued applications the queue has lost, to be put back
     */
    List<SendQueue.Job> recover(Set<String> waiting) {
        List<SendQueue.Job> lost = new ArrayList<>();
        for (JobApplication a : apps.all()) {
            if (a.sendingSince != null) {
                apps.update(a.id, x -> {
                    x.sendingSince = null;
                    if (x.pendingAction == null) {
                        return;
                    }
                    x.lastAction = x.pendingAction;
                    x.status = OutreachStatus.FAILED;
                    x.details = "Sending was interrupted. Check your Sent folder before you retry.";
                    x.clearPending();
                    x.addEvent(clock.instant(), "FAILED", x.details);
                });
            } else if (a.queued && a.pendingAction != null && !waiting.contains(a.id)) {
                lost.add(new SendQueue.Job(a.id, a.pendingAction));
            }
        }
        return lost;
    }

    void dequeue(String id, String reason) {
        apps.find(id).filter(a -> a.queued).ifPresent(found -> apps.update(id, a -> {
            a.clearPending();
            a.addEvent(clock.instant(), "CANCELLED", reason);
        }));
    }

    // ------------------------------------------------------------------ delivery

    private void requireAccountIfLive() {
        Settings s = settings.get();
        if (!s.dryRun() && !s.smtp().ready()) {
            throw OutreachException.invalid(
                    "Add your email address and app password in Settings, or switch to preview mode.");
        }
    }

    void requireSendingPossible() {
        requireAccountIfLive();
        Settings s = settings.get();
        if (s.dryRun()) {
            return;
        }
        if (ledger.countLast24h(clock.instant()) >= s.rules().dailyLimit()) {
            throw limitReached(s);
        }
    }

    private static OutreachException limitReached(Settings s) {
        return new OutreachException(OutreachException.Kind.LIMIT, "You have reached your limit of "
                + s.rules().dailyLimit() + " emails in 24 hours. It can be changed in Settings.");
    }

    /**
     * The single path by which an application email leaves. The claim guarantees
     * one application cannot be sent twice at the same moment.
     */
    Delivery deliver(String id, OutreachType action, boolean fromQueue) {
        if (!apps.claim(id)) {
            throw OutreachException.conflict("This email is already being sent.");
        }
        try {
            JobApplication app = apps.require(id);
            if (fromQueue && (!app.queued || app.pendingAction != action)) {
                return new Delivery(app, Outcome.SKIPPED);
            }
            if (app.doNotContact) {
                return new Delivery(failed(id, action, "Marked as do not contact."), Outcome.SKIPPED);
            }
            Settings s = settings.get();
            boolean followUp = action == OutreachType.FOLLOW_UP;
            boolean threaded = followUp && threads(app, s);

            String subject;
            String body;
            ResumeFile resume;
            try {
                OutreachType draftNeeded = followUp ? OutreachType.FOLLOW_UP : OutreachType.INITIAL;
                if (app.draftKind == draftNeeded && app.draftBody != null) {
                    subject = app.draftSubject;
                    body = app.draftBody;
                } else if (!followUp && app.initialBody != null) {
                    subject = app.initialSubject;
                    body = app.initialBody;
                } else {
                    EmailTemplate t = followUp
                            ? templates.resolve(app.pendingTemplateId, s.followUpTemplateId(), TemplateKind.FOLLOW_UP)
                            : templates.resolve(app.templateId, s.applicationTemplateId(), TemplateKind.APPLICATION);
                    TemplateRenderer.Rendered r = requireClean(render(t, null, null, contactOf(app), s));
                    subject = r.subject();
                    body = r.body();
                }
                if (threaded) {
                    subject = replySubject(app.initialSubject);
                }
                resume = resumes.resolve(app.resumeId, s.resumeId());
            } catch (OutreachException e) {
                return new Delivery(failed(id, action, e.getMessage()), Outcome.FAILED);
            }

            if (s.dryRun()) {
                return new Delivery(previewed(id, action, subject, body), Outcome.PREVIEW);
            }
            if (!s.smtp().ready()) {
                return new Delivery(failed(id, action, "Email account is not set up in Settings."), Outcome.FAILED);
            }
            Instant slot = ledger.tryReserve(s.rules().dailyLimit(), clock.instant());
            if (slot == null) {
                if (fromQueue) {
                    dequeue(id, "Not sent: daily limit reached");
                    return new Delivery(apps.require(id), Outcome.LIMIT);
                }
                throw limitReached(s);
            }
            try {
                String messageId = mail.send(s.smtp(), message(s, app.recruiterEmail, subject, body, resume,
                        threaded ? app.messageId : null));
                return new Delivery(sent(id, action, subject, body, messageId, s), Outcome.SENT);
            } catch (Exception e) {
                ledger.release(slot);
                return new Delivery(failed(id, action, MailErrors.describe(e, s.smtp())), Outcome.FAILED);
            }
        } finally {
            apps.release(id);
        }
    }

    private JobApplication sent(String id, OutreachType action, String subject, String body, String messageId,
                                Settings s) {
        Instant now = clock.instant();
        String message = action == OutreachType.FOLLOW_UP ? "Follow-up sent"
                : apps.require(id).firstSentAt == null ? "Email sent" : "Email sent again";
        JobApplication result = apps.update(id, a -> {
            if (a.firstSentAt == null) {
                a.firstSentAt = now;
                a.messageId = messageId;
                a.initialSubject = subject;
                a.initialBody = body;
            }
            a.status = OutreachStatus.SENT;
            a.lastAction = action;
            a.subject = subject;
            a.body = body;
            a.details = message;
            a.attempts++;
            a.lastSentAt = now;
            if (action == OutreachType.FOLLOW_UP) {
                a.followUpCount++;
            }
            a.followUpAt = a.stage == PipelineStage.APPLIED && a.followUpCount < s.rules().maxFollowUps()
                    ? now.plus(Duration.ofDays(s.rules().followUpDays())) : null;
            a.clearPending();
            a.clearDraft();
            a.addEvent(now, action == OutreachType.FOLLOW_UP ? "FOLLOW_UP" : "SENT", message, subject, body);
        });
        log.append(result.recruiterName, result.companyName, result.recruiterEmail, "SENT", message);
        return result;
    }

    private JobApplication failed(String id, OutreachType action, String reason) {
        JobApplication result = apps.update(id, a -> {
            a.status = OutreachStatus.FAILED;
            a.lastAction = action;
            a.details = reason;
            a.attempts++;
            a.clearPending();
            a.addEvent(clock.instant(), "FAILED", label(action) + " failed: " + reason);
        });
        log.append(result.recruiterName, result.companyName, result.recruiterEmail, "FAILED", reason);
        return result;
    }

    private JobApplication previewed(String id, OutreachType action, String subject, String body) {
        String message = label(action) + " previewed. Nothing was sent.";
        JobApplication result = apps.update(id, a -> {
            // A preview must not erase the fact that an earlier email really went out.
            if (a.firstSentAt == null) {
                a.status = OutreachStatus.DRY_RUN;
                a.lastAction = action;
                a.subject = subject;
                a.body = body;
            }
            a.details = message;
            a.clearPending();
            a.addEvent(clock.instant(), "PREVIEW", message, subject, body);
        });
        log.append(result.recruiterName, result.companyName, result.recruiterEmail, "DRY_RUN", message);
        return result;
    }

    /** Sends the composed email to the user's own inbox. Works in preview mode too. */
    public String sendTest(Requests.Compose request) {
        Settings s = settings.get();
        if (!s.smtp().ready()) {
            throw OutreachException.invalid("Add your email address and app password in Settings first.");
        }
        String self = Text.isEmail(s.smtp().username()) ? s.smtp().username() : s.profile().replyTo();
        if (!Text.isEmail(self)) {
            throw OutreachException.invalid("Set a reply-to address in Settings to receive the test.");
        }
        Contact typed = contact(request.recruiterName(), request.recruiterEmail(), request.companyName(),
                request.jobTitle(), request.jobLink());
        Contact c = new Contact(typed.name.isEmpty() ? "Priya Sharma" : typed.name, self,
                typed.company.isEmpty() ? "Example Company" : typed.company, typed.title, typed.link);
        EmailTemplate t = templates.resolve(request.templateId(), s.applicationTemplateId(), TemplateKind.APPLICATION);
        TemplateRenderer.Rendered r = requireClean(render(t, request.subject(), request.body(), c, s));
        ResumeFile resume = resumes.resolve(request.resumeId(), s.resumeId());
        Instant slot = ledger.tryReserve(s.rules().dailyLimit(), clock.instant());
        if (slot == null) {
            throw limitReached(s);
        }
        try {
            mail.send(s.smtp(), message(s, self, "[Test] " + r.subject(), r.body(), resume, null));
        } catch (Exception e) {
            ledger.release(slot);
            throw OutreachException.invalid(MailErrors.describe(e, s.smtp()));
        }
        return self;
    }

    public void testConnection() {
        Settings s = settings.get();
        if (!s.smtp().ready()) {
            throw OutreachException.invalid("Add the server, username and password first.");
        }
        try {
            mail.testConnection(s.smtp());
        } catch (Exception e) {
            throw OutreachException.invalid(MailErrors.describe(e, s.smtp()));
        }
    }

    private static MailGateway.Mail message(Settings s, String to, String subject, String body, ResumeFile resume,
                                            String inReplyTo) {
        Settings.Profile p = s.profile();
        String from = s.smtp().username();
        return new MailGateway.Mail(
                from,
                p.name(),
                to,
                Text.isBlank(p.replyTo()) ? null : p.replyTo(),
                p.bccSelf() && !to.equalsIgnoreCase(from) ? from : null,
                subject,
                body,
                resume.fileName(),
                resume.data(),
                inReplyTo);
    }

    TemplateRenderer.Rendered renderSample(String subject, String body) {
        Settings s = settings.get();
        Contact sample = new Contact("Priya Sharma", "priya@example.com", "Acme Technologies", "", "");
        EmailTemplate blank = new EmailTemplate("sample", "sample", TemplateKind.APPLICATION,
                subject == null ? "" : subject, body == null ? "" : body);
        return render(blank, null, null, sample, s);
    }

    // ------------------------------------------------------------------ helpers

    private TemplateRenderer.Rendered render(EmailTemplate t, String subject, String body, Contact c, Settings s) {
        Settings.Profile p = s.profile();
        Map<String, String> values = new HashMap<>();
        values.put("recruiterName", c.name);
        values.put("firstName", c.name.startsWith("[") || c.name.isEmpty() ? c.name : c.name.split(" ")[0]);
        values.put("company", c.company);
        values.put("role", c.title);
        values.put("senderName", p.name());
        values.put("senderTitle", p.title());
        values.put("phone", p.phone());
        values.put("linkedin", p.linkedin());
        values.put("github", p.github());
        values.put("portfolio", p.portfolio());
        values.put("email", s.smtp().username());
        return renderer.render(
                Text.isBlank(subject) ? t.subject() : subject,
                Text.isBlank(body) ? t.body() : body,
                values);
    }

    private static TemplateRenderer.Rendered requireClean(TemplateRenderer.Rendered r) {
        if (!r.problems().isEmpty()) {
            throw OutreachException.invalid(String.join(" ", r.problems()));
        }
        return r;
    }

    private static Contact contact(String name, String email, String company, String title, String link) {
        return new Contact(Text.line(name), Text.line(email), Text.line(company), Text.line(title), Text.line(link));
    }

    private static Contact contactOf(JobApplication a) {
        return new Contact(a.recruiterName, a.recruiterEmail, a.companyName, a.jobTitle, a.jobLink);
    }

    private static Contact validContact(String name, String email, String company, String title, String link) {
        Contact c = contact(name, email, company, title, link);
        if (c.name.isEmpty() || c.name.length() > 100) {
            throw OutreachException.invalid("Enter the recruiter's name (up to 100 characters).");
        }
        if (!Text.isEmail(c.email)) {
            throw OutreachException.invalid("Enter a valid recruiter email address.");
        }
        if (c.company.isEmpty() || c.company.length() > 100) {
            throw OutreachException.invalid("Enter the company name (up to 100 characters).");
        }
        if (c.title.length() > 120) {
            throw OutreachException.invalid("Keep the role under 120 characters.");
        }
        if (!c.link.isEmpty() && (c.link.length() > 500 || !c.link.matches("(?i)https?://.+"))) {
            throw OutreachException.invalid("The job link should start with http:// or https://.");
        }
        return c;
    }

    private Instant validSchedule(Instant at) {
        Instant now = clock.instant();
        if (at == null || at.isBefore(now.minusSeconds(60))) {
            throw OutreachException.invalid("Choose a time in the future.");
        }
        if (at.isAfter(now.plus(MAX_SCHEDULE_AHEAD))) {
            throw OutreachException.invalid("Schedule within the next 90 days.");
        }
        return at;
    }

    private void requireNotBusy(String id) {
        if (apps.isBusy(id)) {
            throw OutreachException.conflict("This email is being sent right now.");
        }
    }

    private void requireIdle(JobApplication app) {
        requireNotBusy(app.id);
        if (app.pendingAction != null) {
            throw OutreachException.conflict("An email to this recruiter is already waiting. Cancel it first.");
        }
    }

    private static void requireContactAllowed(JobApplication app) {
        if (app.doNotContact) {
            throw OutreachException.conflict("You marked this recruiter as do not contact.");
        }
    }

    private static boolean threads(JobApplication app, Settings s) {
        return s.rules().threadFollowUps() && app.messageId != null && app.initialSubject != null;
    }

    private static String replySubject(String original) {
        return original.regionMatches(true, 0, "Re:", 0, 3) ? original : "Re: " + original;
    }

    private static Prior prior(JobApplication a) {
        return new Prior(a.id, a.recruiterName, a.companyName, a.lastSentAt, a.doNotContact);
    }

    static String label(OutreachType action) {
        return switch (action) {
            case INITIAL -> "Application";
            case RESEND -> "Resend";
            case FOLLOW_UP -> "Follow-up";
        };
    }

    private static String pretty(PipelineStage stage) {
        String n = stage.name();
        return n.charAt(0) + n.substring(1).toLowerCase(Locale.ROOT);
    }

    private String day(Instant at) {
        return at == null ? "an earlier date"
                : DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(at.atZone(zone()));
    }

    private String stamp(Instant at) {
        return DateTimeFormatter.ofPattern("d MMM, HH:mm z", Locale.ENGLISH).format(at.atZone(zone()));
    }

    /** Set APP_TIMEZONE on hosted servers, which usually run on UTC. */
    private ZoneId zone() {
        return clock.getZone();
    }
}
