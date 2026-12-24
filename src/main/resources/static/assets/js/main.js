import { h, replace, icon, button, busy, toast, modal, confirmDialog, plural } from "./dom.js";
import { get, post, put, whenSignedOut, setAccount } from "./api.js";
import { store, subscribe, refresh, startPolling, stopPolling } from "./store.js";
import * as safety from "./safety.js";
import { mount as today } from "./views/today.js";
import { mount as compose } from "./views/compose.js";
import { mount as applications } from "./views/applications.js";
import { mount as bulk } from "./views/bulk.js";
import { mount as templates } from "./views/templates.js";
import { mount as resumes } from "./views/resumes.js";
import { mount as settings } from "./views/settings.js";
import { openApplication } from "./views/detail.js";
import { authScreen } from "./views/auth.js";
import { APP_NAME, siteHeader, siteFooter, toggleTheme, nextAccent } from "./chrome.js";
import { createAssistant } from "./views/assistant.js";
import { loadAi, aiView, onAiChange } from "./ai.js";

const ROUTES = {
    today: { title: "Today", nav: "Today", icon: "today", mount: today },
    compose: { title: "New email", nav: "Compose", icon: "compose", mount: compose },
    applications: { title: "Applications", nav: "Applications", icon: "list", mount: applications },
    bulk: { title: "Send to many", nav: "Bulk send", icon: "bulk", mount: bulk },
    templates: { title: "Templates", nav: "Templates", icon: "template", mount: templates },
    resumes: { title: "Resumes", nav: "Resumes", icon: "resume", mount: resumes },
    settings: { title: "Settings", nav: "Settings", icon: "settings", mount: settings }
};

const root = document.getElementById("app");
let view = null;
let shell = null;
let status = null;
let unsubscribe = null;
let assistant = null;

const routeName = () => {
    const name = location.hash.replace(/^#\/?/, "").split("?")[0];
    return ROUTES[name] ? name : "today";
};

export function go(name) {
    if (routeName() === name && location.hash) render();
    else location.hash = "#/" + name;
}

// ---------------------------------------------------------------- AI and mode

/** Opens Settings at the AI section. */
function openAiSettings() {
    go("settings");
    // The page draws on the hashchange event, which runs before this timer.
    setTimeout(() => document.getElementById("ai-settings")?.scrollIntoView({ block: "start" }), 50);
}

async function toggleMode() {
    const state = store.state;
    if (state.dryRun) {
        if (!state.smtpReady) {
            toast("Add your email account first, then switch to live.", { tone: "error" });
            go("settings");
            return;
        }
        const waiting = state.apps.filter((a) => a.scheduledAt || a.queued).length;
        const yes = await confirmDialog({
            title: "Switch to live sending?",
            message: "Emails will really be sent from " + state.settings.smtp.username + "."
                + (waiting ? " " + plural(waiting, "waiting email") + " will send for real." : ""),
            confirmLabel: "Go live"
        });
        if (!yes) return;
    }
    await put("settings", { dryRun: !state.dryRun });
    await refresh();
    toast(store.state.dryRun ? "Preview mode. Nothing will be sent." : "Live mode. Emails are sent for real.");
}

// ---------------------------------------------------------------- command palette

function openPalette() {
    if (document.querySelector("dialog.palette")) return;
    const commands = [
        { label: "Write a new email", run: () => go("compose") },
        ...Object.entries(ROUTES).map(([key, r]) => ({ label: "Go to " + r.nav, run: () => go(key) })),
        { label: "Ask the AI copilot", run: () => assistant.open() },
        { label: "Change colour theme", run: nextAccent },
        { label: "Switch light or dark theme", run: toggleTheme },
        { label: "Switch preview or live mode", run: toggleMode },
        ...store.state.apps.map((a) => ({
            label: a.companyName + ", " + a.recruiterName,
            hint: a.recruiterEmail,
            run: () => openApplication(a.id)
        }))
    ];
    const input = h("input", {
        type: "search", placeholder: "Search companies, people or actions", "aria-label": "Search",
        autocomplete: "off"
    });
    const list = h("ul", { class: "palette-list", role: "listbox" });
    let matches = [];
    let cursor = 0;
    let view;

    const choose = (command) => {
        view.close();
        command.run();
    };
    const draw = () => {
        const q = input.value.trim().toLowerCase();
        matches = commands.filter((c) => (c.label + " " + (c.hint || "")).toLowerCase().includes(q)).slice(0, 9);
        cursor = Math.min(cursor, Math.max(matches.length - 1, 0));
        replace(list, matches.length
            ? matches.map((c, i) => h("li", null, h("button", {
                type: "button", role: "option", "aria-selected": String(i === cursor), onClick: () => choose(c)
            }, h("span", null, c.label), c.hint && h("small", null, c.hint))))
            : h("li", { class: "muted pad" }, "Nothing matches."));
    };
    input.addEventListener("input", () => { cursor = 0; draw(); });
    input.addEventListener("keydown", (e) => {
        if (e.key === "ArrowDown" || e.key === "ArrowUp") {
            e.preventDefault();
            cursor = (cursor + (e.key === "ArrowDown" ? 1 : -1) + matches.length) % (matches.length || 1);
            draw();
        } else if (e.key === "Enter" && matches[cursor]) {
            e.preventDefault();
            choose(matches[cursor]);
        }
    });
    draw();
    view = modal({ title: "Jump to", className: "palette", body: [input, list] });
    input.focus();
}

document.addEventListener("keydown", (e) => {
    if (!store.state) return;
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        openPalette();
        return;
    }
    const typing = e.target.closest && e.target.closest("input, textarea, select, dialog");
    if (!typing && !e.ctrlKey && !e.metaKey && !e.altKey && e.key === "n") {
        e.preventDefault();
        go("compose");
    }
});

