import { h, replace, button, busy, icon, toast, confirmDialog, field, select, checkbox, plural, setRequired, requiredNote } from "../dom.js";
import { get, post, put } from "../api.js";
import { store, refresh } from "../store.js";
import * as safety from "../safety.js";
import { aiView, saveAi, onAiChange } from "../ai.js";
import { ACCENTS, setAccent, toggleTheme } from "../chrome.js";

/** Sign-in password and account removal. */
function accountPanel(user) {
    const header = h("header", null, h("h2", null, "Account"),
        h("p", { class: "muted" }, "Signed in as " + user.email + "."));
    if (user.managed) {
        return h("section", { class: "panel pad stack" }, header,
            h("p", null, "Your sign-in password is APP_PASSWORD. Change it where the service is configured."));
    }
    const secret = (autocomplete, extra) => h("input", {
        type: "password", required: true, maxlength: 200, autocomplete, ...extra
    });
    const username = () => h("input", { type: "email", value: user.email, autocomplete: "username", hidden: true });

    const current = secret("current-password");
    const next = secret("new-password", { minlength: 8 });
    const again = secret("new-password");
    const match = () => again.setCustomValidity(again.value === next.value ? "" : "The two passwords don't match.");
    next.addEventListener("input", match);
    again.addEventListener("input", match);
    const change = button("Change password", { kind: "btn--primary", type: "submit" });
    const changeForm = h("form", {
        class: "stack",
        onSubmit: (e) => {
            e.preventDefault();
            busy(change, async () => {
                await post("auth/password", { current: current.value, next: next.value });
                changeForm.reset();
                toast("Password changed. Anywhere else you were signed in is now signed out.");
            });
        }
    },
        username(),
        field("Current password", current),
        h("div", { class: "grid-2" }, field("New password", next, "At least 8 characters."), field("Repeat new password", again)),
        h("div", null, change));

    const confirm = secret("current-password");
    const remove = button("Delete my account", { kind: "btn--quiet btn--danger-text", type: "submit", icon: "trash" });
    const removeForm = h("form", {
        class: "stack divided",
        onSubmit: (e) => {
            e.preventDefault();
            busy(remove, async () => {
                const yes = await confirmDialog({
                    title: "Delete your account?",
                    message: "Your applications, templates, resumes and waiting emails are removed. This cannot be undone.",
                    confirmLabel: "Delete account", tone: "danger"
                });
                if (!yes) return;
                await post("auth/account/delete", { password: confirm.value });
                safety.clear();
                location.reload();
            });
        }
    },
        username(),
        field("Password, to delete this account", confirm),
        h("div", null, remove));

    return h("section", { class: "panel pad stack" }, header, changeForm, removeForm);
}

