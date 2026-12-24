import { h, replace, button, busy, icon, toast, confirmDialog, field, debounce, requiredNote } from "../dom.js";
import { post, put, del } from "../api.js";
import { store, refresh } from "../store.js";

let selected = null;

const TOKENS = [
    ["recruiterName", "Recruiter name"], ["firstName", "First name"], ["company", "Company"], ["role|Backend Engineer", "Role"],
    ["senderName", "Your name"], ["senderTitle", "Your title"], ["phone", "Phone"], ["linkedin", "LinkedIn"],
    ["github", "GitHub"], ["portfolio", "Portfolio"]
];
const KINDS = [["APPLICATION", "Applications"], ["FOLLOW_UP", "Follow-ups"]];

export function mount(root) {
    let dirty = false;
    let creating = null;
    let lastField = null;

    const list = h("nav", { class: "template-list", "aria-label": "Templates" });
    const name = h("input", { type: "text", maxlength: 80, required: true });
    const subject = h("input", { type: "text", maxlength: 250, required: true });
    const body = h("textarea", { rows: 18, required: true });
    const sample = h("article", { class: "letter sample" });
    const heading = h("h2", null);

    const changed = () => { dirty = true; render(); };
    [name, subject, body].forEach((el) => {
        el.addEventListener("input", changed);
        el.addEventListener("focus", () => { if (el !== name) lastField = el; });
    });

    const tokens = h("div", { class: "chips", "aria-label": "Insert a placeholder" },
        TOKENS.map(([token, label]) => h("button", {
            type: "button", class: "chip",
            onClick: () => {
                const target = lastField || body;
                target.setRangeText("{{" + token + "}}", target.selectionStart, target.selectionEnd, "end");
                target.focus();
                changed();
            }
        }, label)));

    const save = button("Save template", { kind: "btn--primary", type: "submit" });
    const makeDefault = button("Use by default");
    const duplicate = button("Duplicate", { kind: "btn--quiet" });
    const remove = button("Delete", { kind: "btn--quiet btn--danger-text push", icon: "trash" });

    const current = () => store.state.templates.find((t) => t.id === selected);
    const kind = () => creating || current()?.kind;

    const render = debounce(async () => {
        try {
            const result = await post("templates/preview", { subject: subject.value, body: body.value });
            if (!sample.isConnected) return;
            replace(sample, h("div", { class: "letter-pad" },
                h("p", { class: "letter-to" }, "Sample: Priya Sharma at Acme Technologies"),
                h("h2", null, result.subject || "No subject"),
                h("div", { class: "letter-body" }, result.body),
                result.problems.map((p) => h("p", { class: "bad" }, icon("alert"), " ", p))));
        } catch (e) {
            /* preview only */
        }
    }, 250);

    function fill(template) {
        name.value = template?.name || "";
        subject.value = template?.subject || "";
        body.value = template?.body || "";
        dirty = false;
        render();
    }

    async function leave() {
        if (!dirty) return true;
        return confirmDialog({ title: "Discard your changes?", message: "This template has unsaved edits.", confirmLabel: "Discard", tone: "danger" });
    }

    async function open(id) {
        if (id === selected && !creating) return;
        if (!(await leave())) return;
        selected = id;
        creating = null;
        fill(current());
        draw();
    }

    async function startNew(newKind) {
        if (!(await leave())) return;
        creating = newKind;
        fill({ name: "", subject: "", body: "Hi {{firstName}},\n\n\n\nThank you,\n{{senderName}}" });
        draw();
        name.focus();
    }

    function draw() {
        const state = store.state;
        const defaults = [state.settings.applicationTemplateId, state.settings.followUpTemplateId];
        replace(list, KINDS.map(([key, label]) => h("section", null,
            h("h2", null, label),
            state.templates.filter((t) => t.kind === key).map((t) => h("button", {
                type: "button", "aria-current": !creating && t.id === selected ? "true" : null,
                onClick: () => open(t.id)
            }, h("span", null, t.name), defaults.includes(t.id) && h("small", null, "Default"))),
            h("button", { type: "button", class: "add", onClick: () => startNew(key) }, icon("plus"), h("span", null, "New")))));
        heading.textContent = creating
            ? (creating === "APPLICATION" ? "New application template" : "New follow-up template")
            : (kind() === "FOLLOW_UP" ? "Edit follow-up" : "Edit application");
        makeDefault.hidden = Boolean(creating) || defaults.includes(selected);
        duplicate.hidden = remove.hidden = Boolean(creating);
    }

    const form = h("form", {
        class: "panel pad stack",
        onSubmit: (e) => {
            e.preventDefault();
            busy(save, async () => {
                const payload = { name: name.value, subject: subject.value, body: body.value, kind: kind() };
                const saved = creating ? await post("templates", payload) : await put("templates/" + selected, payload);
                selected = saved.id;
                creating = null;
                dirty = false;
                toast("Template saved");
                await refresh();
                draw();
            });
        }
    },
        heading,
        requiredNote(),
        field("Name", name),
        field("Subject", subject),
        field("Message", body, "Use {{role|Backend Engineer}} to give a fallback when a value is empty."),
        tokens,
        h("div", { class: "actions" }, save, makeDefault, duplicate, remove));

    makeDefault.addEventListener("click", () => busy(makeDefault, async () => {
        const key = kind() === "FOLLOW_UP" ? "followUpTemplateId" : "applicationTemplateId";
        await put("settings", { [key]: selected });
        await refresh();
        draw();
        toast("Default updated");
    }));
    duplicate.addEventListener("click", () => busy(duplicate, async () => {
        const copy = await post("templates", {
            name: (name.value + " copy").slice(0, 80), subject: subject.value, body: body.value, kind: kind()
        });
        selected = copy.id;
        dirty = false;
        await refresh();
        fill(current());
        draw();
    }));
    remove.addEventListener("click", () => busy(remove, async () => {
        const yes = await confirmDialog({ title: "Delete this template?", message: name.value, confirmLabel: "Delete", tone: "danger" });
        if (!yes) return;
        await del("templates/" + selected);
        dirty = false;
        await refresh();
        selected = store.state.templates[0].id;
        fill(current());
        draw();
    }));

    root.append(h("div", { class: "split split--templates" }, list, form, h("div", { class: "preview-column" }, sample)));

    let filled = false;
    return {
        update(state) {
            if (!state.templates.some((t) => t.id === selected)) {
                selected = state.settings.applicationTemplateId;
                filled = false;
            }
            if (!filled || (!dirty && !creating)) {
                if (document.activeElement !== name && document.activeElement !== subject && document.activeElement !== body) {
                    fill(current());
                    filled = true;
                }
            }
            draw();
        }
    };
}
