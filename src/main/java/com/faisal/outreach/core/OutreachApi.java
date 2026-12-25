package com.faisal.outreach.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** The operations behind the web API, with the views it returns. */
public final class OutreachApi {

    private static final int MAX_BULK_ROWS = 200;

    public record SmtpView(String host, int port, Settings.Security security, boolean auth, String username,
                           boolean passwordSet) {
    }

    public record SettingsView(SmtpView smtp, Settings.Profile profile, Settings.Rules rules,
                               String applicationTemplateId, String followUpTemplateId, String resumeId) {
    }

    public record ResumeView(String id, String fileName, int size, Instant uploadedAt, boolean preferred) {
    }

    public record ApplicationView(JobApplication application, boolean due, boolean busy) {
    }

    public record SendMark(Instant at, boolean followUp) {
    }

    public record State(
            String instanceId,
            String account,
            long revision,
            boolean dryRun,
            boolean smtpReady,
            SettingsView settings,
            List<EmailTemplate> templates,
            List<ResumeView> resumes,
            List<ApplicationView> applications,
            List<SendMark> activity,
            SendQueue.Status queue,
            int sentLast24h,
            Instant serverTime,
            boolean persistent) {
    }

    /** @param work true when the browser should ask for the next queued email to be sent */
    public record Pulse(String instanceId, String account, long revision, int due, SendQueue.Status queue,
                        boolean work) {
    }

    public record ActionResult(ApplicationView application, OutreachService.Outcome outcome) {
    }

    public record RowCheck(int row, String recruiterName, String recruiterEmail, String companyName,
                           String jobTitle, String status, String message) {
    }

    public record BulkCheck(List<RowCheck> rows, int ready, int duplicates, int invalid) {
    }

    /** Same shape the original REST endpoint returned. */
    public record LegacyResult(String recruiterName, String companyName, String recruiterEmail,
                               OutreachStatus status, String details, String subject, String body) {
    }

    private String instanceId;
    private final Revision revision;
    private final ApplicationStore apps;
    private final TemplateStore templates;
    private final ResumeStore resumes;
    private final SettingsStore settings;
    private final SendLedger ledger;
    private final OutreachService service;
    private final SendQueue queue;
    private final BackupService backups;
    private final Clock clock;
    private final String account;
    private final Consumer<Settings.Smtp> smtpPolicy;

    OutreachApi(String instanceId, Revision revision, ApplicationStore apps, TemplateStore templates,
                ResumeStore resumes, SettingsStore settings, SendLedger ledger, OutreachService service,
                SendQueue queue, BackupService backups, Clock clock, String account,
                Consumer<Settings.Smtp> smtpPolicy) {
        this.instanceId = instanceId;
        this.revision = revision;
        this.apps = apps;
        this.templates = templates;
        this.resumes = resumes;
        this.settings = settings;
        this.ledger = ledger;
        this.service = service;
        this.queue = queue;
        this.backups = backups;
        this.clock = clock;
        this.account = account;
        this.smtpPolicy = smtpPolicy;
    }

    void instanceId(String shared) {
        this.instanceId = shared;
    }

    // ------------------------------------------------------------------ reading

    public State state() {
        long seen = revision.get();
        Settings s = settings.get();
        List<ApplicationView> views = new ArrayList<>();
        List<SendMark> activity = new ArrayList<>();
        Instant cutoff = clock.instant().minus(Duration.ofDays(15));
        for (JobApplication a : apps.all()) {
            a.events.stream()
                    .filter(e -> e.at().isAfter(cutoff)
                            && (e.type().equals("SENT") || e.type().equals("FOLLOW_UP")))
                    .forEach(e -> activity.add(new SendMark(e.at(), e.type().equals("FOLLOW_UP"))));
            // Applications recorded as sent elsewhere count on the day they were sent.
            if (a.firstSentAt != null && a.firstSentAt.isAfter(cutoff)
                    && a.events.stream().anyMatch(e -> e.type().equals("LOGGED"))) {
                activity.add(new SendMark(a.firstSentAt, false));
            }
            ApplicationView view = view(a);
            // Lists do not need message bodies or history.
            a.events = new ArrayList<>();
            a.body = null;
            a.initialBody = null;
            a.draftBody = null;
            views.add(view);
        }
        return new State(instanceId, account, seen, s.dryRun(), s.smtp().ready(), settingsView(), templates.all(),
                resumeViews(), views, activity, queue.status(), ledger.countLast24h(clock.instant()),
                clock.instant(), queue.isManual());
    }