/** Which AI model to use, with whose key. Saved apart from the other settings so a key never enters a backup. */
function aiPanel() {
    let dirty = false;
    const provider = h("select", null);
    const key = h("input", { type: "password", autocomplete: "new-password", "data-1p-ignore": true, maxlength: 400 });
    const keyLink = h("a", { target: "_blank", rel: "noopener noreferrer" });
    const keyNote = h("span");
    const model = h("input", { type: "text", autocomplete: "off", spellcheck: "false", maxlength: 120 });
    const found = h("select", { hidden: true, "aria-label": "Models your key can use" });
    const about = h("textarea", {
        rows: 4, maxlength: 3000,
        placeholder: "3 years of Java and Spring Boot. Built payment APIs handling 2 million requests a day…"
    });
    const load = button("Load models", { icon: "download" });
    const save = button("Save", { kind: "btn--primary", type: "submit" });
    const remove = button("Remove key", { kind: "btn--quiet btn--danger-text" });
    const state = h("p", { class: "hint" });

    const chosen = () => aiView()?.providers.find((p) => p.id === provider.value);

    /** Shows the fields that the chosen provider needs. */
    function describe() {
        const p = chosen();
        const saved = aiView();
        const keyed = !!p && p.needsKey;
        key.closest(".field").hidden = !keyed;
        model.closest(".field").hidden = !p;
        load.hidden = !p;
        remove.hidden = !(saved && saved.keySet && provider.value === saved.provider);
        key.placeholder = saved && saved.keySet && provider.value === saved.provider
            ? "Saved. Type to replace it." : "Paste your API key";
        if (keyed) {
            keyLink.href = p.keyUrl;
            keyLink.textContent = "Get a " + p.label + " key";
        }
        keyNote.textContent = p && p.id === "GEMINI"
            ? " On the free tier, Google may use what you send to improve its products." : "";
        state.textContent = !saved ? ""
            : saved.ready ? "Connected to " + saved.providerLabel + " using " + saved.model + "."
                : saved.provider ? "Add a key and choose a model to finish." : "Not connected.";
    }

    function fill() {
        const view = aiView();
        if (!view) return;
        replace(provider, h("option", { value: "" }, "Off"),
            view.providers.map((p) => h("option", { value: p.id }, p.label)));
        provider.value = view.provider;
        model.value = view.model;
        about.value = view.about;
        key.value = "";
        describe();
    }

    const change = () => ({
        provider: provider.value,
        apiKey: key.value.trim() ? key.value.trim() : null,
        model: model.value.trim(),
        about: about.value
    });

    async function persist() {
        const view = await saveAi(change());
        dirty = false;
        fill();
        return view;
    }

    async function listModels() {
        const ids = await get("ai/models");
        replace(found, h("option", { value: "" }, "Pick from " + plural(ids.models.length, "model")),
            ids.models.map((id) => h("option", { value: id }, id)));
        found.hidden = false;
    }

    provider.addEventListener("change", () => {
        model.value = chosen()?.defaultModel || "";
        key.value = "";
        found.hidden = true;
        describe();
    });
    found.addEventListener("change", () => {
        if (!found.value) return;
        model.value = found.value;
        dirty = true;
    });
    load.addEventListener("click", () => busy(load, async () => {
        await persist();
        await listModels();
    }));
    remove.addEventListener("click", () => busy(remove, async () => {
        await saveAi({ apiKey: "" });
        dirty = false;
        fill();
        toast("API key removed");
    }));

    const modelField = field("Model", model);
    modelField.append(found);
    const panel = h("form", {
        class: "panel pad stack", id: "ai-settings",
        onInput: () => { dirty = true; },
        onSubmit: (e) => {
            e.preventDefault();
            busy(save, async () => {
                const view = await persist();
                if (view.provider && !view.ready) {
                    if (!view.model && view.keySet) await listModels();
                    toast(view.keySet ? "Choose a model to finish." : "Paste your API key to finish.", { tone: "error" });
                } else {
                    toast("AI assistant saved");
                }
            });
        }
    },
        h("header", null, h("h2", null, "AI assistant"),
            h("p", { class: "muted" }, "Optional. Connect your own model to write emails and coach you. "
            + (store.state.persistent ? "The key is stored encrypted" : "The key is kept in memory only")
            + " and never goes into a backup.")),
        h("div", { class: "grid-2" }, field("Provider", provider), field("API key", key)),
        h("p", { class: "hint" }, keyLink, keyNote),
        modelField,
        field("About you", about, "Skills, experience and results. The AI only states facts it finds here, in your title or in your template."),
        state,
        h("div", { class: "actions" }, save, load, remove));

    const off = onAiChange(() => {
        if (!panel.isConnected) off();
        else if (!dirty) fill();
    });
    fill();
    return panel;
}

/** Colour theme and light or dark, remembered by this browser. */
function appearancePanel() {
    const current = document.documentElement.dataset.accent;
    return h("section", { class: "panel pad stack" },
        h("header", null, h("h2", null, "Appearance"), h("p", { class: "muted" }, "Remembered on this device.")),
        h("div", { class: "swatches", role: "group", "aria-label": "Colour theme" },
            ACCENTS.map(([name, label]) => h("button", {
                type: "button", class: "swatch", dataset: { accent: name }, "aria-pressed": String(name === current),
                onClick: () => setAccent(name)
            }, h("i"), h("span", null, label)))),
        h("div", null, button("Switch light or dark", { icon: "sun", onClick: toggleTheme })));
}

