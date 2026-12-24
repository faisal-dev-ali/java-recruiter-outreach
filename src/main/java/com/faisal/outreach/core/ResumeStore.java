package com.faisal.outreach.core;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Resumes held in memory, so a new version can be uploaded without a redeploy. */
public final class ResumeStore {

    /** Id of the resume loaded from configuration at start. Stable across restarts. */
    public static final String BUNDLED = "bundled";
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private final Map<String, ResumeFile> resumes = new LinkedHashMap<>();
    private final Revision revision;
    private final Clock clock;
    private final int limit;

    ResumeStore(Revision revision, Clock clock, int limit) {
        this.revision = revision;
        this.clock = clock;
        this.limit = limit;
    }

    synchronized void addBundled(String fileName, byte[] data) {
        resumes.put(BUNDLED, new ResumeFile(BUNDLED, safeName(fileName), clock.instant(), checked(data)));
    }

    synchronized ResumeFile add(String fileName, byte[] data) {
        return put(new ResumeFile(UUID.randomUUID().toString(), safeName(fileName), clock.instant(), checked(data)));
    }

    synchronized void restore(ResumeFile file) {
        if (!resumes.containsKey(file.id())) {
            put(new ResumeFile(file.id(), safeName(file.fileName()),
                    file.uploadedAt() == null ? clock.instant() : file.uploadedAt(), checked(file.data())));
        }
    }

    private ResumeFile put(ResumeFile file) {
        if (resumes.size() >= limit) {
            throw OutreachException.conflict("You can keep up to " + limit + " resumes. Delete one first.");
        }
        resumes.put(file.id(), file);
        revision.bump();
        return file;
    }

    public synchronized List<ResumeFile> all() {
        return new ArrayList<>(resumes.values());
    }

    public synchronized ResumeFile require(String id) {
        ResumeFile file = resumes.get(id);
        if (file == null) {
            throw OutreachException.notFound("That resume is no longer here.");
        }
        return file;
    }

    synchronized boolean contains(String id) {
        return id != null && resumes.containsKey(id);
    }

    /** The requested resume, else the default, else any. */
    synchronized ResumeFile resolve(String id, String defaultId) {
        if (id != null && resumes.containsKey(id)) {
            return resumes.get(id);
        }
        if (defaultId != null && resumes.containsKey(defaultId)) {
            return resumes.get(defaultId);
        }
        return resumes.values().stream().findFirst()
                .orElseThrow(() -> OutreachException.invalid("Upload a resume on the Resumes page first."));
    }

    synchronized void delete(String id) {
        require(id);
        resumes.remove(id);
        revision.bump();
    }

    private static byte[] checked(byte[] data) {
        if (data == null || data.length < 5
                || !"%PDF-".equals(new String(data, 0, 5, StandardCharsets.US_ASCII))) {
            throw OutreachException.invalid("That file is not a PDF.");
        }
        if (data.length > MAX_BYTES) {
            throw OutreachException.invalid("Keep the resume under 5 MB.");
        }
        return data;
    }

    static String safeName(String name) {
        String base = name == null ? "" : name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        base = base.replaceAll("[^\\p{L}\\p{N} ._()-]", "_").strip();
        if (base.length() > 100) {
            base = base.substring(base.length() - 100);
        }
        if (base.isEmpty() || base.startsWith(".")) {
            base = "resume.pdf";
        }
        return base.toLowerCase().endsWith(".pdf") ? base : base + ".pdf";
    }
}