    public Pulse pulse() {
        int due = (int) apps.all().stream().filter(service::isDue).count();
        boolean work = queue.isManual() && (queue.waitMillis(clock.instant()) == 0
                || service.needsAttention(queue.ids()));
        return new Pulse(instanceId, account, revision.get(), due, queue.status(), work);
    }

    public ApplicationView application(String id) {
        return view(apps.require(id));
    }

    private ApplicationView view(JobApplication a) {
        return new ApplicationView(a, service.isDue(a), apps.isBusy(a.id));
    }

    // ------------------------------------------------------------------ composing and actions

    public OutreachService.Composed preview(Requests.Compose r) {
        return service.preview(r);
    }

    public OutreachService.Composed previewFollowUp(String id, Requests.FollowUp r) {
        return service.previewFollowUp(id, r);
    }

    public ActionResult submit(Requests.Compose r) {
        return result(service.submit(r));
    }

    public ActionResult followUp(String id, Requests.FollowUp r) {
        return result(service.followUp(id, r));
    }

    public ActionResult send(String id, Requests.Send r) {
        return result(service.send(id, r));
    }

    public ActionResult retry(String id) {
        return result(service.retry(id));
    }

    public ApplicationView cancelSchedule(String id) {
        return view(service.cancelSchedule(id));
    }

    public ApplicationView stage(String id, Requests.Stage r) {
        return view(service.setStage(id, r.stage()));
    }

    public ApplicationView snooze(String id, Requests.Snooze r) {
        return view(service.snooze(id, r.days()));
    }

    public ApplicationView details(String id, Requests.Details r) {
        return view(service.editDetails(id, r));
    }

    public void delete(String id) {
        service.delete(id);
    }

    public String sendTest(Requests.Compose r) {
        return service.sendTest(r);
    }

    private ActionResult result(OutreachService.Delivery d) {
        return new ActionResult(view(d.application()), d.outcome());
    }

    // ------------------------------------------------------------------ batches

    public SendQueue.Status sendDueFollowUps(Requests.Ids r) {
        queue.enqueue(service.prepareFollowUps(r.ids()));
        return queue.status();
    }

    public BulkCheck bulkCheck(Requests.Bulk r) {
        List<Requests.BulkRow> rows = r.rows() == null ? List.of() : r.rows();
        if (rows.isEmpty()) {
            throw OutreachException.invalid("Add at least one recruiter.");
        }
        if (rows.size() > MAX_BULK_ROWS) {
            throw OutreachException.invalid("Send at most " + MAX_BULK_ROWS + " at a time.");
        }
        List<RowCheck> checks = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int ready = 0;
        int duplicates = 0;
        int invalid = 0;
        for (int i = 0; i < rows.size(); i++) {
            Requests.BulkRow row = rows.get(i);
            String name = Text.line(row.recruiterName());
            String email = Text.line(row.recruiterEmail());
            String company = Text.line(row.companyName());
            String title = Text.line(row.jobTitle());
            String status = "ready";
            String message = "";
            if (name.isEmpty() || company.isEmpty() || !Text.isEmail(email)
                    || name.length() > 100 || company.length() > 100 || title.length() > 120) {
                status = "invalid";
                message = !Text.isEmail(email) ? "Check the email address"
                        : name.isEmpty() ? "Name is missing"
                        : company.isEmpty() ? "Company is missing" : "A value is too long";
                invalid++;
            } else if (!seen.add(email.toLowerCase(Locale.ROOT))) {
                status = "invalid";
                message = "Listed twice";
                invalid++;
            } else {
                List<JobApplication> prior = apps.byEmail(email);
                if (prior.stream().anyMatch(a -> a.doNotContact)) {
                    status = "invalid";
                    message = "Marked do not contact";
                    invalid++;
                } else if (!prior.isEmpty()) {
                    status = "duplicate";
                    message = "Already in your applications";
                    duplicates++;
                } else {
                    ready++;
                }
            }
            checks.add(new RowCheck(i + 1, name, email, company, title, status, message));
        }
        return new BulkCheck(checks, ready, duplicates, invalid);
    }