export function mount(root, { user }) {
    const forms = [];

    /** A settings section that saves on its own and never overwrites what you are typing. */
    function section(title, intro, content, { read, fill, extra = [] }) {
        let dirty = false;
        const save = button("Save", { kind: "btn--primary", type: "submit" });
        const form = h("form", {
            class: "panel pad stack",
            onInput: () => { dirty = true; },
            onSubmit: (e) => {
                e.preventDefault();
                busy(save, async () => {
                    await put("settings", read());
                    dirty = false;
                    await refresh();
                    fill(store.state);
                    toast(title + " saved");
                });
            }
        },
            h("header", null, h("h2", null, title), h("p", { class: "muted" }, intro)),
            content,
            h("div", { class: "actions" }, save, extra));
        forms.push((state) => { if (!dirty) fill(state); });
        return form;
    }

    // ------------------------------------------------------------ email account
    const host = h("input", { type: "text", required: true, autocomplete: "off" });
    const port = h("input", { type: "number", min: 1, max: 65535, required: true });
    const security = select([["STARTTLS", "STARTTLS (usually port 587)"], ["SSL", "SSL/TLS (usually port 465)"],
        // Only the person who runs the server may send without encryption.
        ...(user.owner ? [["NONE", "None (local test server only)"]] : [])], "STARTTLS");
    const username = h("input", { type: "email", autocomplete: "off", required: true });
    const password = h("input", { type: "password", autocomplete: "new-password", "data-1p-ignore": true });
    security.addEventListener("change", () => {
        if (security.value === "SSL") port.value = 465;
        if (security.value === "STARTTLS") port.value = 587;
    });
    const testButton = button("Test connection", { icon: "check" });
    testButton.addEventListener("click", () => busy(testButton, async () => {
        await post("settings/test-connection");
        toast("Connected to your mail server. Ready to send.");
    }));

    const account = section("Email account",
        "Used to send. Changes apply to the very next email, with no restart.",
        [
            h("div", { class: "grid-2" }, field("Your email address", username),
                field("Email app password", password, "Not your sign-in password here. For Gmail, create one under Google Account, Security, App passwords. "
                    + (store.state.persistent ? "It is stored encrypted." : "It is kept in memory only."))),
            h("div", { class: "grid-3" }, field("Server", host), field("Port", port), field("Security", security))
        ],
        {
            read: () => ({
                smtp: {
                    host: host.value, port: Number(port.value), security: security.value,
                    username: username.value, password: password.value
                }
            }),
            fill: (state) => {
                const smtp = state.settings.smtp;
                host.value = smtp.host;
                port.value = smtp.port;
                security.value = smtp.security;
                username.value = smtp.username;
                password.value = "";
                password.placeholder = smtp.passwordSet ? "Saved. Type to replace it." : "Not set yet";
                setRequired(password, !smtp.passwordSet);
            },
            extra: [testButton]
        });

    // ------------------------------------------------------------ profile
    const profile = {
        name: h("input", { type: "text", required: true }),
        title: h("input", { type: "text" }),
        phone: h("input", { type: "tel" }),
        replyTo: h("input", { type: "email", placeholder: "Same as sender" }),
        linkedin: h("input", { type: "text", placeholder: "linkedin.com/in/…" }),
        github: h("input", { type: "text", placeholder: "github.com/…" }),
        portfolio: h("input", { type: "text" })
    };
    const bcc = checkbox("Send me a hidden copy of every email", false);
    const you = section("Your details", "These fill the placeholders in your templates.",
        [
            h("div", { class: "grid-2" },
                field("Name", profile.name), field("Title", profile.title),
                field("Phone", profile.phone), field("Reply-to address", profile.replyTo),
                field("LinkedIn", profile.linkedin), field("GitHub", profile.github),
                field("Portfolio", profile.portfolio)),
            bcc.el
        ],
        {
            read: () => ({
                profile: {
                    ...Object.fromEntries(Object.entries(profile).map(([k, el]) => [k, el.value])),
                    bccSelf: bcc.input.checked
                }
            }),
            fill: (state) => {
                Object.entries(profile).forEach(([k, el]) => { el.value = state.settings.profile[k] || ""; });
                bcc.input.checked = state.settings.profile.bccSelf;
            }
        });

    // ------------------------------------------------------------ rules
    const number = (min, max) => h("input", { type: "number", min, max, required: true });
    const rules = {
        followUpDays: number(1, 60),
        maxFollowUps: number(0, 5),
        dailyLimit: number(1, 500),
        pauseSeconds: number(2, 600)
    };
    const thread = checkbox("Send follow-ups as replies to the first email", true,
        "They appear in the same conversation in most mail apps.");
    const limits = section("Follow-ups and limits", "Gentle defaults keep your address out of spam folders.",
        [
            h("div", { class: "grid-2" },
                field("Remind me to follow up after (days)", rules.followUpDays),
                field("Follow-ups per application", rules.maxFollowUps),
                field("Most emails in 24 hours", rules.dailyLimit),
                field("Seconds between bulk emails", rules.pauseSeconds)),
            thread.el
        ],
        {
            read: () => ({
                rules: {
                    ...Object.fromEntries(Object.entries(rules).map(([k, el]) => [k, Number(el.value)])),
                    threadFollowUps: thread.input.checked
                }
            }),
            fill: (state) => {
                Object.entries(rules).forEach(([k, el]) => { el.value = state.settings.rules[k]; });
                thread.input.checked = state.settings.rules.threadFollowUps;
            }
        });

    // ------------------------------------------------------------ backup
    const download = button("Download backup", { icon: "download" });
    download.addEventListener("click", () => busy(download, async () => {
        const data = await get("backup?resumes=true");
        const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
        const link = h("a", { href: url, download: "hirepost-backup-" + new Date().toISOString().slice(0, 10) + ".json" });
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }));
    const file = h("input", { type: "file", accept: "application/json,.json", class: "sr-only", id: "backup-file" });
    file.addEventListener("change", async () => {
        const chosen = file.files[0];
        file.value = "";
        if (!chosen) return;
        try {
            const data = JSON.parse(await chosen.text());
            const report = await post("backup/restore", data);
            await refresh();
            toast("Restored " + plural(report.applications, "application") + " and " + plural(report.templates, "template"));
            report.notes.forEach((note) => toast(note, { tone: "error" }));
        } catch (error) {
            toast(error instanceof SyntaxError ? "That file is not valid JSON." : error.message, { tone: "error" });
        }
    });
    const keep = checkbox("Keep a safety copy in this browser", safety.enabled(),
        "If the service restarts, restore with one click. It holds recruiter details, so turn it off on a shared computer.");
    keep.input.addEventListener("change", () => {
        safety.setEnabled(keep.input.checked);
        if (keep.input.checked) safety.schedule(store.state, () => get("backup?resumes=false"));
        toast(keep.input.checked ? "Safety copy on" : "Safety copy removed from this browser");
    });
    const backup = h("section", { class: "panel pad stack" },
        h("header", null, h("h2", null, "Backup"),
            h("p", { class: "muted" }, store.state.persistent
            ? "Applications, templates, resumes and settings are saved in your database, encrypted. A backup is a copy you keep yourself. Passwords are never included."
            : "Applications, templates, resumes and settings are held in memory. A backup carries them across a restart. Passwords are never included.")),
        keep.el,
        h("div", { class: "actions" }, download, file,
            h("label", { for: "backup-file", class: "btn" }, icon("upload"), h("span", null, "Restore from file"))));

    root.append(h("div", { class: "settings" }, requiredNote(), account, aiPanel(), you, limits, appearancePanel(), backup,
        accountPanel(user)));

    return {
        update(state) {
            forms.forEach((apply) => apply(state));
        }
    };
}