// ---------------------------------------------------------------- shell

const accentButton = () => h("button", {
    type: "button", class: "icon-btn accent-btn", "aria-label": "Change colour theme", title: "Change colour theme",
    onClick: nextAccent
}, icon("palette"));

const themeButton = () => h("button", {
    type: "button", class: "icon-btn theme-btn", "aria-label": "Switch light or dark theme",
    title: "Switch light or dark theme", onClick: toggleTheme
}, h("span", { class: "only-light" }, icon("moon")), h("span", { class: "only-dark" }, icon("sun")));

function buildShell() {
    const links = {};
    const nav = h("nav", { class: "nav", "aria-label": "Sections" },
        Object.entries(ROUTES).map(([key, route]) => {
            const count = h("span", { class: "nav-count" });
            const link = h("a", { href: "#/" + key, class: "nav-link nav-" + key },
                icon(route.icon), h("span", { class: "nav-text" }, route.nav), count);
            links[key] = { link, count };
            return link;
        }));

    const mode = h("button", { type: "button", class: "mode", onClick: () => busy(mode, toggleMode) });
    const theme = themeButton();

    const title = h("h1", null);
    const search = h("button", { type: "button", class: "search-btn", onClick: openPalette },
        icon("search"), h("span", null, "Search"), h("kbd", null, /Mac/.test(navigator.platform) ? "⌘ K" : "Ctrl K"));
    const newEmail = button("New email", { kind: "btn--primary compose-cta", icon: "plus", onClick: () => go("compose") });
    const signOut = h("button", {
        type: "button", class: "icon-btn sign-out", "aria-label": "Sign out", title: "Sign out"
    }, icon("logout"));
    signOut.addEventListener("click", () => busy(signOut, async () => {
        await post("auth/logout");
        reload();
    }));
    const { name, email } = status.user;
    const who = name || email.split("@")[0];
    const account = h("div", { class: "account" },
        h("a", { class: "avatar", href: "#/settings", title: email, "aria-label": "Your account" }, who.slice(0, 1).toUpperCase()),
        h("a", { class: "account-text", href: "#/settings", title: email },
            h("strong", null, who), h("small", null, email)),
        signOut);

    const notices = h("div", { class: "notices" });
    const main = h("main", { id: "main", class: "main", tabindex: "-1" });
    const askAi = button("Ask AI", { kind: "ask-ai", icon: "sparkles", onClick: () => assistant.toggle() });
    const aiCard = h("div", { class: "ai-card" });
    const page = h("div", { class: "page" }, h("div", { class: "topbar" }, title), notices, main);

    replace(root, h("div", { class: "frame has-tabs" },
        siteHeader("#/today", search, askAi, mode, accentButton(), theme, account),
        h("div", { class: "shell" },
            h("aside", { class: "rail" }, newEmail, nav, aiCard),
            page),
        h("button", { type: "button", class: "fab", "aria-label": "Ask the AI copilot", onClick: () => assistant.toggle() },
            icon("sparkles")),
        siteFooter()));

    return { links, mode, title, notices, main, page, aiCard };
}

function drawAiCard() {
    if (!shell) return;
    const view = aiView();
    const ready = view && view.ready;
    replace(shell.aiCard,
        h("strong", null, icon("sparkles"), ready ? "Copilot ready" : "AI copilot"),
        h("p", null, ready ? "Using " + view.providerLabel + " to draft and coach."
            : "Connect Gemini, Claude, Groq or OpenAI to draft emails for you."),
        ready ? button("Open chat", { kind: "btn--small btn--block", onClick: () => assistant.open() })
            : button("Connect AI", { kind: "btn--small btn--block", onClick: openAiSettings }));
}

