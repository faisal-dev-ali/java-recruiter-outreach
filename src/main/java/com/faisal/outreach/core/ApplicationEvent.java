package com.faisal.outreach.core;

import java.time.Instant;

/** One line in an application's history. Subject and body are set for sends and previews. */
public record ApplicationEvent(Instant at, String type, String message, String subject, String body) {
}
