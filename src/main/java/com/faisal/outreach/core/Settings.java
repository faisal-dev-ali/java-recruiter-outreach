package com.faisal.outreach.core;

/** Everything that can be changed while the service is running. */
public record Settings(
        boolean dryRun,
        Smtp smtp,
        Profile profile,
        Rules rules,
        String applicationTemplateId,
        String followUpTemplateId,
        String resumeId) {

    public enum Security { STARTTLS, SSL, NONE }

    public record Smtp(String host, int port, Security security, boolean auth, String username, String password) {

        public boolean ready() {
            return !Text.isBlank(host) && !Text.isBlank(username) && (!auth || !Text.isBlank(password));
        }

        /** Records print every field by default; the password must never reach a log. */
        @Override
        public String toString() {
            return "Smtp[host=" + host + ", port=" + port + ", security=" + security + ", username=" + username + "]";
        }
    }

    public record Profile(
            String name,
            String title,
            String phone,
            String linkedin,
            String github,
            String portfolio,
            String replyTo,
            boolean bccSelf) {
    }

    public record Rules(
            int followUpDays,
            int maxFollowUps,
            int dailyLimit,
            int pauseSeconds,
            boolean threadFollowUps) {

        public static Rules defaults() {
            return new Rules(5, 2, 50, 20, true);
        }
    }

    public Settings withDryRun(boolean value) {
        return new Settings(value, smtp, profile, rules, applicationTemplateId, followUpTemplateId, resumeId);
    }

    public Settings withSmtp(Smtp value) {
        return new Settings(dryRun, value, profile, rules, applicationTemplateId, followUpTemplateId, resumeId);
    }

    public Settings withProfile(Profile value) {
        return new Settings(dryRun, smtp, value, rules, applicationTemplateId, followUpTemplateId, resumeId);
    }

    public Settings withRules(Rules value) {
        return new Settings(dryRun, smtp, profile, value, applicationTemplateId, followUpTemplateId, resumeId);
    }

    public Settings withDefaults(String applicationTemplate, String followUpTemplate, String resume) {
        return new Settings(dryRun, smtp, profile, rules, applicationTemplate, followUpTemplate, resume);
    }
}