function drawNotices() {
    const state = store.state;
    const offer = safety.current();
    const items = [];

    if (store.offline) {
        items.push(h("div", { class: "notice notice--error" }, icon("alert"),
            h("p", null, "Can't reach the service. Changes are paused until it is back.")));
    }
    if (offer) {
        const restore = button("Restore", { kind: "btn--primary btn--small" });
        restore.addEventListener("click", () => busy(restore, async () => {
            const report = await post("backup/restore", offer.copy);
            safety.resolved();
            await refresh();
            toast("Restored " + plural(report.applications, "application"));
            report.notes.forEach((note) => toast(note, { tone: "error" }));
            render();
        }));
        items.push(h("div", { class: "notice notice--info" }, icon("download"),
            h("p", null, "The service restarted and lost its memory. This browser still has "
                + (offer.missing ? plural(offer.missing, "application") : "your templates") + "."),
            restore,
            button("Discard", {
                kind: "btn--quiet btn--small",
                onClick: async () => {
                    const yes = await confirmDialog({
                        title: "Discard the browser copy?",
                        message: "This cannot be undone.",
                        confirmLabel: "Discard", tone: "danger"
                    });
                    if (yes) { safety.clear(); drawNotices(); }
                }
            })));
    }
    const queue = state.queue;
    if (queue.running) {
        const stop = button("Stop", { kind: "btn--small" });
        stop.addEventListener("click", () => busy(stop, async () => { await post("queue/cancel"); await refresh(); }));
        const bar = h("progress", { max: queue.total || 1, value: queue.done, "aria-label": "Sending progress" });
        items.push(h("div", { class: "notice notice--info" }, icon("clock"),
            h("p", null, "Sending " + queue.done + " of " + queue.total + ". Pauses between emails are intentional."),
            bar, stop));
    }
    replace(shell.notices, items);
}

function drawChrome() {
    const state = store.state;
    const due = state.apps.filter((a) => a.due || a.status === "FAILED").length;
    shell.links.today.count.textContent = due || "";
    shell.links.applications.count.textContent = state.apps.length || "";
    shell.links.applications.count.classList.add("quiet");

    shell.mode.classList.toggle("is-live", !state.dryRun);
    replace(shell.mode,
        h("span", { class: "switch", "aria-hidden": "true" }, h("i")),
        h("span", { class: "mode-text" },
            h("strong", null, state.dryRun ? "Preview" : "Live", state.dryRun && h("span", { class: "wide" }, " mode")),
            h("small", null, state.dryRun ? "Nothing is sent" : "Emails really send")));
    shell.mode.setAttribute("aria-label", state.dryRun ? "Preview mode. Switch to live" : "Live. Switch to preview mode");
    document.body.classList.toggle("is-preview", state.dryRun);
}

function render() {
    const name = routeName();
    const route = ROUTES[name];
    Object.entries(shell.links).forEach(([key, { link }]) => {
        if (key === name) link.setAttribute("aria-current", "page");
        else link.removeAttribute("aria-current");
    });
    shell.title.textContent = route.title;
    document.title = route.title + " · " + APP_NAME;
    replace(shell.main);
    shell.main.dataset.view = name;
    shell.page.classList.toggle("is-today", name === "today");
    view = route.mount(shell.main, {
        go, openApplication, user: status.user, assistant, openAiSettings
    }) || {};
    if (view.update) view.update(store.state);
    window.scrollTo(0, 0);
}

// ---------------------------------------------------------------- start

/** A screen without the app around it: same header and footer, one thing in the middle. */
function gate(content) {
    stopPolling();
    shell = null;
    replace(root, h("div", { class: "frame" },
        siteHeader(null, accentButton(), themeButton()),
        h("main", { class: "gate" }, content),
        siteFooter()));
}

/** A full reload drops everything the last person typed or loaded. */
function reload() {
    history.replaceState(null, "", "#/today");
    location.reload();
}

async function start() {
    try {
        status = await get("auth/status");
    } catch (error) {
        gate(h("div", { class: "gate-card" },
            h("h1", null, "Can't reach the service"),
            h("p", { class: "muted" }, error.message),
            button("Try again", { kind: "btn--primary", onClick: start })));
        return;
    }
    if (!status.signedIn) {
        document.title = "Sign in · " + APP_NAME;
        gate(authScreen(status, reload));
        return;
    }
    setAccount(status.user.email);
    safety.use(status.user.email, status.user.owner);
    stopPolling();
    assistant = createAssistant({ go, openSettings: openAiSettings });
    shell = buildShell();
    if (unsubscribe) unsubscribe();
    onAiChange(drawAiCard);
    await Promise.all([refresh(), loadAi().catch((error) => toast(error.message, { tone: "error" }))]);
    drawAiCard();
    drawChrome();
    drawNotices();
    render();
    unsubscribe = subscribe(() => {
        if (!shell) return;
        drawChrome();
        drawNotices();
        if (view && view.update) view.update(store.state);
    });
    startPolling();
}

whenSignedOut(() => location.reload());
// A page change before the first load finishes is picked up by start() itself.
window.addEventListener("hashchange", () => { if (shell && store.state) render(); });
start();