    public SendQueue.Status bulkStart(Requests.Bulk r) {
        BulkCheck check = bulkCheck(r);
        service.requireSendingPossible();
        boolean includeDuplicates = Boolean.TRUE.equals(r.includeDuplicates());
        List<SendQueue.Job> jobs = new ArrayList<>();
        OutreachException firstProblem = null;
        for (RowCheck row : check.rows()) {
            if (!(row.status().equals("ready") || (includeDuplicates && row.status().equals("duplicate")))) {
                continue;
            }
            try {
                JobApplication a = service.create(new Requests.Compose(row.recruiterName(), row.recruiterEmail(),
                        row.companyName(), row.jobTitle(), "", r.templateId(), r.resumeId(), null, null,
                        "send", null, null, includeDuplicates));
                jobs.add(service.markQueued(a.id, OutreachType.INITIAL));
            } catch (OutreachException e) {
                firstProblem = e;
            }
        }
        if (jobs.isEmpty()) {
            throw firstProblem != null ? firstProblem : OutreachException.invalid("Nothing is ready to send.");
        }
        queue.enqueue(jobs);
        return queue.status();
    }

    public SendQueue.Status cancelQueue() {
        queue.cancel();
        return queue.status();
    }

    // ------------------------------------------------------------------ templates

    public EmailTemplate createTemplate(Requests.Template r) {
        return templates.create(r.name(), r.kind(), r.subject(), r.body());
    }

    public EmailTemplate updateTemplate(String id, Requests.Template r) {
        return templates.update(id, r.name(), r.subject(), r.body());
    }

    public void deleteTemplate(String id) {
        templates.delete(id);
    }

    public TemplateRenderer.Rendered previewTemplate(Requests.Template r) {
        return service.renderSample(r.subject(), r.body());
    }

    // ------------------------------------------------------------------ resumes

    public List<ResumeView> resumeViews() {
        String preferred = settings.get().resumeId();
        return resumes.all().stream()
                .map(f -> new ResumeView(f.id(), f.fileName(), f.data().length, f.uploadedAt(),
                        f.id().equals(preferred)))
                .toList();
    }

    public ResumeFile resume(String id) {
        return resumes.require(id);
    }

    public List<ResumeView> uploadResume(String fileName, byte[] data) {
        ResumeFile file = resumes.add(fileName, data);
        if (!resumes.contains(settings.get().resumeId())) {
            settings.update(s -> s.withDefaults(s.applicationTemplateId(), s.followUpTemplateId(), file.id()));
        }
        return resumeViews();
    }

    public List<ResumeView> deleteResume(String id) {
        resumes.delete(id);
        if (id.equals(settings.get().resumeId())) {
            String next = resumes.all().stream().map(ResumeFile::id).findFirst().orElse(null);
            settings.update(s -> s.withDefaults(s.applicationTemplateId(), s.followUpTemplateId(), next));
        }
        return resumeViews();
    }

    // ------------------------------------------------------------------ settings

    public SettingsView settingsView() {
        Settings s = settings.get();
        Settings.Smtp m = s.smtp();
        return new SettingsView(
                new SmtpView(m.host(), m.port(), m.security(), m.auth(), m.username(), !Text.isBlank(m.password())),
                s.profile(), s.rules(), s.applicationTemplateId(), s.followUpTemplateId(), s.resumeId());
    }

