import { h, button, busy, toast, modal, confirmDialog, field, select, dateTime, plural, requiredNote, valid } from "./dom.js";
import { post } from "./api.js";
import { store, refresh } from "./store.js";
import { aiWriter } from "./views/aiwriter.js";

const live = () => !store.state.dryRun;

export function report(result, onView) {
    const app = result.application.application;
    const view = onView && { action: () => onView(app.id), actionLabel: "View" };
    if (result.outcome === "SENT") {
        toast("Sent to " + app.recruiterName + " at " + app.companyName, view || {});
    } else if (result.outcome === "PREVIEW") {
        toast("Preview saved for " + app.companyName + ". Nothing was sent.", view || {});
    } else if (result.outcome === "FAILED") {
        toast(app.details, { tone: "error", ...(view || {}) });
    } else if (app.scheduledAt) {
        toast("Scheduled for " + dateTime(app.scheduledAt), view || {});
    } else {
        toast("Saved " + app.companyName, view || {});
    }
}

/** Date and time picker with shortcuts. Resolves to an ISO string, or null if cancelled. */
export function pickTime(title = "Schedule email") {
    return new Promise((resolve) => {
        let chosen = null;
        let view;
        const input = h("input", { type: "datetime-local", required: true });
        const toLocal = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
        const at = (daysAhead, hours, minutes) => {
            const d = new Date();
            d.setDate(d.getDate() + daysAhead);
            d.setHours(hours, minutes, 0, 0);
            return d;
        };
        const toMonday = ((8 - new Date().getDay()) % 7) || 7;
        const presets = [
            ["In one hour", new Date(Date.now() + 3600000)],
            ["Tomorrow 09:30", at(1, 9, 30)],
            ["Monday 09:30", at(toMonday, 9, 30)]
        ];
        input.value = toLocal(presets[1][1]);
        input.min = toLocal(new Date());

        const ok = button("Schedule", {
            kind: "btn--primary",
            onClick: () => {
                if (!input.value || new Date(input.value) <= new Date()) {
                    toast("Choose a time in the future.", { tone: "error" });
                    return;
                }
                chosen = new Date(input.value).toISOString();
                view.close();
            }
        });
        view = modal({
            title,
            body: [
                h("div", { class: "chips" }, presets.map(([label, date]) =>
                    h("button", { type: "button", class: "chip", onClick: () => { input.value = toLocal(date); } }, label))),
                field("Send at (your time)", input,
                    !live() ? "Preview mode is on. The mode at send time decides whether it really sends."
                        : store.state.persistent
                            ? "It goes out while HirePost is open. If it is closed, it waits for the daily run or your next visit."
                            : "It goes out while the service is running. A restart cancels scheduled emails.")
            ],
            actions: [button("Cancel", { kind: "btn--quiet", onClick: () => view.close() }), ok],
            onClose: () => resolve(chosen)
        });
    });
}

