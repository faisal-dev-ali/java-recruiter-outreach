import { h, replace, button, busy, icon, select, shortDate, relativeDay, dateTime, plural } from "../dom.js";
import { badge, monogram, stateOf, STAGES } from "../common.js";
import { setStage } from "../actions.js";

const memory = { query: "", filter: "all", layout: "list" };

const FILTERS = [
    ["all", "All", () => true],
    ["due", "Follow-up due", (a) => a.due],
    ["sent", "Sent", (a) => a.firstSentAt && a.stage === "APPLIED"],
    ["waiting", "Waiting", (a) => a.scheduledAt || a.queued],
    ["failed", "Failed", (a) => a.status === "FAILED"],
    ["unsent", "Not sent", (a) => !a.firstSentAt && a.status !== "FAILED" && !a.scheduledAt && !a.queued],
    ["talking", "Got a reply", (a) => ["REPLIED", "INTERVIEW", "OFFER"].includes(a.stage)],
    ["closed", "Closed", (a) => ["REJECTED", "CLOSED"].includes(a.stage)]
];

/** Opens the next visit on the board, with nothing filtered out. */
export function showBoard() {
    Object.assign(memory, { layout: "board", filter: "all", query: "" });
}

export function mount(root, { go, openApplication }) {
    let latest = null;

    const search = h("input", {
        type: "search", placeholder: "Filter by company, person or note", value: memory.query,
        "aria-label": "Filter applications", class: "filter-input",
        onInput: (e) => { memory.query = e.target.value; draw(); }
    });
    const layout = h("div", { class: "segmented", role: "group", "aria-label": "Layout" },
        [["list", "List", "list"], ["board", "Board", "board"]].map(([key, label, glyph]) => h("button", {
            type: "button", dataset: { key }, "aria-pressed": String(memory.layout === key),
            onClick: () => {
                memory.layout = key;
                [...layout.children].forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.key === key)));
                draw();
            }
        }, icon(glyph), h("span", null, label))));
    const filters = h("div", { class: "chips", role: "group", "aria-label": "Show" });
    const results = h("div");

    root.append(
        h("div", { class: "toolbar" }, search, layout,
            h("a", { class: "btn push", href: "api/applications.csv", download: "applications.csv" },
                icon("download"), h("span", null, "Export CSV"))),
        filters,
        results);

    function matching() {
        const q = memory.query.trim().toLowerCase();
        return latest.apps.filter((a) => !q
            || [a.companyName, a.recruiterName, a.recruiterEmail, a.jobTitle, a.notes].join(" ").toLowerCase().includes(q));
    }

    const stageSelect = (app) => {
        const el = select(STAGES, app.stage, { "aria-label": "Stage for " + app.companyName, class: "stage-select" });
        el.addEventListener("click", (e) => e.stopPropagation());
        el.addEventListener("change", () => busy(el, () => setStage(app, el.value)));
        return el;
    };

    function next(app) {
        if (app.scheduledAt) return "Sends " + dateTime(app.scheduledAt);
        if (app.stage !== "APPLIED" || !app.followUpAt || app.status === "FAILED") return "";
        return app.due ? "Follow up now" : "Follow up " + relativeDay(app.followUpAt);
    }

    function list(apps) {
        return h("div", { class: "panel table", role: "table", "aria-label": "Applications" },
            h("div", { class: "tr th", role: "row" },
                ["Company", "Recruiter", "Status", "Stage", "Last emailed", "Next"].map((t) =>
                    h("span", { role: "columnheader" }, t))),
            apps.map((app) => h("div", {
                class: "tr", role: "row",
                onClick: (e) => { if (!e.target.closest("select, button, a")) openApplication(app.id); }
            },
                h("span", { role: "cell", class: "cell-company" }, monogram(app.companyName),
                    h("button", { type: "button", class: "plain", onClick: () => openApplication(app.id) },
                        h("strong", null, app.companyName),
                        app.jobTitle && h("small", null, app.jobTitle))),
                h("span", { role: "cell", class: "cell-person" }, h("span", null, app.recruiterName),
                    h("small", null, app.recruiterEmail)),
                h("span", { role: "cell", class: "cell-status" }, badge(app)),
                h("span", { role: "cell", class: "cell-stage" }, stageSelect(app)),
                h("span", { role: "cell", class: "cell-last" }, app.lastSentAt ? shortDate(app.lastSentAt) : "Not yet"),
                h("span", { role: "cell", class: "cell-next" + (app.due ? " bad" : "") }, next(app)))));
    }

    function board(apps) {
        return h("div", { class: "board" }, STAGES.map(([stage, label]) => {
            const cards = apps.filter((a) => a.stage === stage);
            const column = h("section", { class: "lane", "aria-label": label, dataset: { stage } },
                h("header", null, h("h2", null, label), h("span", { class: "tally" }, cards.length)),
                cards.map((app) => {
                    const card = h("button", {
                        type: "button", class: "card", draggable: "true", onClick: () => openApplication(app.id)
                    },
                        h("strong", null, app.companyName),
                        h("span", null, app.recruiterName),
                        h("span", { class: "card-foot" }, badge(app),
                            app.lastSentAt && h("small", null, relativeDay(app.lastSentAt))));
                    card.addEventListener("dragstart", (e) => {
                        e.dataTransfer.setData("text/plain", app.id);
                        e.dataTransfer.effectAllowed = "move";
                    });
                    return card;
                }));
            column.addEventListener("dragover", (e) => { e.preventDefault(); column.classList.add("over"); });
            column.addEventListener("dragleave", (e) => {
                if (!column.contains(e.relatedTarget)) column.classList.remove("over");
            });
            column.addEventListener("drop", (e) => {
                e.preventDefault();
                column.classList.remove("over");
                const app = latest.apps.find((a) => a.id === e.dataTransfer.getData("text/plain"));
                if (app && app.stage !== stage) busy(column, () => setStage(app, stage));
            });
            return column;
        }));
    }

    function draw() {
        if (!latest) return;
        const found = matching();
        const active = FILTERS.find(([key]) => key === memory.filter);
        filters.hidden = memory.layout === "board";
        replace(filters, FILTERS.map(([key, label, test]) => h("button", {
            type: "button", class: "chip", "aria-pressed": String(memory.filter === key),
            onClick: () => { memory.filter = key; draw(); }
        }, label, h("b", null, found.filter(test).length))));

        const shown = memory.layout === "board" ? found : found.filter(active[2]);
        if (!latest.apps.length) {
            replace(results, h("section", { class: "panel empty" },
                h("h2", null, "No applications yet"),
                h("p", { class: "muted" }, "Every email you send or save appears here with its history."),
                button("Write an email", { kind: "btn--primary", icon: "compose", onClick: () => go("compose") })));
        } else if (memory.layout === "board") {
            replace(results, board(shown));
        } else if (!shown.length) {
            replace(results, h("p", { class: "panel pad muted" }, "Nothing matches this filter."));
        } else {
            replace(results, list(shown));
        }
    }

    return {
        update(state) {
            latest = state;
            // Redrawing would close an open stage menu, so wait until it loses focus.
            if (results.contains(document.activeElement) && document.activeElement.tagName === "SELECT") {
                document.activeElement.addEventListener("blur", draw, { once: true });
                return;
            }
            draw();
        }
    };
}
