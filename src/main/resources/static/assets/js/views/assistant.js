/* The chat panel: built-in help that always works, and the connected AI for everything else. */
import { h, replace, button, busy, icon, toast, select, plural, relativeDay } from "../dom.js";
import { post } from "../api.js";
import { store } from "../store.js";
import { aiView, aiReady, saveAi, onAiChange } from "../ai.js";
import { APP_NAME } from "../chrome.js";
import { useDraft } from "./compose.js";

/* Answers that need no AI. */
const HELP = [
    [/gmail|app password|connect.*(email|mail)|smtp/i,
        "To send from Gmail: turn on 2-Step Verification in your Google Account, create an App password, then paste it in Settings under Email account and choose Test connection."],
    [/preview mode|live|really send|dry run/i,
        "In Preview mode nothing leaves the app, so you can try everything safely. Use the switch in the header to go Live once your email account is connected."],
    [/how.*follow.?up|reminder/i,
        "After you send, the app sets a reminder (5 days by default). Due follow-ups appear on Today, where you can send, snooze or mark that they replied. Change the timing in Settings."],
    [/bulk|csv|many/i,
        "Open Bulk send, upload or paste a CSV with name, email, company and role, check the rows, then start. Emails go out one by one with a pause between them."],
    [/back ?up|restart|lost|data/i,
        () => store.state.persistent
            ? "Your data is saved in your database, encrypted. You can also download a backup in Settings."
            : "Your data is kept in memory. Download a backup in Settings, or keep the browser safety copy on to restore with one click after a restart."],
    [/api key|connect.*ai|which ai|free/i,
        "Open Settings, AI assistant, pick a provider and paste its API key. Gemini and Groq offer free keys with daily limits."]
];

const history = [];
let shareApplications = true;
let conversation = 0;

