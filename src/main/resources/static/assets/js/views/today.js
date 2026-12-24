import { h, s, replace, button, busy, icon, plural, relativeDay, dateTime, shortDate } from "../dom.js";
import { monogram, firstName } from "../common.js";
import { followUp, followUpAllDue, retry, sendNow, snooze, cancelWaiting, setStage } from "../actions.js";
import { showBoard } from "./applications.js";

let chartAsTable = false;

const RING = 2 * Math.PI * 62;

export function mount(root, { go, openApplication, assistant }) {
    const setup = h("div");
    const queue = h("div", { class: "column" });
    const insights = h("div", { class: "column" });
    const stats = h("div", { class: "stats" });
    const pipeline = h("section", { class: "panel pipeline" });

    // The hero stays in place between refreshes, so its ring only animates when the number changes.
    const greeting = h("p", { class: "display" });
    const summary = h("p", { class: "sub" });
    const heroActions = h("div", { class: "row" });
    const rateText = h("strong", null, "0%");
    const arc = s("circle", { class: "value-ring", cx: 74, cy: 74, r: 62, "stroke-dasharray": RING, "stroke-dashoffset": RING });
    const hero = h("section", { class: "welcome" },
        h("div", null, greeting, summary, heroActions),
        h("div", { class: "ring" },
            s("svg", { viewBox: "0 0 148 148", "aria-hidden": "true" },
                s("circle", { class: "track-ring", cx: 74, cy: 74, r: 62 }), arc),
            h("div", null, rateText, h("span", null, "reply rate"))));
    root.append(hero, setup, stats, pipeline, h("div", { class: "split split--today" }, queue, insights));

    const act = (label, run, kind = "btn--small") => {
        const el = button(label, { kind });
        el.addEventListener("click", () => busy(el, run));
        return el;
    };

    const row = (app, meta, actions) => h("li", { class: "task" },
        monogram(app.companyName),
        h("button", { type: "button", class: "task-main", onClick: () => openApplication(app.id) },
            h("strong", null, app.companyName),
            h("span", null, app.recruiterName + (app.jobTitle ? ", " + app.jobTitle : "")),
            h("small", { class: app.status === "FAILED" ? "bad" : "" }, meta)),
        h("div", { class: "task-actions" }, actions));

    const group = (title, items, extra) => items.length
        ? h("section", { class: "panel" },
            h("header", { class: "panel-head" }, h("h2", null, title), h("span", { class: "tally" }, items.length), extra),
            h("ul", { class: "tasks" }, items))
        : null;

    function drawQueue(state) {
        const apps = state.apps;
        const due = apps.filter((a) => a.due).sort((a, b) => a.followUpAt.localeCompare(b.followUpAt));
        const failed = apps.filter((a) => a.status === "FAILED" && !a.queued && !a.scheduledAt);
        const waiting = apps.filter((a) => a.scheduledAt || a.queued)
            .sort((a, b) => String(a.scheduledAt || "").localeCompare(String(b.scheduledAt || "")));
        const unsent = apps.filter((a) => !a.firstSentAt && !a.scheduledAt && !a.queued
            && (a.status === "PENDING" || a.status === "DRY_RUN"));

        const groups = [
            group("Follow-ups due", due.map((a) => row(a,
                "Last emailed " + relativeDay(a.lastSentAt), [
                    act("Follow up", () => followUp(a, openApplication), "btn--primary btn--small"),
                    act("Snooze", () => snooze(a)),
                    act("They replied", () => setStage(a, "REPLIED"), "btn--quiet btn--small")
                ])),
            due.length > 1 && act("Follow up all", () => followUpAllDue(due), "btn--small push")),
            group("Failed to send", failed.map((a) => row(a, a.details, [
                act("Retry", () => retry(a, openApplication), "btn--primary btn--small")
            ]))),
            group("Waiting to send", waiting.map((a) => row(a,
                a.queued ? "In the queue" : "Goes out " + dateTime(a.scheduledAt),
                [act("Cancel", () => cancelWaiting(a))]))),
            group("Saved, not sent", unsent.slice(0, 6).map((a) => row(a,
                a.status === "DRY_RUN" ? "Previewed " + relativeDay(a.updatedAt) : "Draft from " + shortDate(a.createdAt),
                [act(state.dryRun ? "Preview again" : "Send now", () => sendNow(a, openApplication))])),
            unsent.length > 6 && h("a", { class: "push link", href: "#/applications" }, "See all"))
        ].filter(Boolean);

        if (!groups.length) {
            const nextDue = apps.filter((a) => a.followUpAt && a.stage === "APPLIED")
                .sort((a, b) => a.followUpAt.localeCompare(b.followUpAt))[0];
            groups.push(h("section", { class: "panel empty" },
                h("h2", null, apps.length ? "All caught up" : "Send your first application"),
                h("p", { class: "muted" }, apps.length
                    ? (nextDue ? "Next follow-up is " + nextDue.companyName + ", " + relativeDay(nextDue.followUpAt) + "."
                        : "Nothing is waiting on you.")
                    : "Write one email, or add the ones you have already sent so you get follow-up reminders."),
                h("div", { class: "row" },
                    button("New email", { kind: "btn--primary", icon: "compose", onClick: () => go("compose") }),
                    button("Send to many", { icon: "bulk", onClick: () => go("bulk") }))));
        }
        replace(queue, groups);
    }

    function drawSetup(state) {
        if (state.smtpReady || !state.settings) {
            replace(setup);
            return;
        }
        const step = (done, title, text, label, route) => h("li", { class: done ? "done" : "" },
            h("div", null, h("strong", null, title), h("span", null, text)),
            done ? h("span", { class: "done-mark" }, icon("check"), "Done")
                : button(label, { kind: "btn--small", onClick: () => go(route) }));
        replace(setup, h("section", { class: "panel setup" },
            h("header", { class: "panel-head" }, h("h2", null, "Finish setting up to send for real")),
            h("ol", null,
                step(false, "Connect your email", "Paste a Google App Password. No restart needed.",
                    "Open settings", "settings"),
                step(state.resumes.length > 0, "Check your resume", state.resumes.length
                    ? state.resumes.find((r) => r.preferred)?.fileName || state.resumes[0].fileName
                    : "Upload a PDF.", "Upload", "resumes"),
                step(false, "Email yourself a test", "See exactly what a recruiter will receive.",
                    "Write a test", "compose"))));
    }

    // ------------------------------------------------------------ activity chart

    function lastDays(state, count) {
        const days = [];
        for (let i = count - 1; i >= 0; i--) {
            const date = new Date();
            date.setHours(0, 0, 0, 0);
            date.setDate(date.getDate() - i);
            days.push({ date, first: 0, follow: 0 });
        }
        state.activity.forEach((mark) => {
            const at = new Date(mark.at);
            at.setHours(0, 0, 0, 0);
            const day = days.find((d) => d.date.getTime() === at.getTime());
            if (day) day[mark.followUp ? "follow" : "first"]++;
        });
        return days;
    }

    function chart(days) {
        const width = 360, height = 150, left = 24, bottom = 20, top = 8;
        const peak = Math.max(4, ...days.map((d) => d.first + d.follow));
        const max = Math.ceil(peak / 4) * 4;
        const step = (width - left) / days.length;
        const bar = Math.min(16, step - 6);
        const y = (v) => top + (height - top - bottom) * (1 - v / max);
        const tip = h("div", { class: "tip", hidden: true });
        const svg = s("svg", {
            viewBox: "0 0 " + width + " " + height, role: "img",
            "aria-label": "Emails sent per day over the last 14 days"
        });
        [0, max / 2, max].forEach((v) => svg.append(
            s("line", { x1: left, x2: width, y1: y(v), y2: y(v), class: v ? "grid" : "axis" }),
            s("text", { x: left - 6, y: y(v) + 3.500, class: "tick", "text-anchor": "end" }, String(v))));

        // A bar segment with only its top corners rounded.
        const segment = (x, from, to, series, rounded) => {
            const y1 = y(to), y2 = y(from);
            const r = rounded ? Math.min(4, (y2 - y1) / 2, bar / 2) : 0;
            return s("path", {
                class: "series-" + series,
                d: `M${x} ${y2}V${y1 + r}q0 ${-r} ${r} ${-r}H${x + bar - r}q${r} 0 ${r} ${r}V${y2}Z`
            });
        };

        days.forEach((day, i) => {
            const x = left + i * step + (step - bar) / 2;
            if (day.first) svg.append(segment(x, 0, day.first, 1, !day.follow));
            if (day.follow) {
                const gap = day.first ? (2 * max) / (height - top - bottom) : 0;
                svg.append(segment(x, day.first + gap, day.first + Math.max(day.follow, gap * 1.500), 2, true));
            }
            if ((days.length - 1 - i) % 2 === 0) {
                svg.append(s("text", { x: x + bar / 2, y: height - 5, class: "tick", "text-anchor": "middle" },
                    String(day.date.getDate())));
            }
            const hit = s("rect", { x: left + i * step, y: top, width: step, height: height - top - bottom, class: "hit" });
            hit.addEventListener("pointerenter", () => {
                tip.hidden = false;
                replace(tip, h("strong", null, shortDate(day.date)),
                    h("span", null, plural(day.first, "application")),
                    h("span", null, plural(day.follow, "follow-up")));
                tip.style.left = Math.min(72, Math.max(2, ((left + i * step) / width) * 100 - 10)) + "%";
            });
            hit.addEventListener("pointerleave", () => { tip.hidden = true; });
            svg.append(hit);
        });
        return h("div", { class: "chart" }, svg, tip);
    }

    function table(days) {
        const active = days.filter((d) => d.first || d.follow).reverse();
        return h("table", { class: "mini-table" },
            h("thead", null, h("tr", null, h("th", null, "Day"), h("th", null, "Applications"),
                h("th", null, "Follow-ups"))),
            h("tbody", null, active.length
                ? active.map((d) => h("tr", null, h("td", null, shortDate(d.date)), h("td", null, d.first),
                    h("td", null, d.follow)))
                : h("tr", null, h("td", { colspan: 3 }, "Nothing sent in the last 14 days."))));
    }

    const REPLIED = ["REPLIED", "INTERVIEW", "OFFER", "REJECTED"];

    function figures(state) {
        const sent = state.apps.filter((a) => a.firstSentAt);
        const count = (stage) => sent.filter((a) => a.stage === stage).length;
        const answered = sent.filter((a) => REPLIED.includes(a.stage)).length;
        return { sent, count, answered, rate: sent.length ? answered / sent.length : 0 };
    }

    function drawHero(state) {
        const hour = new Date().getHours();
        const hello = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
        const due = state.apps.filter((a) => a.due);
        const failed = state.apps.filter((a) => a.status === "FAILED").length;
        const parts = [];
        if (due.length) parts.push(plural(due.length, "follow-up is", "follow-ups are") + " due");
        if (failed) parts.push(plural(failed, "email") + " failed to send");
        greeting.textContent = hello + ", " + firstName(state.settings.profile.name) + ".";
        summary.textContent = parts.length ? parts.join(" and ") + "."
            : state.apps.length ? "Nothing is overdue. A good day to send one more."
                : "Your next job starts with one good email.";
        replace(heroActions,
            due.length
                ? button("Follow up " + (due.length === 1 ? due[0].companyName : due.length + " now"), {
                    kind: "btn--light", icon: "send",
                    onClick: () => due.length === 1 ? followUp(due[0], openApplication) : followUpAllDue(due)
                })
                : button("New email", { kind: "btn--light", icon: "compose", onClick: () => go("compose") }),
            button("Plan my day with AI", { icon: "sparkles", onClick: () => assistant.ask("Plan my day") }));

        const { rate } = figures(state);
        rateText.textContent = Math.round(rate * 100) + "%";
        arc.setAttribute("stroke-dashoffset", RING * (1 - rate));
        arc.style.visibility = rate ? "visible" : "hidden";
    }

    function drawStats(state) {
        const { sent, count, answered } = figures(state);
        const stat = (value, label, glyph, tint) => {
            const el = h("div", { class: "stat" }, h("i", null, icon(glyph)),
                h("div", null, h("strong", null, value), h("span", null, label)));
            el.style.setProperty("--tint", tint);
            return el;
        };
        replace(stats,
            stat(sent.length, "Applications sent", "send", "var(--applied)"),
            stat(answered, "Replies", "reply", "var(--replied)"),
            stat(count("INTERVIEW"), "Interviews", "people", "var(--interview)"),
            stat(state.sentLast24h + "/" + state.settings.rules.dailyLimit, "Sent in 24 h", "clock", "var(--offer)"));
    }

    /** Where every sent application stands on the road to an offer. */
    function drawPipeline(state) {
        const { sent, count } = figures(state);
        const stages = [
            ["APPLIED", "Waiting for a reply", "var(--applied)"],
            ["REPLIED", "Replied", "var(--replied)"],
            ["INTERVIEW", "Interview", "var(--interview)"],
            ["OFFER", "Offer", "var(--offer)"]
        ];
        const open = () => {
            showBoard();
            go("applications");
        };
        const ended = count("REJECTED") + count("CLOSED");
        replace(pipeline,
            h("header", { class: "panel-head" }, h("h2", null, "Road to an offer"),
                ended ? h("span", { class: "muted push" }, ended + " closed or rejected") : null),
            h("ol", null, stages.map(([key, label, tint]) => {
                const n = count(key);
                const fill = h("i");
                fill.style.width = (sent.length ? (n / sent.length) * 100 : 0) + "%";
                const item = h("li", null, h("button", { type: "button", onClick: open, title: "Open the board" },
                    h("strong", null, n), h("span", null, label), h("span", { class: "bar" }, fill)));
                item.style.setProperty("--tint", tint);
                return item;
            })));
    }

    function drawActivity(state) {
        const days = lastDays(state, 14);
        const total = days.reduce((n, d) => n + d.first + d.follow, 0);
        const toggle = h("button", {
            type: "button", class: "link push",
            onClick: () => { chartAsTable = !chartAsTable; drawActivity(state); }
        }, chartAsTable ? "Show chart" : "Show table");

        replace(insights,
            h("section", { class: "panel" },
                h("header", { class: "panel-head" }, h("h2", null, "Last 14 days"), toggle),
                h("div", { class: "pad" },
                    h("div", { class: "legend" },
                        h("span", null, h("i", { class: "key key-1" }), "Applications"),
                        h("span", null, h("i", { class: "key key-2" }), "Follow-ups"),
                        h("span", { class: "muted push" }, plural(total, "email"))),
                    chartAsTable ? table(days) : chart(days))));
    }

    return {
        update(state) {
            drawHero(state);
            drawSetup(state);
            drawStats(state);
            drawPipeline(state);
            drawQueue(state);
            drawActivity(state);
        }
    };
}
