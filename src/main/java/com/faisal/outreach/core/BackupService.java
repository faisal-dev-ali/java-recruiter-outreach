package com.faisal.outreach.core;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Carries the in-memory data across a restart. The SMTP password is never
 * exported, and a restore never sends anything or switches on live mode.
 */
public final class BackupService {

    public record Data(
            Integer version,
            Instant exportedAt,
            String instanceId,
            Long revision,
            List<JobApplication> applications,
            List<EmailTemplate> templates,
            Config settings,
            List<Resume> resumes,
            List<Instant> sends) {
    }

    public record Config(
            Settings.Profile profile,
            Settings.Rules rules,
            Requests.Smtp smtp,
            String applicationTemplateId,
            String followUpTemplateId,
            String resumeId) {
    }

    public record Resume(String id, String fileName, Instant uploadedAt, String data) {
    }

    public record Report(int applications, int templates, int resumes, List<String> notes) {
    }

    private final ApplicationStore apps;
    private final TemplateStore templates;
    private final ResumeStore resumes;
    private final SettingsStore settings;
    private final SendLedger ledger;
    private final Clock clock;

    BackupService(ApplicationStore apps, TemplateStore templates, ResumeStore resumes, SettingsStore settings,
                  SendLedger ledger, Clock clock) {
        this.apps = apps;
        this.templates = templates;
        this.resumes = resumes;
        this.settings = settings;
        this.ledger = ledger;
        this.clock = clock;
    }

    Data export(boolean includeResumes, String instanceId, long revision) {
        Settings s = settings.get();
        Settings.Smtp smtp = s.smtp();
        List<Resume> files = new ArrayList<>();
        if (includeResumes) {
            resumes.all().stream()
                    .filter(r -> !ResumeStore.BUNDLED.equals(r.id()))
                    .forEach(r -> files.add(new Resume(r.id(), r.fileName(), r.uploadedAt(),
                            Base64.getEncoder().encodeToString(r.data()))));
        }
        return new Data(1, clock.instant(), instanceId, revision, apps.all(), templates.all(),
                new Config(s.profile(), s.rules(),
                        new Requests.Smtp(smtp.host(), smtp.port(), smtp.security(), smtp.auth(), smtp.username(), null),
                        s.applicationTemplateId(), s.followUpTemplateId(), s.resumeId()),
                files, ledger.snapshot());
    }

    /** Merges a backup into what is here. Newer entries win; nothing is deleted. */
    Report restore(Data data) {
        if (data == null || data.version() == null || data.version() != 1) {
            throw OutreachException.invalid("That is not a backup file from this app.");
        }
        List<String> notes = new ArrayList<>();
        int resumeCount = 0;
        for (Resume r : orEmpty(data.resumes())) {
            try {
                resumes.restore(new ResumeFile(r.id(), r.fileName(), r.uploadedAt(),
                        Base64.getDecoder().decode(r.data())));
                resumeCount++;
            } catch (RuntimeException e) {
                notes.add("Skipped a resume: " + e.getMessage());
            }
        }
        int templateCount = 0;
        for (EmailTemplate t : orEmpty(data.templates())) {
            try {
                templates.restore(t);
                templateCount++;
            } catch (OutreachException e) {
                notes.add("Skipped a template: " + e.getMessage());
            }
        }

        int applicationCount = 0;
        int waiting = 0;
        int invalid = 0;
        boolean missingResume = false;
        for (JobApplication source : orEmpty(data.applications())) {
            if (source == null || Text.isBlank(source.id) || !Text.isEmail(source.recruiterEmail)
                    || Text.isBlank(source.companyName) || Text.isBlank(source.recruiterName)) {
                invalid++;
                continue;
            }
            JobApplication a = sanitised(source);
            JobApplication current = apps.find(a.id).orElse(null);
            if (current != null && !current.updatedAt.isBefore(a.updatedAt)) {
                continue;
            }
            if (apps.isBusy(a.id)) {
                continue;
            }
            a.sendingSince = null;
            if (a.pendingAction != null) {
                waiting++;
                a.clearPending();
                a.addEvent(clock.instant(), "CANCELLED", "Not restarted after restore");
            }
            if (a.resumeId != null && !resumes.contains(a.resumeId)) {
                missingResume = true;
            }
            try {
                apps.add(a);
            } catch (OutreachException e) {
                notes.add(e.getMessage() + " The rest were not restored.");
                break;
            }
            applicationCount++;
        }
        ledger.merge(data.sends());
        if (waiting > 0) {
            notes.add(waiting + " email(s) that were waiting to send were not restarted. Review and send them yourself.");
        }
        if (invalid > 0) {
            notes.add(invalid + " entr(ies) were incomplete and skipped.");
        }
        if (missingResume) {
            notes.add("Some applications used an uploaded resume that is not in this backup. Upload it again, "
                    + "or the default resume will be used.");
        }
        return new Report(applicationCount, templateCount, resumeCount, notes);
    }

    private JobApplication sanitised(JobApplication source) {
        JobApplication a = source.copy();
        a.recruiterName = Text.line(a.recruiterName);
        a.recruiterEmail = Text.line(a.recruiterEmail);
        a.companyName = Text.line(a.companyName);
        a.jobTitle = Text.line(a.jobTitle);
        a.jobLink = Text.line(a.jobLink);
        if (!a.jobLink.matches("(?i)https?://.+")) {
            a.jobLink = "";
        }
        a.notes = Text.block(a.notes, 4000);
        if (a.details == null) {
            a.details = "";
        }
        if (a.stage == null) {
            a.stage = PipelineStage.APPLIED;
        }
        if (a.status == null) {
            a.status = OutreachStatus.PENDING;
        }
        if (a.lastAction == null) {
            a.lastAction = OutreachType.INITIAL;
        }
        if (a.createdAt == null) {
            a.createdAt = clock.instant();
        }
        if (a.updatedAt == null) {
            a.updatedAt = a.createdAt;
        }
        a.events.removeIf(e -> e == null || e.at() == null);
        return a;
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
