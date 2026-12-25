package com.faisal.outreach.core;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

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

    /** Everything a user has, as saved for other copies of the app. Resume contents go separately. */
    record Saved(long revision, List<JobApplication> applications, List<EmailTemplate> templates,
                 List<ResumeStore.Ref> resumes, Settings settings, boolean passwordFromStart, AiService.Saved ai,
                 List<Instant> sends, SendQueue.State queue) {
    }

    private final Revision revision = new Revision();
    private final ApplicationStore apps;
    private final TemplateStore templates;
    private final ResumeStore resumes;
    private final SettingsStore settings;
    private final SendLedger ledger = new SendLedger();
    private final Clock clock;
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
        this.clock = clock;
        this.apps = new ApplicationStore(revision, options.maxApplications());
        this.templates = new TemplateStore(revision, options.templates());
        this.resumes = new ResumeStore(revision, clock, options.maxResumes());
        if (resumeBytes != null) {
            try {
                resumes.addBundled(resumeName, resumeBytes);
            } catch (OutreachException e) {
                System.getLogger(OutreachApp.class.getName()).log(System.Logger.Level.WARNING,
                        "Configured resume was not loaded: " + e.getMessage());
            }
        }
        this.settings = new SettingsStore(initial.withDefaults(
                TemplateStore.DEFAULT_APPLICATION, TemplateStore.DEFAULT_FOLLOW_UP, ResumeStore.BUNDLED), revision);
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

    // ------------------------------------------------------------------ shared storage

    /**
     * For a workspace that lives in the shared database: every copy reports the same instance, and
     * the queue is driven by requests instead of a thread.
     */
    void useShared(String instanceId) {
        api.instanceId(instanceId);
        queue.manual();
    }

    Saved export() {
        Settings start = settings.start();
        Settings current = settings.get();
        Settings changed = current.equals(start) ? null : current;
        // The mail password given in the environment stays there.
        boolean fromStart = changed != null && !current.smtp().password().isEmpty()
                && current.smtp().password().equals(start.smtp().password());
        if (fromStart) {
            Settings.Smtp s = current.smtp();
            changed = current.withSmtp(
                    new Settings.Smtp(s.host(), s.port(), s.security(), s.auth(), s.username(), ""));
        }
        return new Saved(revision.get(), apps.export(), templates.all(), resumes.export(), changed, fromStart,
                ai.export(), ledger.snapshot(), queue.export());
    }

    /** @param resumeContent returns an uploaded resume this process has not seen yet */
    void load(Saved saved, Function<String, byte[]> resumeContent) {
        Settings next = saved.settings();
        if (next != null && saved.passwordFromStart()) {
            Settings.Smtp s = next.smtp();
            next = next.withSmtp(new Settings.Smtp(s.host(), s.port(), s.security(), s.auth(), s.username(),
                    settings.start().smtp().password()));
        }
        resumes.load(saved.resumes(), resumeContent);
        templates.load(saved.templates());
        apps.load(saved.applications());
        settings.load(next);
        ai.load(saved.ai());
        ledger.load(saved.sends());
        queue.load(saved.queue());
        revision.set(saved.revision());
    }

    byte[] resumeContent(String id) {
        return resumes.require(id).data();
    }

    /** Takes back what a stopped server left half done, and queues scheduled emails that are due. */
    void prepare() {
        queue.enqueue(service.recover(queue.ids()));
        queue.enqueue(service.takeDueScheduled());
    }

    SendQueue queue() {
        return queue;
    }

    OutreachService service() {
        return service;
    }

    Clock clock() {
        return clock;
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
