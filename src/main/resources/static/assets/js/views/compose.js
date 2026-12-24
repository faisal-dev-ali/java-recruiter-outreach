import { h, replace, button, busy, icon, toast, confirmDialog, modal, field, select, debounce, plural, shortDate, setRequired, requiredNote } from "../dom.js";
import { post } from "../api.js";
import { store, refresh } from "../store.js";
import { report, pickTime } from "../actions.js";
import { aiWriter } from "./aiwriter.js";

/* Kept while you move between pages, so nothing typed is lost. */
const draft = {
    recruiterName: "", recruiterEmail: "", companyName: "", jobTitle: "", jobLink: "",
    templateId: "", resumeId: "", subject: "", body: "", custom: false
};

/** Puts a ready-written subject and message into the editor, for example from the AI copilot. */
export function useDraft(subject, body) {
    Object.assign(draft, { custom: true, subject, body });
}

const PERSONAL = ["gmail", "yahoo", "outlook", "hotmail", "live", "icloud"];
const titleCase = (text) => text.replace(/\b\p{L}/gu, (c) => c.toUpperCase());

/** Understands "Priya Sharma <priya@acme.com>", "Priya, priya@acme.com, Acme" or a bare address. */
export function parseContact(text) {
    const email = (text.match(/[^\s<>,;"']+@[^\s<>,;"']+\.[^\s<>,;"']+/) || [])[0];
    if (!email) return null;
    const rest = text.replace(email, "").replace(/mailto:|[<>()"]/g, "");
    const parts = rest.split(/[,;\t|]/).map((p) => p.trim()).filter(Boolean);
    const [local, domain] = email.split("@");
    const root = domain.split(".")[0];
    const name = parts[0] || titleCase(local.replace(/[._-]+/g, " ").replace(/\d+/g, "").trim());
    const company = parts[1] || (PERSONAL.includes(root.toLowerCase()) ? "" : titleCase(root));
    return { recruiterName: name, recruiterEmail: email, companyName: company, jobTitle: parts[2] || "" };
}

export function mount(root, { openApplication, assistant }) {
    const state = () => store.state;
    let sequence = 0;
    let lastPreview = null;

    const input = (key, props) => h("input", {
        type: "text", autocomplete: "off", "data-1p-ignore": true, "data-lpignore": "true",
        ...props, name: key, value: draft[key],
        onInput: (e) => { draft[key] = e.target.value; preview(); }
    });

    const paste = h("input", { type: "text", placeholder: "Priya Sharma <priya@acme.com>", autocomplete: "off" });
    const usePaste = () => {
        const found = parseContact(paste.value);
        if (!found) return false;
        Object.entries(found).forEach(([key, value]) => {
            if (value) {
                draft[key] = value;
                fields[key].value = value;
            }
        });
        paste.value = "";
        preview();
        return true;
    };
    paste.addEventListener("paste", () => setTimeout(usePaste, 0));
    paste.addEventListener("keydown", (e) => {
        if (e.key === "Enter") {
            e.preventDefault();
            if (!usePaste()) toast("No email address found in that text.", { tone: "error" });
        }
    });

    const fields = {
        recruiterName: input("recruiterName", { maxlength: 100, required: true, placeholder: "Priya Sharma" }),
        recruiterEmail: input("recruiterEmail", {
            type: "email", maxlength: 254, required: true, placeholder: "priya@acme.com", spellcheck: "false"
        }),
        companyName: input("companyName", { maxlength: 100, required: true, placeholder: "Acme" }),
        jobTitle: input("jobTitle", { maxlength: 120, placeholder: "Backend Engineer" }),
        jobLink: input("jobLink", { type: "url", maxlength: 500, placeholder: "https://" })
    };

    const template = h("select", {
        required: true,
        onChange: (e) => { draft.templateId = e.target.value; setCustom(false); preview(); }
    });
    const resume = h("select", { required: true, onChange: (e) => { draft.resumeId = e.target.value; preview(); } });

    const subject = h("input", {
        type: "text", required: draft.custom, value: draft.subject,
        onInput: (e) => { draft.subject = e.target.value; preview(); }
    });
    const body = h("textarea", {
        rows: 14, required: draft.custom, value: draft.body,
        onInput: (e) => { draft.body = e.target.value; preview(); }
    });
    const editor = h("div", { class: "stack", hidden: !draft.custom },
        field("Subject", subject), field("Message", body));
    const customise = button("Edit wording for this email", { kind: "btn--quiet btn--small" });

    function setCustom(on) {
        draft.custom = on;
        editor.hidden = !on;
        setRequired(subject, on);
        setRequired(body, on);
        customise.lastChild.textContent = on ? "Use the template again" : "Edit wording for this email";
        if (!on) draft.subject = draft.body = "";
    }
    customise.addEventListener("click", () => {
        if (draft.custom) {
            setCustom(false);
        } else {
            setCustom(true);
            const t = state().templates.find((x) => x.id === (template.value));
            draft.subject = subject.value = t ? t.subject : "";
            draft.body = body.value = t ? t.body : "";
        }
        preview();
    });
    if (draft.custom) customise.lastChild.textContent = "Use the template again";

    const writer = aiWriter({
        memory: draft,
        connect: () => assistant.open(),
        read: () => {
            if (!draft.companyName.trim()) {
                toast("Add the company first, so the email can name it.", { tone: "error" });
                fields.companyName.focus();
                return null;
            }
            return { recruiterName: draft.recruiterName, companyName: draft.companyName, jobTitle: draft.jobTitle };
        },
        current: () => draft.custom ? { subject: draft.subject, body: draft.body } : lastPreview,
        apply: (result) => {
            setCustom(true);
            draft.subject = subject.value = result.subject;
            draft.body = body.value = result.body;
            preview();
        }
    });

    const primary = button("Send application", { kind: "btn--primary", icon: "compose", type: "submit" });
    const schedule = button("Schedule", { icon: "clock" });
    const save = button("Save draft", { kind: "btn--quiet" });
    const test = button("Email a test to me", { kind: "btn--small" });
    const already = h("button", { type: "button", class: "link" }, "Already sent this one? Add it for follow-ups");

    const request = (extra = {}) => ({
        recruiterName: draft.recruiterName, recruiterEmail: draft.recruiterEmail, companyName: draft.companyName,
        jobTitle: draft.jobTitle, jobLink: draft.jobLink,
        templateId: template.value, resumeId: resume.value,
        subject: draft.custom ? draft.subject : null, body: draft.custom ? draft.body : null,
        ...extra
    });

    const clearForm = () => {
        Object.keys(fields).forEach((key) => { draft[key] = ""; fields[key].value = ""; });
        setCustom(false);
        preview();
        fields.recruiterName.focus();
    };

    /** Sends, and if the address is already tracked, asks before repeating. */
    async function submit(extra) {
        let result;
        try {
            result = await post("compose/send", request(extra));
        } catch (error) {
            if (error.code !== "DUPLICATE") throw error;
            const yes = await confirmDialog({
                title: "Email them again?", message: error.message, confirmLabel: "Continue anyway"
            });
            if (!yes) return;
            result = await post("compose/send", request({ ...extra, allowDuplicate: true }));
        }
        report(result, openApplication);
        if (result.outcome !== "FAILED") clearForm();
        await refresh();
    }

    const valid = () => form.reportValidity();

    const form = h("form", {
        class: "panel pad stack", novalidate: false,
        onSubmit: (e) => {
            e.preventDefault();
            busy(primary, async () => {
                if (!state().dryRun) {
                    const yes = await confirmDialog({
                        title: "Send this application?",
                        message: "It goes out now and cannot be recalled.",
                        rows: [
                            ["To", draft.recruiterEmail],
                            ["Subject", lastPreview ? lastPreview.subject : ""],
                            ["Resume", resume.selectedOptions[0]?.textContent || ""]
                        ],
                        confirmLabel: "Send now"
                    });
                    if (!yes) return;
                }
                await submit({ mode: "send" });
            });
        }
    },
        requiredNote(),
        field("Paste a contact", paste, "Fills the fields below from a name and address."),
        h("div", { class: "grid-2" },
            field("Recruiter name", fields.recruiterName),
            field("Recruiter email", fields.recruiterEmail),
            field("Company", fields.companyName),
            field("Role (optional)", fields.jobTitle)),
        field("Job link (optional)", fields.jobLink),
        h("div", { class: "grid-2" }, field("Template", template), field("Resume", resume)),
        writer,
        h("div", null, customise),
        editor,
        h("div", { class: "actions" }, primary, schedule, save),
        h("div", { class: "row" }, test, already));

    schedule.addEventListener("click", async () => {
        if (!valid()) return;
        const at = await pickTime("Schedule application");
        if (at) busy(schedule, () => submit({ mode: "schedule", scheduledAt: at }));
    });
    save.addEventListener("click", () => { if (valid()) busy(save, () => submit({ mode: "draft" })); });
    test.addEventListener("click", () => busy(test, async () => {
        const result = await post("compose/test", request());
        toast("Test sent to " + result.sentTo);
        await refresh();
    }));
    already.addEventListener("click", () => {
        if (!valid()) return;
        const today = new Date();
        const local = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
        const date = h("input", { type: "date", required: true, value: local(today), max: local(today) });
        let view;
        const add = button("Add application", { kind: "btn--primary" });
        add.addEventListener("click", () => busy(add, async () => {
            if (!date.reportValidity()) return;
            const chosen = new Date(date.value + "T10:00:00");
            const sentAt = new Date(Math.min(chosen.getTime(), Date.now())).toISOString();
            view.close();
            await submit({ mode: "logged", sentAt });
        }));
        view = modal({
            title: "Add a sent application",
            body: [h("p", { class: "muted" }, "Nothing is emailed. You get a reminder when a follow-up is due."),
                field("Date you sent it", date)],
            actions: [button("Cancel", { kind: "btn--quiet", onClick: () => view.close() }), add]
        });
    });

    // ------------------------------------------------------------ live preview

    const letter = h("article", { class: "letter", "aria-label": "Email preview" });
    const checks = h("ul", { class: "checks", "aria-live": "polite" });
    root.append(h("div", { class: "split split--compose" },
        form,
        h("div", { class: "preview-column" }, letter, checks)));

    const preview = debounce(async () => {
        const mine = ++sequence;
        try {
            const result = await post("compose/preview", request());
            if (mine !== sequence || !letter.isConnected) return;
            lastPreview = result;
            drawLetter(result);
            drawChecks(result);
        } catch (error) {
            if (mine === sequence) replace(checks, h("li", { class: "bad" }, icon("alert"), error.message));
        }
    }, 250);

    function drawLetter(p) {
        const profile = state().settings.profile;
        const file = state().resumes.find((r) => r.id === resume.value);
        replace(letter,
            h("div", { class: "window-bar", "aria-hidden": "true" }, h("i"), h("i"), h("i"), h("span", null, "What they receive")),
            h("div", { class: "inbox-line", title: "How it looks in their inbox" },
                h("strong", null, profile.name),
                h("span", null, h("b", null, p.subject), " ", p.body.replace(/\s+/g, " ").slice(0, 120))),
            h("div", { class: "letter-pad" },
                h("h2", null, p.subject || "No subject"),
                h("p", { class: "letter-to" },
                    "To " + (draft.recruiterEmail || "the recruiter") + " from " + (state().settings.smtp.username || profile.name)),
                h("div", { class: "letter-body" }, p.body),
                file
                    ? h("a", { class: "attachment", href: "api/resumes/" + file.id + "/file", target: "_blank", rel: "noopener" },
                        icon("file"), h("span", null, file.fileName), h("small", null, Math.ceil(file.size / 1024) + " KB"))
                    : h("p", { class: "attachment bad" }, icon("alert"), "No resume yet. Upload one first.")));
    }

    function drawChecks(p) {
        const items = [];
        p.problems.forEach((text) => items.push(["bad", text]));
        p.duplicates.forEach((d) => items.push(["bad", d.doNotContact
            ? "This address is marked do not contact."
            : "Already in your applications under " + d.companyName
                + (d.lastSentAt ? ", emailed " + shortDate(d.lastSentAt) : "") + ".", d.id]));
        p.warnings.forEach((text) => items.push(["warn", text]));
        if (!items.length && draft.recruiterName && draft.recruiterEmail && draft.companyName) {
            items.push(["good", "Ready. " + plural(p.body.trim().split(/\s+/).length, "word") + ", resume attached."]);
        }
        replace(checks, items.map(([tone, text, id]) => h("li", { class: tone },
            icon(tone === "good" ? "check" : "alert"), h("span", null, text),
            id && h("button", { type: "button", class: "link", onClick: () => openApplication(id) }, "Open"))));
    }

    let signature = "";
    return {
        update(s) {
            const applicationTemplates = s.templates.filter((t) => t.kind === "APPLICATION");
            const chosenTemplate = applicationTemplates.some((t) => t.id === draft.templateId)
                ? draft.templateId : s.settings.applicationTemplateId;
            replace(template, applicationTemplates.map((t) => h("option", { value: t.id }, t.name)));
            template.value = chosenTemplate;
            const chosenResume = s.resumes.some((r) => r.id === draft.resumeId) ? draft.resumeId : s.settings.resumeId;
            replace(resume, s.resumes.length
                ? s.resumes.map((r) => h("option", { value: r.id }, r.fileName))
                : h("option", { value: "" }, "No resume yet"));
            resume.value = s.resumes.length ? chosenResume : "";
            replace(primary.lastChild, s.dryRun ? "Preview application" : "Send application");

            // Only redraw the letter when something it shows has changed.
            const next = JSON.stringify([s.templates, s.settings, s.resumes, s.apps.length, s.dryRun]);
            if (next !== signature) {
                signature = next;
                preview();
            }
        }
    };
}
