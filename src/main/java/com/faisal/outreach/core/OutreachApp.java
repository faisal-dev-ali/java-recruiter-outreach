package com.faisal.outreach.core;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * One user's workspace: their applications, templates, resumes, settings and send queue.
 * Nothing is shared between two instances except the clock and the mail transport.
 */
public final class OutreachApp implements AutoCloseable {

    /**
     * @param account    email of the signed-in user, echoed to the browser
     * @param templates  what a new workspace starts with
     * @param smtpPolicy rejects mail settings this user may not use
     */
    public record Options(String account, List<EmailTemplate> templates, int maxApplications, int maxResumes,
                          Consumer<Settings.Smtp> smtpPolicy, boolean isOwner, AiTransport aiTransport) {

        static Options owner(String account) {
            return owner(account, AiTransport.http());
        }

        static Options owner(String account, AiTransport ai) {
            return new Options(account, DefaultTemplates.owner(), 5000, 10, smtp -> { }, true, ai);
        }
    }

    private final OutreachApi api;
    private final OutreachService service;
    private final SendQueue queue;
    private final AiService ai;
    private final BiFunction<AiTransport, Boolean, AiService> assistants;
    private ScheduledExecutorService scheduler;

    public OutreachApp(Settings initial, String resumeName, byte[] resumeBytes, MailGateway mail,
                       OutreachLogService log, Clock clock) {
        this(initial, resumeName, resumeBytes, mail, log, clock, Options.owner(""));
    }

    OutreachApp(Settings initial, String resumeName, byte[] resumeBytes, MailGateway mail,
                OutreachLogService log, Clock clock, Options options) {
        Revision revision = new Revision();
        ApplicationStore apps = new ApplicationStore(revision, options.maxApplications());
        TemplateStore templates = new TemplateStore(revision, options.templates());
        ResumeStore resumes = new ResumeStore(revision, clock, options.maxResumes());
        if (resumeBytes != null) {
            try {
                resumes.addBundled(resumeName, resumeBytes);
            } catch (OutreachException e) {
                System.getLogger(OutreachApp.class.getName()).log(System.Logger.Level.WARNING,
                        "Configured resume was not loaded: " + e.getMessage());
            }
        }
        SettingsStore settings = new SettingsStore(initial.withDefaults(
                TemplateStore.DEFAULT_APPLICATION, TemplateStore.DEFAULT_FOLLOW_UP, ResumeStore.BUNDLED), revision);
        SendLedger ledger = new SendLedger();
        this.service = new OutreachService(apps, templates, resumes, settings, ledger, mail, log, clock);
        this.queue = new SendQueue(service, settings);
        this.assistants = (transport, isOwner) ->
                new AiService(apps, templates, settings, service, transport, clock, isOwner);
        this.ai = assistants.apply(options.aiTransport(), options.isOwner());
        BackupService backups = new BackupService(apps, templates, resumes, settings, ledger, clock);
        this.api = new OutreachApi(UUID.randomUUID().toString(), revision, apps, templates, resumes, settings,
                ledger, service, queue, backups, clock, options.account(), options.smtpPolicy());
    }

    /** Starts the send queue and a scheduler of its own. */
    public OutreachApp start() {
        startQueue();
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "outreach-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::releaseScheduled, 2, 5, TimeUnit.SECONDS);
        return this;
    }

    /** For {@link Workspaces}, which runs one scheduler for everybody. */
    void startQueue() {
        queue.start();
    }

    /** One scheduler tick. Exposed so tests can run it without waiting. */
    public void releaseScheduled() {
        try {
            queue.enqueue(service.takeDueScheduled());
        } catch (RuntimeException e) {
            // An exception here would silently stop all future ticks.
            System.getLogger(OutreachApp.class.getName())
                    .log(System.Logger.Level.ERROR, "Scheduler tick failed", e);
        }
    }

    public OutreachApi api() {
        return api;
    }

    public AiService ai() {
        return ai;
    }

    /** A second assistant over the same data with a stand-in network, for tests. */
    AiService newAssistant(AiTransport transport, boolean isOwner) {
        return assistants.apply(transport, isOwner);
    }

    @Override
    public void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        queue.cancel();
        queue.close();
    }
}
