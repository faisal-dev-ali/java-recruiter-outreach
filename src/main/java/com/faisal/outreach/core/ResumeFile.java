package com.faisal.outreach.core;

import java.time.Instant;

public record ResumeFile(String id, String fileName, Instant uploadedAt, byte[] data) {
}