export async function followUp(app, onView) {
    const state = store.state;
    const templates = state.templates.filter((t) => t.kind === "FOLLOW_UP");
    let force = false;
    if (app.followUpCount >= state.settings.rules.maxFollowUps) {
        force = await confirmDialog({
            title: "Follow up again?",
            message: "You have already followed up " + plural(app.followUpCount, "time") + " with "
                + app.recruiterName + ". More messages can hurt your chances.",
            confirmLabel: "Write another"
        });
        if (!force) return;
    }

    const picker = select(templates.map((t) => [t.id, t.name]), state.settings.followUpTemplateId);
    const subject = h("input", { type: "text", required: true });
    const body = h("textarea", { rows: 12, required: true });
    const note = h("p", { class: "hint" });

    const load = async () => {
        try {
            const preview = await post("applications/" + app.id + "/follow-up/preview", { templateId: picker.value });
            subject.value = preview.subject;
            body.value = preview.body;
            subject.readOnly = preview.threaded;
            note.textContent = preview.threaded
                ? "Sends as a reply to your first email, so it keeps that subject."
                : "";
        } catch (error) {
            toast(error.message, { tone: "error" });
        }
    };
    picker.addEventListener("change", load);
    await load();

    let view;
    const payload = (scheduledAt) => ({
        templateId: picker.value,
        subject: subject.value,
        body: body.value,
        scheduledAt,
        force
    });
    const submit = async (scheduledAt) => {
        const result = await post("applications/" + app.id + "/follow-up", payload(scheduledAt));
        view.close();
        report(result, onView);
        await refresh();
    };
    const send = button(live() ? "Send follow-up" : "Preview follow-up", { kind: "btn--primary", icon: "compose" });
    send.addEventListener("click", () => { if (valid(subject, body)) busy(send, () => submit(null)); });
    const later = button("Schedule", { icon: "clock" });
    later.addEventListener("click", async () => {
        if (!valid(subject, body)) return;
        const at = await pickTime("Schedule follow-up");
        if (at) busy(later, () => submit(at));
    });

    const writer = aiWriter({
        followUp: true,
        memory: {},
        connect: () => {
            view.close();
            document.querySelector("dialog.drawer")?.close();
            location.hash = "#/settings";
            setTimeout(() => document.getElementById("ai-settings")?.scrollIntoView({ block: "start" }), 50);
        },
        read: () => ({ recruiterName: app.recruiterName, companyName: app.companyName, jobTitle: app.jobTitle }),
        current: () => ({ subject: subject.value, body: body.value }),
        apply: (result) => {
            // A threaded follow-up keeps the first email's subject.
            if (!subject.readOnly) subject.value = result.subject;
            body.value = result.body;
        }
    });

    view = modal({
        title: "Follow up with " + app.recruiterName,
        className: "modal--wide",
        body: [
            h("p", { class: "muted" }, "To " + app.recruiterEmail + " at " + app.companyName
                + ". Your resume is attached."),
            requiredNote(),
            field("Template", picker),
            writer,
            field("Subject", subject),
            note,
            field("Message", body)
        ],
        actions: [later, send]
    });
}

export async function sendNow(app, onView) {
    const again = Boolean(app.firstSentAt);
    if (live() || again) {
        const yes = await confirmDialog({
            title: again ? "Send the application again?" : "Send this application?",
            message: again
                ? "They received it on " + dateTime(app.firstSentAt) + ". A follow-up is usually the better choice."
                : live() ? "This email goes out now and cannot be recalled." : "Preview mode: nothing is sent.",
            rows: [["To", app.recruiterEmail], ["Company", app.companyName]],
            confirmLabel: live() ? "Send now" : "Preview"
        });
        if (!yes) return;
    }
    const result = await post("applications/" + app.id + "/send", { confirmResend: again });
    report(result, onView);
    await refresh();
}

export async function retry(app, onView) {
    if (live()) {
        const yes = await confirmDialog({
            title: "Try sending again?",
            message: app.details,
            rows: [["To", app.recruiterEmail], ["Company", app.companyName]],
            confirmLabel: "Retry now"
        });
        if (!yes) return;
    }
    report(await post("applications/" + app.id + "/retry"), onView);
    await refresh();
}

export async function snooze(app, days = 3) {
    await post("applications/" + app.id + "/snooze", { days });
    toast(app.companyName + " snoozed for " + plural(days, "day"));
    await refresh();
}

export async function cancelWaiting(app) {
    await post("applications/" + app.id + "/cancel");
    toast("Cancelled. Nothing will be sent to " + app.companyName + ".");
    await refresh();
}

export async function setStage(app, stage) {
    await post("applications/" + app.id + "/stage", { stage });
    await refresh();
}

export async function followUpAllDue(apps) {
    const yes = await confirmDialog({
        title: (live() ? "Send " : "Preview ") + plural(apps.length, "follow-up") + "?",
        message: live()
            ? "One email each, using your default follow-up template, with a pause between them."
            : "Preview mode: nothing is sent.",
        rows: apps.slice(0, 6).map((a) => [a.companyName, a.recruiterName])
            .concat(apps.length > 6 ? [["And", plural(apps.length - 6, "other")]] : []),
        confirmLabel: live() ? "Send all" : "Preview all"
    });
    if (!yes) return;
    await post("follow-ups/send", { ids: apps.map((a) => a.id) });
    await refresh();
}
