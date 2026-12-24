package com.faisal.outreach.core;

import java.time.Instant;
import java.util.List;

/** Request bodies accepted by the API. Boxed types so that omitted fields stay null. */
public final class Requests {

    private Requests() {
    }

    /** {@code mode} is one of send (default), schedule, draft or logged. */
    public record Compose(
            String recruiterName,
            String recruiterEmail,
            String companyName,
            String jobTitle,
            String jobLink,
            String templateId,
            String resumeId,
            String subject,
            String body,
            String mode,
            Instant scheduledAt,
            Instant sentAt,
            Boolean allowDuplicate) {
    }

    public record FollowUp(String templateId, String subject, String body, Instant scheduledAt, Boolean force) {
    }

    public record Send(Boolean confirmResend, Instant scheduledAt) {
    }

    public record Stage(PipelineStage stage) {
    }

    public record Snooze(Integer days) {
    }

    public record Details(
            String recruiterName,
            String recruiterEmail,
            String companyName,
            String jobTitle,
            String jobLink,
            String notes,
            Boolean doNotContact) {
    }

    public record BulkRow(String recruiterName, String recruiterEmail, String companyName, String jobTitle) {
    }

    public record Bulk(List<BulkRow> rows, String templateId, String resumeId, Boolean includeDuplicates) {
    }

    public record Ids(List<String> ids) {
    }

    public record Template(String name, TemplateKind kind, String subject, String body) {
    }

    public record Smtp(
            String host,
            Integer port,
            Settings.Security security,
            Boolean auth,
            String username,
            String password) {
    }

    public record Profile(
            String name,
            String title,
            String phone,
            String linkedin,
            String github,
            String portfolio,
            String replyTo,
            Boolean bccSelf) {
    }

    public record Rules(
            Integer followUpDays,
            Integer maxFollowUps,
            Integer dailyLimit,
            Integer pauseSeconds,
            Boolean threadFollowUps) {
    }

    public record SettingsChange(
            Boolean dryRun,
            Smtp smtp,
            Profile profile,
            Rules rules,
            String applicationTemplateId,
            String followUpTemplateId,
            String resumeId) {
    }

    public record Register(String name, String email, String password, String code) {
    }

    public record Login(String email, String password) {
    }

    public record PasswordChange(String current, String next) {
    }

    public record DeleteAccount(String password) {
    }

    /** Null fields are left unchanged; an empty apiKey removes the key. */
    public record AiChange(String provider, String apiKey, String model, String about) {
        @Override
        public String toString() {
            return "AiChange[provider=" + provider + ", model=" + model + "]";
        }
    }

    /** {@code role} is "user" or "assistant". */
    public record Turn(String role, String text) {
    }

    public record Chat(List<Turn> messages, Boolean includeApplications) {
    }

    public record AiWrite(
            Boolean followUp,
            String recruiterName,
            String companyName,
            String jobTitle,
            String jobDescription,
            String subject,
            String body,
            String instruction) {
    }
}