    public SettingsView updateSettings(Requests.SettingsChange change) {
        settings.update(s -> {
            Settings next = s;
            if (change.dryRun() != null) {
                next = next.withDryRun(change.dryRun());
            }
            if (change.smtp() != null) {
                Settings.Smtp merged = mergeSmtp(next.smtp(), change.smtp());
                smtpPolicy.accept(merged);
                next = next.withSmtp(merged);
            }
            if (change.profile() != null) {
                next = next.withProfile(mergeProfile(next.profile(), change.profile()));
            }
            if (change.rules() != null) {
                next = next.withRules(mergeRules(next.rules(), change.rules()));
            }
            String application = next.applicationTemplateId();
            String followUp = next.followUpTemplateId();
            String resume = next.resumeId();
            if (change.applicationTemplateId() != null) {
                application = requireTemplate(change.applicationTemplateId(), TemplateKind.APPLICATION);
            }
            if (change.followUpTemplateId() != null) {
                followUp = requireTemplate(change.followUpTemplateId(), TemplateKind.FOLLOW_UP);
            }
            if (change.resumeId() != null) {
                resume = resumes.require(change.resumeId()).id();
            }
            return next.withDefaults(application, followUp, resume);
        });
        return settingsView();
    }

    private String requireTemplate(String id, TemplateKind kind) {
        if (templates.all().stream().noneMatch(t -> t.id().equals(id) && t.kind() == kind)) {
            throw OutreachException.notFound("That template no longer exists.");
        }
        return id;
    }

    static Settings.Smtp mergeSmtp(Settings.Smtp old, Requests.Smtp r) {
        String host = r.host() == null ? old.host() : Text.line(r.host()).toLowerCase(Locale.ROOT);
        int port = r.port() == null ? old.port() : r.port();
        Settings.Security security = r.security() == null ? old.security() : r.security();
        boolean auth = r.auth() == null ? old.auth() : r.auth();
        String username = r.username() == null ? old.username() : Text.line(r.username());
        if (host.isEmpty() || !host.matches("[a-z0-9.\\-:\\[\\]]+")) {
            throw OutreachException.invalid("Enter the mail server name, for example smtp.gmail.com.");
        }
        if (port < 1 || port > 65535) {
            throw OutreachException.invalid("The port must be between 1 and 65535.");
        }
        boolean sameAccount = host.equalsIgnoreCase(old.host()) && port == old.port()
                && security == old.security() && username.equalsIgnoreCase(old.username());
        boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1");
        if (security == Settings.Security.NONE && !loopback && !sameAccount) {
            throw OutreachException.invalid("Unencrypted mail is only allowed to a server on this computer.");
        }
        String password;
        if (!Text.isBlank(r.password())) {
            // Google shows app passwords in groups of four; the spaces are not part of it.
            password = host.endsWith("gmail.com") ? r.password().replaceAll("\\s", "") : r.password();
        } else {
            // A saved password is never carried over to a different server or account.
            password = sameAccount ? old.password() : "";
        }
        return new Settings.Smtp(host, port, security, auth, username, password);
    }

    private static Settings.Profile mergeProfile(Settings.Profile old, Requests.Profile r) {
        String name = pick(r.name(), old.name());
        String replyTo = pick(r.replyTo(), old.replyTo());
        if (name.isEmpty()) {
            throw OutreachException.invalid("Your name is required.");
        }
        if (!replyTo.isEmpty() && !Text.isEmail(replyTo)) {
            throw OutreachException.invalid("The reply-to address is not a valid email.");
        }
        return new Settings.Profile(name, pick(r.title(), old.title()), pick(r.phone(), old.phone()),
                pick(r.linkedin(), old.linkedin()), pick(r.github(), old.github()),
                pick(r.portfolio(), old.portfolio()), replyTo,
                r.bccSelf() == null ? old.bccSelf() : r.bccSelf());
    }

    private static String pick(String value, String old) {
        String result = value == null ? Text.line(old) : Text.line(value);
        if (result.length() > 200) {
            throw OutreachException.invalid("Keep each profile field under 200 characters.");
        }
        return result;
    }

    private static Settings.Rules mergeRules(Settings.Rules old, Requests.Rules r) {
        return new Settings.Rules(
                within(r.followUpDays(), old.followUpDays(), 1, 60, "Days before a follow-up"),
                within(r.maxFollowUps(), old.maxFollowUps(), 0, 5, "Follow-ups per application"),
                within(r.dailyLimit(), old.dailyLimit(), 1, 500, "Daily limit"),
                within(r.pauseSeconds(), old.pauseSeconds(), 2, 600, "Pause between bulk sends"),
                r.threadFollowUps() == null ? old.threadFollowUps() : r.threadFollowUps());
    }

