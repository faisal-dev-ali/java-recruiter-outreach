import { h, replace, button, busy, icon, toast, modal, confirmDialog, field, checkbox, dateTime, shortDate, relativeDay, requiredNote } from "../dom.js";
import { get, post, put, del } from "../api.js";
import { store, subscribe, refresh } from "../store.js";
import { badge, monogram, STAGES, stageLabel } from "../common.js";
import { followUp, retry, sendNow, snooze, cancelWaiting, setStage, pickTime, report } from "../actions.js";

/** The road from first email to offer, with what has happened and what is next. */
function journey(app) {
    const steps = [];
    const sends = app.events.filter((e) => e.type === "SENT" || e.type === "FOLLOW_UP" || e.type === "LOGGED");
    let followUps = 0;
    steps.push({ label: "Applied", when: app.firstSentAt ? shortDate(app.firstSentAt) : "Not sent", done: !!app.firstSentAt });
    sends.filter((e) => e.type === "FOLLOW_UP").forEach((e) =>
        steps.push({ label: "Follow-up " + ++followUps, when: shortDate(e.at), done: true }));
    if (app.stage === "APPLIED" && app.followUpAt) {
        steps.push({ label: "Follow-up " + (followUps + 1), when: app.due ? "Due now" : relativeDay(app.followUpAt), next: true, due: app.due });
    }
    if (app.stage === "REJECTED" || app.stage === "CLOSED") {
        steps.push({ label: stageLabel(app.stage), when: "", done: true, ended: true });
    } else {
        const reached = ["APPLIED", "REPLIED", "INTERVIEW", "OFFER"].indexOf(app.stage);
        ["Reply", "Interview", "Offer"].forEach((label, i) =>
            steps.push({ label, when: "", done: reached > i }));
    }
    return h("ol", { class: "journey" }, steps.map((step) => h("li", {
        class: [step.done && "done", step.next && "next", step.due && "due", step.ended && "ended"].filter(Boolean).join(" ")
    }, h("i"), h("strong", null, step.label), h("small", null, step.when))));
}

