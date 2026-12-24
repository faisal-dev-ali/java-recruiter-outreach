package com.faisal.outreach.core;

import java.util.List;

/** Starting templates. Edit them in the UI; no redeploy needed. */
final class DefaultTemplates {

    private DefaultTemplates() {
    }

    /** The server owner's own wording. Never given to other users. */
    static List<EmailTemplate> owner() {
        return List.of(
                new EmailTemplate(
                        TemplateStore.DEFAULT_APPLICATION,
                        "Backend application",
                        TemplateKind.APPLICATION,
                        "Java Backend Engineer | 3.5 Yrs | Payments & Microservices – {{company}}",
                        """
                        Hi {{recruiterName}},

                        I'm a Java backend engineer with 3.5 years of experience building payment and booking systems for ICICI Bank and Kotak Mahindra Bank, reaching out about backend openings at {{company}}.

                        A few things I've delivered:
                        - Owned a payment gateway integration end to end (async callbacks, reconciliation, retries, idempotency keys), eliminating duplicate transactions across services.
                        - Shipped 5+ Spring Boot microservices handling 10K+ API requests/day; Redis caching cut product listing latency by ~30%.
                        - Hardened ClearTrip, MakeMyTrip and Yatra integrations with Resilience4j circuit breakers, retries and rate limiting.

                        Stack: Java 17, Spring Boot, Kafka, MySQL, Redis, AWS.

                        My resume is attached. If there is a relevant opening, I'd welcome a 15-minute conversation.

                        Best regards,
                        {{senderName}}
                        {{senderTitle|Java Backend Engineer}}
                        {{phone}}
                        {{linkedin}}"""),
                new EmailTemplate(
                        "short-application",
                        "Short note",
                        TemplateKind.APPLICATION,
                        "{{role|Java Backend Engineer}} at {{company}} – {{senderName}}",
                        """
                        Hi {{firstName}},

                        I'm a Java backend engineer with 3.5 years of experience in Spring Boot microservices and payment systems, and I'm interested in the {{role|backend}} work at {{company}}.

                        My resume is attached. Would a 15-minute call be useful?

                        Thank you,
                        {{senderName}}
                        {{phone}}"""),
                new EmailTemplate(
                        TemplateStore.DEFAULT_FOLLOW_UP,
                        "Gentle follow-up",
                        TemplateKind.FOLLOW_UP,
                        "Following up | Java Backend Engineer – {{company}}",
                        """
                        Hi {{recruiterName}},

                        I wanted to follow up on my previous email regarding Java Backend Engineer opportunities at {{company}}.

                        I'm still interested in exploring suitable backend opportunities with your team. I have 3.5 years of experience working with Java, Spring Boot, microservices, Kafka, MySQL, Redis, and AWS, with experience building payment and booking systems.

                        If there is a relevant opening, I'd really appreciate it if you could consider my profile.

                        My resume is attached again for convenience.

                        Thank you for your time, and I look forward to hearing from you.

                        Best regards,
                        {{senderName}}
                        {{senderTitle|Java Backend Engineer}}"""),
                new EmailTemplate(
                        "final-follow-up",
                        "Last check-in",
                        TemplateKind.FOLLOW_UP,
                        "Last check-in – {{company}}",
                        """
                        Hi {{firstName}},

                        One last note about backend openings at {{company}}. If the timing isn't right, no problem at all, and I'd be glad to hear from you when something suitable comes up.

                        Thank you,
                        {{senderName}}"""));
    }

    /** Neutral wording for everyone else: true for any job seeker as it stands. */
    static List<EmailTemplate> generic() {
        return List.of(
                new EmailTemplate(
                        TemplateStore.DEFAULT_APPLICATION,
                        "Application",
                        TemplateKind.APPLICATION,
                        "Application for {{role|a suitable opening}} at {{company}} – {{senderName}}",
                        """
                        Hi {{recruiterName}},

                        I'm writing to be considered for {{role|suitable openings}} at {{company}}.

                        My resume is attached with details of my experience. If there is a relevant opening, I'd welcome a short conversation.

                        Best regards,
                        {{senderName}}
                        {{senderTitle}}
                        {{phone}}
                        {{linkedin}}"""),
                new EmailTemplate(
                        "short-application",
                        "Short note",
                        TemplateKind.APPLICATION,
                        "{{role|Openings}} at {{company}} – {{senderName}}",
                        """
                        Hi {{firstName}},

                        I'm interested in {{role|openings}} at {{company}} and have attached my resume. Would a 15-minute call be useful?

                        Thank you,
                        {{senderName}}
                        {{phone}}"""),
                new EmailTemplate(
                        TemplateStore.DEFAULT_FOLLOW_UP,
                        "Gentle follow-up",
                        TemplateKind.FOLLOW_UP,
                        "Following up on my application – {{company}}",
                        """
                        Hi {{recruiterName}},

                        I wanted to follow up on my earlier email about {{role|openings}} at {{company}}. I'm still very interested.

                        My resume is attached again for convenience. Thank you for your time.

                        Best regards,
                        {{senderName}}
                        {{senderTitle}}"""),
                new EmailTemplate(
                        "final-follow-up",
                        "Last check-in",
                        TemplateKind.FOLLOW_UP,
                        "Last check-in – {{company}}",
                        """
                        Hi {{firstName}},

                        One last note about {{role|openings}} at {{company}}. If the timing isn't right, no problem at all, and I'd be glad to hear from you when something suitable comes up.

                        Thank you,
                        {{senderName}}"""));
    }
}