    private static int within(Integer value, int old, int min, int max, String label) {
        if (value == null) {
            return old;
        }
        if (value < min || value > max) {
            throw OutreachException.invalid(label + " must be between " + min + " and " + max + ".");
        }
        return value;
    }

    public void testConnection() {
        service.testConnection();
    }

    // ------------------------------------------------------------------ backup and export

    public BackupService.Data backup(boolean includeResumes) {
        return backups.export(includeResumes, instanceId, revision.get());
    }

    public BackupService.Report restore(BackupService.Data data) {
        BackupService.Report report = backups.restore(data);
        BackupService.Config c = data.settings();
        if (c == null) {
            return report;
        }
        List<String> notes = new ArrayList<>(report.notes());
        Requests.Profile profile = c.profile() == null ? null : new Requests.Profile(c.profile().name(),
                c.profile().title(), c.profile().phone(), c.profile().linkedin(), c.profile().github(),
                c.profile().portfolio(), c.profile().replyTo(), c.profile().bccSelf());
        Requests.Rules rules = c.rules() == null ? null : new Requests.Rules(c.rules().followUpDays(),
                c.rules().maxFollowUps(), c.rules().dailyLimit(), c.rules().pauseSeconds(),
                c.rules().threadFollowUps());
        Requests.Smtp smtp = c.smtp() == null ? null : new Requests.Smtp(c.smtp().host(), c.smtp().port(),
                c.smtp().security(), c.smtp().auth(), c.smtp().username(), null);
        try {
            updateSettings(new Requests.SettingsChange(null, smtp, profile, rules, null, null, null));
        } catch (OutreachException e) {
            notes.add("Some settings were not restored: " + e.getMessage());
        }
        for (Requests.SettingsChange one : List.of(
                new Requests.SettingsChange(null, null, null, null, c.applicationTemplateId(), null, null),
                new Requests.SettingsChange(null, null, null, null, null, c.followUpTemplateId(), null),
                new Requests.SettingsChange(null, null, null, null, null, null, c.resumeId()))) {
            try {
                updateSettings(one);
            } catch (OutreachException ignored) {
                // The default it referred to is not in the backup; the current one stays.
            }
        }
        if (!settings.get().smtp().ready()) {
            notes.add("Enter your app password again in Settings. It is never stored in a backup.");
        }
        return new BackupService.Report(report.applications(), report.templates(), report.resumes(), notes);
    }

    public String exportCsv() {
        StringBuilder out = new StringBuilder(
                "company,recruiter,email,role,stage,status,first_sent,last_sent,follow_ups,next_follow_up,notes\r\n");
        for (JobApplication a : apps.all()) {
            out.append(String.join(",",
                    Csv.cell(a.companyName), Csv.cell(a.recruiterName), Csv.cell(a.recruiterEmail),
                    Csv.cell(a.jobTitle), Csv.cell(a.stage.name()), Csv.cell(a.status.name()),
                    Csv.cell(text(a.firstSentAt)), Csv.cell(text(a.lastSentAt)),
                    Csv.cell(String.valueOf(a.followUpCount)), Csv.cell(text(a.followUpAt)),
                    Csv.cell(a.notes))).append("\r\n");
        }
        return out.toString();
    }

    private static String text(Instant at) {
        return at == null ? "" : at.toString();
    }

    // ------------------------------------------------------------------ original REST endpoint

    public LegacyResult legacySend(String recruiterName, String recruiterEmail, String companyName) {
        try {
            JobApplication a = service.submit(new Requests.Compose(recruiterName, recruiterEmail, companyName,
                    "", "", null, null, null, null, "send", null, null, true)).application();
            boolean previewed = settings.get().dryRun();
            return new LegacyResult(a.recruiterName, a.companyName, a.recruiterEmail,
                    previewed ? OutreachStatus.DRY_RUN : a.status, a.details, a.subject, a.body);
        } catch (OutreachException e) {
            return new LegacyResult(recruiterName, companyName, recruiterEmail, OutreachStatus.FAILED,
                    e.getMessage(), null, null);
        }
    }
}