export async function openApplication(id) {
    document.querySelectorAll("dialog.drawer").forEach((d) => d.close());
    let data;
    try {
        data = await get("applications/" + id);
    } catch (error) {
        toast(error.message, { tone: "error" });
        return;
    }

    let app;
    let dirty = false;
    let view;
    let unsubscribe = () => {};

    const head = h("div", { class: "drawer-head" });
    const path = h("div");
    const actions = h("div", { class: "actions" });
    const stages = h("div", { class: "segmented wrap", role: "group", "aria-label": "Stage" });
    const history = h("ol", { class: "history" });

    const inputs = {
        recruiterName: h("input", { type: "text", maxlength: 100, required: true }),
        recruiterEmail: h("input", { type: "email", maxlength: 254, required: true }),
        companyName: h("input", { type: "text", maxlength: 100, required: true }),
        jobTitle: h("input", { type: "text", maxlength: 120 }),
        jobLink: h("input", { type: "url", maxlength: 500, placeholder: "https://" }),
        notes: h("textarea", { rows: 3, maxlength: 4000, placeholder: "Who referred you, what they asked, next steps" })
    };
    const blocked = checkbox("Do not contact this address again", false);
    const save = button("Save changes", { kind: "btn--primary btn--small", type: "submit" });
    const link = h("a", { class: "link", target: "_blank", rel: "noopener noreferrer" }, "Open job posting");
    const form = h("form", {
        class: "stack",
        onInput: () => { dirty = true; },
        onSubmit: (e) => {
            e.preventDefault();
            busy(save, async () => {
                const body = Object.fromEntries(Object.entries(inputs).map(([k, el]) => [k, el.value]));
                await put("applications/" + id, { ...body, doNotContact: blocked.input.checked });
                dirty = false;
                toast("Changes saved");
                await refresh();
            });
        }
    },
        requiredNote(),
        h("div", { class: "grid-2" },
            field("Recruiter name", inputs.recruiterName),
            field("Recruiter email", inputs.recruiterEmail),
            field("Company", inputs.companyName),
            field("Role", inputs.jobTitle)),
        field("Job link", inputs.jobLink),
        link,
        field("Notes", inputs.notes),
        blocked.el,
        h("div", null, save));

    const action = (label, run, kind = "", glyph) => {
        const el = button(label, { kind, icon: glyph });
        el.addEventListener("click", () => busy(el, run));
        return el;
    };

    function draw() {
        app = { ...data.application, due: data.due, busy: data.busy };
        replace(head, monogram(app.companyName),
            h("div", { class: "grow" },
                h("h3", null, app.companyName),
                h("p", { class: "muted" }, app.recruiterName + ", " + app.recruiterEmail),
                h("p", null, badge(app), " ", h("small", { class: app.status === "FAILED" ? "bad" : "muted" }, app.details))));
        replace(path, journey(app));

        const waiting = app.queued || app.scheduledAt;
        const open = app.stage !== "REJECTED" && app.stage !== "CLOSED";
        const buttons = [];
        if (waiting) {
            buttons.push(action("Cancel send", () => cancelWaiting(app), "", "close"));
        } else if (!app.doNotContact) {
            if (app.status === "FAILED") {
                buttons.push(action("Retry", () => retry(app), "btn--primary", "compose"));
            } else if (!app.firstSentAt) {
                buttons.push(action(store.state.dryRun ? "Preview again" : "Send now", () => sendNow(app),
                    "btn--primary", "compose"));
                buttons.push(action("Schedule", async () => {
                    const at = await pickTime("Schedule application");
                    if (!at) return;
                    report(await post("applications/" + id + "/send", { scheduledAt: at }));
                    await refresh();
                }, "", "clock"));
            }
            if (app.firstSentAt && open) {
                buttons.push(action("Follow up", () => followUp(app), app.status === "FAILED" ? "" : "btn--primary", "compose"));
                if (app.stage === "APPLIED" && app.followUpAt) {
                    buttons.push(action("Snooze 3 days", () => snooze(app), "", "clock"));
                }
            }
            if (app.firstSentAt) buttons.push(action("Send application again", () => sendNow(app), "btn--quiet"));
        }
        buttons.push(action("Delete", async () => {
            const yes = await confirmDialog({
                title: "Delete this application?",
                message: "Its history is removed. This cannot be undone.",
                rows: [["Company", app.companyName], ["Recruiter", app.recruiterName]],
                confirmLabel: "Delete", tone: "danger"
            });
            if (!yes) return;
            await del("applications/" + id);
            view.close();
            toast("Deleted " + app.companyName);
            await refresh();
        }, "btn--quiet btn--danger-text push", "trash"));
        replace(actions, buttons);

        replace(stages, STAGES.map(([key, label]) => h("button", {
            type: "button", "aria-pressed": String(app.stage === key),
            onClick: (e) => busy(e.currentTarget, () => setStage(app, key))
        }, label)));

        link.hidden = !app.jobLink;
        if (app.jobLink) link.href = app.jobLink;
        if (!dirty) {
            Object.entries(inputs).forEach(([key, el]) => { el.value = app[key] || ""; });
            blocked.input.checked = app.doNotContact;
        }

        const openItems = new Set([...history.querySelectorAll("details[open]")].map((d) => d.dataset.key));
        replace(history, app.events.slice().reverse().map((event) => h("li", { class: event.type.toLowerCase() },
            h("div", null, h("span", null, event.message), h("time", null, dateTime(event.at))),
            event.body && h("details", { dataset: { key: event.at + event.type }, open: openItems.has(event.at + event.type) },
                h("summary", null, "Show email"),
                h("strong", null, event.subject),
                h("p", null, event.body)))));
    }

    view = modal({
        title: "Application",
        className: "drawer",
        body: [head, path, actions,
            h("h4", null, "Stage"), stages,
            h("h4", null, "Details"), form,
            h("h4", null, "History"), history],
        onClose: () => unsubscribe()
    });
    draw();

    let seen = store.state.revision;
    unsubscribe = subscribe(async (state) => {
        if (!state || state.revision === seen) return;
        seen = state.revision;
        if (!state.apps.some((a) => a.id === id)) {
            view.close();
            return;
        }
        try {
            data = await get("applications/" + id);
            draw();
        } catch (e) {
            /* the next change will try again */
        }
    });
}
