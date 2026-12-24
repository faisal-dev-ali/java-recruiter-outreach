import { h } from "./dom.js";

export const STAGES = [
    ["APPLIED", "Applied"],
    ["REPLIED", "Replied"],
    ["INTERVIEW", "Interview"],
    ["OFFER", "Offer"],
    ["REJECTED", "Rejected"],
    ["CLOSED", "Closed"]
];

export const stageLabel = (stage) => (STAGES.find(([k]) => k === stage) || [stage, stage])[1];

/** The one label that describes what an application is doing right now. */
export function stateOf(app) {
    if (app.busy) return { key: "waiting", label: "Sending" };
    if (app.queued) return { key: "waiting", label: "In queue" };
    if (app.scheduledAt) return { key: "waiting", label: "Scheduled" };
    if (app.status === "FAILED") return { key: "failed", label: "Failed" };
    if (app.status === "PENDING") return { key: "draft", label: "Draft" };
    if (app.status === "DRY_RUN") return { key: "draft", label: "Previewed" };
    if (app.due) return { key: "due", label: "Follow-up due" };
    if (app.followUpCount > 0) return { key: "sent", label: "Followed up" };
    return { key: "sent", label: "Sent" };
}

export function badge(app) {
    const state = stateOf(app);
    return h("span", { class: "badge badge--" + state.key }, state.label);
}

/** First letters of the company on a tinted square; the tint is stable per company. */
export function monogram(name) {
    let hash = 0;
    for (const c of name || "?") hash = (hash * 31 + c.codePointAt(0)) % 360;
    const letters = (name || "?").split(/\s+/).filter(Boolean).slice(0, 2).map((w) => [...w][0]).join("");
    const el = h("span", { class: "monogram", "aria-hidden": "true" }, letters.toUpperCase());
    el.style.setProperty("--hue", hash);
    return el;
}

export const firstName = (name) => (name || "").trim().split(/\s+/)[0] || "";
