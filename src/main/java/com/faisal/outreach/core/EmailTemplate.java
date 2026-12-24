package com.faisal.outreach.core;

public record EmailTemplate(String id, String name, TemplateKind kind, String subject, String body) {
}
