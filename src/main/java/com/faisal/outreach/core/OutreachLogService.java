package com.faisal.outreach.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Append-only CSV record of every send attempt. */
public class OutreachLogService {

    private static final String HEADER = "timestamp,recruiter_name,company_name,recipient,status,details";

    private final String logPath;
    private final Clock clock;

    public OutreachLogService(String logPath, Clock clock) {
        this.logPath = logPath;
        this.clock = clock;
    }

    synchronized void append(String recruiter, String company, String recipient, String status, String details) {
        if (Text.isBlank(logPath)) {
            return;
        }
        try {
            Path path = Path.of(logPath.trim()).toAbsolutePath().normalize();
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            boolean needsHeader = !Files.exists(path) || Files.size(path) == 0;
            String row = String.join(",",
                    Csv.cell(OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).toString()),
                    Csv.cell(recruiter), Csv.cell(company), Csv.cell(recipient),
                    Csv.cell(status), Csv.cell(details)) + System.lineSeparator();
            Files.writeString(path, needsHeader ? HEADER + System.lineSeparator() + row : row,
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception e) {
            // Logging must never make a send fail.
            System.getLogger(OutreachLogService.class.getName())
                    .log(System.Logger.Level.WARNING, "Could not write outreach log: " + e.getMessage());
        }
    }
}
