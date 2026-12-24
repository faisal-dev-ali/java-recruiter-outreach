/* "Write with AI": turns the details on screen into a subject and message the person can edit. */
import { h, replace, button, busy, icon, toast } from "../dom.js";
import { post } from "../api.js";
import { aiView, aiReady, onAiChange } from "../ai.js";

const TONES = [
    ["friendly", "Friendly", "Warm and friendly."],
    ["short", "Short", "Very short, under 90 words."],
    ["confident", "Confident", "Confident. Lead with my strongest experience."],
    ["formal", "Formal", "Formal and respectful."]
];

/**
 * @param read     returns the details to write from, or null (after saying why) if something is missing
 * @param current  returns { subject, body } as they read now, for "Improve"
 * @param apply    receives the draft
 * @param connect  called when there is no model yet
 * @param memory   keeps the job description and tone while the person moves around
 */
export function aiWriter({ read, current, apply, connect, memory, followUp = false }) {
    const box = h("section", { class: "ai-writer", "aria-label": "Write with AI" });
    memory.tone = memory.tone || "friendly";

    const description = h("textarea", {
        rows: 3, maxlength: 6000, value: memory.jobDescription || "",
        "aria-label": "Job description (optional)",
        placeholder: "Paste the job post here (optional) and the email is matched to it",
        onInput: (e) => { memory.jobDescription = e.target.value; }
    });
    const tones = h("div", { class: "chips", role: "group", "aria-label": "Tone" },
        TONES.map(([key, label]) => h("button", {
            type: "button", class: "chip", "aria-pressed": String(memory.tone === key),
            onClick: (e) => {
                memory.tone = key;
                [...tones.children].forEach((c) => c.setAttribute("aria-pressed", String(c === e.currentTarget)));
            }
        }, label)));

    const run = (control, improve) => busy(control, async () => {
        const details = read();
        if (!details) return;
        const now = improve ? current() : null;
        if (improve && !(now && now.body.trim())) {
            toast("There is no message to improve yet.", { tone: "error" });
            return;
        }
        const result = await post("ai/write", {
            ...details,
            followUp,
            jobDescription: followUp ? null : memory.jobDescription,
            instruction: TONES.find(([key]) => key === memory.tone)[2],
            subject: now ? now.subject : null,
            body: now ? now.body : null
        });
        if (!box.isConnected) return;
        apply(result);
        toast("Draft ready. Check every fact before you send it.");
    });
    const write = button(followUp ? "Write follow-up" : "Write draft", { kind: "btn--primary btn--small", icon: "sparkles" });
    write.addEventListener("click", () => run(write, false));
    const improve = button("Improve current wording", { kind: "btn--small" });
    improve.addEventListener("click", () => run(improve, true));

    function draw() {
        const view = aiView();
        const header = h("header", null, icon("sparkles"), h("h2", null, "Write with AI"),
            aiReady() && h("span", { class: "hint push" }, view.providerLabel + " · " + view.model));
        if (!aiReady()) {
            replace(box, header,
                h("p", { class: "hint" }, "Connect an AI model and get a tailored email in seconds."),
                h("div", null, button("Connect AI", { kind: "btn--small", icon: "key", onClick: connect })));
            return;
        }
        replace(box, header,
            !followUp && description,
            tones,
            h("div", { class: "row" }, write, improve),
            h("p", { class: "hint" }, "Sends the recipient's name, company, role, your details and this draft to "
                + view.providerLabel + ". Email addresses aren't sent."));
    }

    const off = onAiChange(() => {
        if (box.isConnected) draw();
        else off();
    });
    draw();
    return box;
}
