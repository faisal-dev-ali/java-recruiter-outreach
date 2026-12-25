package com.faisal.outreach.core;

import java.util.*;

public final class TemplateStore {

    public static final String DEFAULT_APPLICATION = "default-application";
    public static final String DEFAULT_FOLLOW_UP = "default-follow-up";

    private final Map<String, EmailTemplate> templates = new LinkedHashMap<>();
    private final Revision revision;
    private static final int MAX_TEMPLATES = 40;

    TemplateStore(Revision revision, List<EmailTemplate> initial) {
        this.revision = revision;
        initial.forEach(t -> templates.put(t.id(), t));
    }

    synchronized void load(List<EmailTemplate> saved) {
        templates.clear();
        saved.forEach(t -> templates.put(t.id(), t));
    }

    public synchronized List<EmailTemplate> all() {
        return new ArrayList<>(templates.values());
    }

    synchronized EmailTemplate resolve(String id, String fallbackId, TemplateKind kind) {
        for (String candidate : new String[]{id, fallbackId}) {
            EmailTemplate t = candidate == null ? null : templates.get(candidate);
            if (t != null && t.kind() == kind) {
                return t;
            }
        }
        return templates.values().stream()
                .filter(t -> t.kind() == kind)
                .findFirst()
                .orElseThrow(() -> OutreachException.invalid("Create a template first."));
    }

    synchronized EmailTemplate create(String name, TemplateKind kind, String subject, String body) {
        return put(validated(UUID.randomUUID().toString(), name, kind, subject, body));
    }

    synchronized EmailTemplate update(String id, String name, String subject, String body) {
        EmailTemplate existing = templates.get(id);
        if (existing == null) {
            throw OutreachException.notFound("That template no longer exists.");
        }
        return put(validated(id, name, existing.kind(), subject, body));
    }

    synchronized void delete(String id) {
        EmailTemplate existing = templates.get(id);
        if (existing == null) {
            throw OutreachException.notFound("That template no longer exists.");
        }
        long sameKind = templates.values().stream().filter(t -> t.kind() == existing.kind()).count();
        if (sameKind <= 1) {
            throw OutreachException.conflict("Keep at least one template of each kind.");
        }
        templates.remove(id);
        revision.bump();
    }

    /** Used by restore: keeps the given id. */
    synchronized void restore(EmailTemplate t) {
        put(validated(t.id(), t.name(), t.kind(), t.subject(), t.body()));
    }

    private EmailTemplate put(EmailTemplate t) {
        if (!templates.containsKey(t.id()) && templates.size() >= MAX_TEMPLATES) {
            throw OutreachException.conflict("You can keep up to " + MAX_TEMPLATES + " templates. Delete one first.");
        }
        templates.put(t.id(), t);
        revision.bump();
        return t;
    }

    private static EmailTemplate validated(String id, String name, TemplateKind kind, String subject, String body) {
        String cleanName = Text.line(name);
        String cleanSubject = Text.line(subject);
        String cleanBody = Text.block(body, 20_000);
        if (Text.isBlank(id) || kind == null) {
            throw OutreachException.invalid("Template type is missing.");
        }
        if (cleanName.isEmpty() || cleanName.length() > 80) {
            throw OutreachException.invalid("Give the template a name of up to 80 characters.");
        }
        if (cleanSubject.isEmpty() || cleanSubject.length() > 250) {
            throw OutreachException.invalid("Add a subject of up to 250 characters.");
        }
        if (cleanBody.isEmpty()) {
            throw OutreachException.invalid("The message is empty.");
        }
        return new EmailTemplate(id, cleanName, kind, cleanSubject, cleanBody);
    }
}