/** Text only goes in as text nodes. Understands bullet lists and **bold**. */
function rich(text) {
    const inline = (line) => line.split(/\*\*(.+?)\*\*/g).map((part, i) => i % 2 ? h("strong", null, part) : part);
    const out = [];
    let list = null;
    let para = [];
    const flush = () => {
        if (para.length) out.push(h("p", null, para.flatMap((line, i) => i ? ["\n", ...inline(line)] : inline(line))));
        para = [];
    };
    text.split("\n").forEach((line) => {
        const bullet = line.match(/^\s*[-*•]\s+(.*)$/);
        if (bullet) {
            flush();
            if (!list) out.push(list = h("ul"));
            list.append(h("li", null, inline(bullet[1])));
            return;
        }
        list = null;
        if (line.trim()) para.push(line.replace(/^#+\s*/, ""));
        else flush();
    });
    flush();
    return out;
}

function draftIn(text) {
    const match = text.match(/^\W*Subject:\s*(.+?)\**\s*\n+([\s\S]+)$/im);
    return match ? { subject: match[1].trim(), body: match[2].trim() } : null;
}

/** Answers from the signed-in user's own data, without sending it anywhere. */
function dueSummary() {
    const due = store.state.apps.filter((a) => a.due);
    if (!due.length) {
        const next = store.state.apps.filter((a) => a.followUpAt && a.stage === "APPLIED")
            .sort((a, b) => a.followUpAt.localeCompare(b.followUpAt))[0];
        return next
            ? "Nothing is due. Your next follow-up is **" + next.companyName + "**, " + relativeDay(next.followUpAt) + "."
            : "Nothing is due. Send an application and I'll remind you when to follow up.";
    }
    return plural(due.length, "follow-up is", "follow-ups are") + " due:\n"
        + due.slice(0, 8).map((a) => "- **" + a.companyName + "**, " + a.recruiterName
            + " (emailed " + relativeDay(a.lastSentAt) + ")").join("\n")
        + "\nOpen Today to send them.";
}

export function createAssistant({ go, openSettings }) {
    let panel = null;
    let waiting = false;
    let lastFocus = null;

    const list = h("div", { class: "messages", role: "log", "aria-live": "polite", "aria-label": "Conversation" });
    const input = h("textarea", {
        rows: 1, maxlength: 4000, placeholder: "Ask about your job search", "aria-label": "Message"
    });
    const send = h("button", { type: "submit", class: "btn btn--primary", "aria-label": "Send" }, icon("send"));
    const share = h("input", { type: "checkbox", checked: shareApplications });
    const shareNote = h("small");
    share.addEventListener("change", () => { shareApplications = share.checked; });
    const provider = h("small");

    const composer = h("form", {
        class: "composer",
        onSubmit: (e) => {
            e.preventDefault();
            ask(input.value);
        }
    },
        h("div", { class: "composer-row" }, input, send),
        h("label", { class: "check" }, share, h("span", null, "Let the AI see my applications", shareNote)));
    input.addEventListener("keydown", (e) => {
        if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
            e.preventDefault();
            composer.requestSubmit();
        }
    });

    function suggestions() {
        const first = store.state.apps.find((a) => a.due) || store.state.apps[0];
        const role = store.state.apps.map((a) => a.jobTitle).find(Boolean);
        const ideas = ["Who should I follow up with?",
            first ? "Draft a follow-up for " + first.companyName : "Draft an application email",
            role ? "Interview questions for " + role + " roles" : "Interview questions to practise",
            "How do I connect Gmail?"];
        return h("div", { class: "suggestions" }, ideas.map((text) => h("button", {
            type: "button", class: "chip", onClick: () => ask(text)
        }, text)));
    }

    /** Lets someone paste a key right here instead of hunting for the setting. */
    function connectCard() {
        const view = aiView();
        if (!view || view.ready) return null;
        const choices = view.providers.filter((p) => p.needsKey);
        const chosen = choices.find((p) => p.id === view.provider) || choices[0];
        const picker = select(choices.map((p) => [p.id, p.label]), chosen.id, { "aria-label": "AI provider" });
        const key = h("input", { type: "password", required: true, autocomplete: "off", "data-1p-ignore": true,
            placeholder: "Paste your API key", "aria-label": "API key" });
        const link = h("a", { class: "link", target: "_blank", rel: "noopener noreferrer" });
        const point = () => {
            const p = choices.find((c) => c.id === picker.value);
            link.href = p.keyUrl;
            link.textContent = "Get a " + p.label + " key";
        };
        picker.addEventListener("change", point);
        point();
        const connect = button("Connect", { kind: "btn--primary", type: "submit", icon: "sparkles" });
        return h("form", {
            class: "connect-card",
            onSubmit: (e) => {
                e.preventDefault();
                busy(connect, async () => {
                    const next = await saveAi({ provider: picker.value, apiKey: key.value });
                    if (next.ready) toast(next.providerLabel + " connected");
                    else openSettings();
                });
            }
        },
            h("h3", null, "Connect an AI model"),
            h("p", { class: "hint" }, "Help with the app works now. For writing and coaching, add a key. "
                + (store.state && store.state.persistent ? "It is stored encrypted." : "It stays in memory only.")),
            picker, key, connect, link);
    }

    function bubble(turn) {
        if (turn.role === "user") return h("div", { class: "msg msg--user" }, turn.text);
        if (turn.role === "error") return h("div", { class: "msg msg--error" }, turn.text);
        const draft = draftIn(turn.text);
        const copy = button("Copy", { kind: "btn--small", icon: "copy" });
        copy.addEventListener("click", async () => {
            try {
                await navigator.clipboard.writeText(turn.text);
                toast("Copied");
            } catch (e) {
                toast("Your browser didn't allow copying. Select the text instead.", { tone: "error" });
            }
        });
        return h("div", { class: "msg msg--ai" }, rich(turn.text),
            !turn.local && h("div", { class: "msg-actions" }, copy, draft && button("Use in Compose", {
                kind: "btn--small btn--primary", icon: "compose",
                onClick: () => { close(); useDraft(draft.subject, draft.body); go("compose"); }
            })));
    }

    function draw() {
        const view = aiView();
        provider.textContent = view && view.ready ? view.providerLabel + " · " + view.model : "Built-in help";
        shareNote.textContent = aiReady()
            ? "Companies, roles, stages and first names go to " + view.providerLabel + ". Email addresses don't."
            : "Used once a model is connected.";
        replace(list,
            h("div", { class: "msg msg--ai" }, h("p", null,
                "Hi! I'm your " + APP_NAME + " copilot. Ask me about follow-ups, emails, interviews or how the app works.")),
            !history.length && suggestions(),
            history.map(bubble),
            waiting && h("div", { class: "typing", role: "status", "aria-label": "Writing" }, h("i"), h("i"), h("i")),
            !waiting && connectCard());
        send.disabled = waiting;
        list.scrollTop = list.scrollHeight;
    }

    /** Exchanges answered here are marked local: they can name people, so they are never sent on. */
    function answerHere(question, text) {
        history.push({ role: "user", text: question, local: true }, { role: "assistant", text, local: true });
        draw();
    }

    async function ask(text) {
        const question = text.trim();
        if (!question || waiting) return;
        input.value = "";

        if (/^(who|which)\b.*\bfollow|^what\b.*\bdue\b|what should i do today/i.test(question)
                || (!aiReady() && /plan my day/i.test(question))) {
            answerHere(question, dueSummary());
            return;
        }
        if (!aiReady()) {
            const known = HELP.find(([pattern]) => pattern.test(question));
            const answer = known && (typeof known[1] === "function" ? known[1]() : known[1]);
            answerHere(question, known ? answer
                : "I can answer questions about using the app right now. Connect an AI model below and I can also write emails and coach you for interviews.");
            return;
        }
        history.push({ role: "user", text: question });
        const mine = conversation;
        waiting = true;
        draw();
        let reply;
        try {
            const result = await post("ai/chat", {
                // The server reads the latest dozen; sending more would only grow the request.
                messages: history.filter((t) => !t.local && t.role !== "error").slice(-12)
                    .map(({ role, text: t }) => ({ role, text: t })),
                includeApplications: shareApplications
            });
            reply = { role: "assistant", text: result.reply };
        } catch (error) {
            reply = { role: "error", text: error.message };
        }
        waiting = false;
        if (mine === conversation) history.push(reply);
        if (panel) draw();
    }

    function onKey(e) {
        if (e.key === "Escape" && panel && !document.querySelector("dialog[open]")) close();
    }

    function open() {
        if (panel) {
            input.focus();
            return;
        }
        lastFocus = document.activeElement;
        panel = h("aside", { class: "copilot", "aria-label": "AI copilot" },
            h("div", { class: "copilot-head" },
                h("span", { class: "orb", "aria-hidden": "true" }, icon("sparkles")),
                h("div", { class: "grow" }, h("h2", null, "AI copilot"), provider),
                h("button", { type: "button", class: "icon-btn", "aria-label": "Clear conversation", title: "Clear conversation",
                    onClick: () => { history.length = 0; conversation++; draw(); } }, icon("trash")),
                h("button", { type: "button", class: "icon-btn copilot-close", "aria-label": "Close copilot", onClick: close }, icon("close"))),
            list,
            composer);
        document.body.append(panel);
        document.addEventListener("keydown", onKey);
        draw();
        if (window.matchMedia("(pointer: fine)").matches) input.focus();
    }

    function close() {
        if (!panel) return;
        panel.remove();
        panel = null;
        document.removeEventListener("keydown", onKey);
        if (lastFocus && lastFocus.isConnected) lastFocus.focus();
    }

    onAiChange(() => { if (panel) draw(); });

    return { open, close, toggle: () => (panel ? close() : open()), ask: (text) => { open(); ask(text); } };
}
