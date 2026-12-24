import { h, replace, button, busy, icon, toast, confirmDialog, field, checkbox, debounce, plural, requiredNote, valid } from "../dom.js";
import { post } from "../api.js";
import { store, refresh } from "../store.js";

const memory = { text: "", templateId: "", resumeId: "" };

/** Splits one line on commas, tabs or semicolons, respecting "quoted, values". */
function cells(line) {
    const out = [];
    let value = "";
    let quoted = false;
    for (let i = 0; i < line.length; i++) {
        const c = line[i];
        if (quoted) {
            if (c === '"' && line[i + 1] === '"') { value += '"'; i++; }
            else if (c === '"') quoted = false;
            else value += c;
        } else if (c === '"' && value.trim() === "") { quoted = true; value = ""; }
        else if (c === "," || c === "\t" || c === ";") { out.push(value.trim()); value = ""; }
        else value += c;
    }
    out.push(value.trim());
    return out;
}

/** Accepts a header row, or finds the email and reads the rest as name, company, role. */
export function parseRows(text) {
    const lines = text.split(/\r?\n/).filter((l) => l.trim());
    if (!lines.length) return [];
    const first = cells(lines[0]).map((c) => c.toLowerCase());
    let columns = null;
    if (!lines[0].includes("@") && first.some((c) => c.includes("mail"))) {
        const find = (...names) => first.findIndex((c) => names.some((n) => c.includes(n)));
        columns = {
            recruiterEmail: find("mail"),
            companyName: find("company", "organi"),
            jobTitle: find("role", "title", "position"),
            recruiterName: first.findIndex((c) => (c.includes("name") && !c.includes("company")) || c === "recruiter")
        };
        lines.shift();
    }
    return lines.map((line) => {
        const row = cells(line);
        if (columns) {
            return Object.fromEntries(Object.entries(columns).map(([k, i]) => [k, i >= 0 ? row[i] || "" : ""]));
        }
        const at = row.findIndex((c) => c.includes("@"));
        let email = at >= 0 ? row[at] : "";
        let inline = "";
        const angle = email.match(/^(.*?)\s*<([^>]+)>$/);
        if (angle) { inline = angle[1].replace(/"/g, ""); email = angle[2]; }
        const rest = row.filter((_, i) => i !== at);
        const name = inline || rest.shift() || "";
        return { recruiterName: name, recruiterEmail: email, companyName: rest[0] || "", jobTitle: rest[1] || "" };
    });
}

export function mount(root) {
    let check = null;
    let sequence = 0;

    const area = h("textarea", {
        rows: 9, required: true, value: memory.text, spellcheck: "false",
        placeholder: "Priya Sharma, priya@acme.com, Acme, Backend Engineer\nRahul Verma <rahul@globex.io>, Globex",
        onInput: (e) => { memory.text = e.target.value; recheck(); }
    });
    const file = h("input", {
        type: "file", accept: ".csv,.txt,text/csv", class: "sr-only", id: "csv-file",
        onChange: async (e) => {
            const chosen = e.target.files[0];
            if (!chosen) return;
            if (chosen.size > 500000) { toast("That file is too large.", { tone: "error" }); return; }
            memory.text = area.value = await chosen.text();
            e.target.value = "";
            recheck();
        }
    });
    const template = h("select", { required: true, onChange: (e) => { memory.templateId = e.target.value; } });
    const resume = h("select", { required: true, onChange: (e) => { memory.resumeId = e.target.value; } });
    const duplicates = checkbox("Also email people already in my applications", false);
    duplicates.input.addEventListener("change", () => drawCheck());

    const start = button("Send", { kind: "btn--primary", icon: "compose", disabled: true });
    const results = h("div");

    const count = () => check ? check.ready + (duplicates.input.checked ? check.duplicates : 0) : 0;

    function drawCheck() {
        const n = count();
        start.disabled = n === 0;
        replace(start.lastChild, n
            ? (store.state.dryRun ? "Preview " : "Send to ") + plural(n, "recruiter")
            : "Add recruiters first");
        if (!check) { replace(results); return; }
        const rules = store.state.settings.rules;
        const minutes = Math.ceil((Math.max(n - 1, 0) * rules.pauseSeconds) / 60);
        replace(results,
            h("p", { class: "summary" },
                check.ready + " ready, " + check.duplicates + " already tracked, " + check.invalid + " to fix."
                + (n > 1 && !store.state.dryRun ? " Takes about " + plural(minutes, "minute") + "." : "")),
            h("div", { class: "panel scroll-x" }, h("table", { class: "grid-table" },
                h("thead", null, h("tr", null, ["Row", "Name", "Email", "Company", "Role", "Check"].map((t) => h("th", null, t)))),
                h("tbody", null, check.rows.map((r) => h("tr", { class: r.status },
                    h("td", null, r.row), h("td", null, r.recruiterName), h("td", null, r.recruiterEmail),
                    h("td", null, r.companyName), h("td", null, r.jobTitle),
                    h("td", null, h("span", { class: "badge badge--" + ({ ready: "sent", duplicate: "due", invalid: "failed" })[r.status] },
                        r.status === "ready" ? "Ready" : r.message)))))))
        );
    }

    const recheck = debounce(async () => {
        const mine = ++sequence;
        const rows = parseRows(memory.text);
        if (!rows.length) { check = null; if (root.isConnected) drawCheck(); return; }
        try {
            const result = await post("bulk/check", { rows });
            if (mine !== sequence) return;
            check = result;
        } catch (error) {
            check = null;
            toast(error.message, { tone: "error" });
        }
        drawCheck();
    }, 350);

    start.addEventListener("click", () => busy(start, async () => {
        if (!valid(area, template, resume)) return;
        const n = count();
        const state = store.state;
        if (!state.dryRun) {
            const yes = await confirmDialog({
                title: "Send " + plural(n, "application") + "?",
                message: "Each recruiter gets a separate email. You can stop the queue, but sent emails cannot be recalled.",
                rows: [["From", state.settings.smtp.username],
                    ["Template", template.selectedOptions[0]?.textContent || ""],
                    ["Resume", resume.selectedOptions[0]?.textContent || ""]],
                confirmLabel: "Start sending"
            });
            if (!yes) return;
        }
        await post("bulk/start", {
            rows: parseRows(memory.text), templateId: template.value, resumeId: resume.value,
            includeDuplicates: duplicates.input.checked
        });
        memory.text = area.value = "";
        check = null;
        drawCheck();
        toast("Queued " + plural(n, "email"));
        await refresh();
    }).then(drawCheck));

    root.append(
        h("div", { class: "panel pad stack" },
            h("p", { class: "muted" },
                "One line per recruiter: name, email, company, role. A CSV with a header row also works. "
                + "Everyone gets their own email, never a shared To or Cc line."),
            requiredNote(),
            field("Recruiters", area),
            h("div", { class: "actions" }, file, h("label", { for: "csv-file", class: "btn" }, icon("upload"), h("span", null, "Upload CSV"))),
            h("div", { class: "grid-2" }, field("Template", template), field("Resume", resume)),
            duplicates.el,
            h("div", null, start)),
        results);
    drawCheck();
    if (memory.text) recheck();

    let size = -1;
    return {
        update(state) {
            const list = state.templates.filter((t) => t.kind === "APPLICATION");
            replace(template, list.map((t) => h("option", { value: t.id }, t.name)));
            template.value = list.some((t) => t.id === memory.templateId) ? memory.templateId : state.settings.applicationTemplateId;
            replace(resume, state.resumes.length
                ? state.resumes.map((r) => h("option", { value: r.id }, r.fileName))
                : h("option", { value: "" }, "No resume yet"));
            resume.value = !state.resumes.length ? ""
                : state.resumes.some((r) => r.id === memory.resumeId) ? memory.resumeId : state.settings.resumeId;
            if (state.apps.length !== size) {
                if (size !== -1) recheck();
                size = state.apps.length;
            }
            drawCheck();
        }
    };
}
