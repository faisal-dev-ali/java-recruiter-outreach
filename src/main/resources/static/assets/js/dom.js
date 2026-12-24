/* Small DOM toolkit. User data only ever goes in as text nodes, never as HTML. */

export function h(tag, props, ...children) {
    const el = document.createElement(tag);
    for (const [key, value] of Object.entries(props || {})) {
        if (value === null || value === undefined || value === false || key === "value") continue;
        if (key === "class") el.className = value;
        else if (key.startsWith("on")) el.addEventListener(key.slice(2).toLowerCase(), value);
        else if (key === "dataset") Object.assign(el.dataset, value);
        else el.setAttribute(key, value === true ? "" : value);
    }
    append(el, children);
    if (props && props.value !== undefined && props.value !== null) el.value = props.value;
    return el;
}

export function append(el, ...children) {
    for (const child of children.flat(Infinity)) {
        if (child === null || child === undefined || child === false) continue;
        el.append(child.nodeType ? child : String(child));
    }
    return el;
}

export function replace(el, ...children) {
    el.textContent = "";
    return append(el, ...children);
}

const SVG_NS = "http://www.w3.org/2000/svg";

export function s(tag, attrs, ...children) {
    const el = document.createElementNS(SVG_NS, tag);
    for (const [key, value] of Object.entries(attrs || {})) {
        if (value !== null && value !== undefined) el.setAttribute(key, value);
    }
    append(el, children);
    return el;
}

const ICONS = {
    today: '<path d="M4 5h16v15H4z"/><path d="M4 9h16M8 3v4M16 3v4"/><path d="m9 14.5 2 2 4-4"/>',
    compose: '<path d="M22 2 11 13"/><path d="m22 2-7 20-4-9-9-4Z"/>',
    list: '<path d="M8 6h13M8 12h13M8 18h13M3.5 6h.01M3.5 12h.01M3.5 18h.01"/>',
    bulk: '<path d="M3 7h13v11H3z"/><path d="m3 8 6.500 5L16 8"/><path d="M7 4h14v11"/>',
    template: '<path d="M5 3h10l4 4v14H5z"/><path d="M15 3v4h4M8.500 12h7M8.500 16h5"/>',
    resume: '<path d="m21 11-9 9a6 6 0 0 1-8.500-8.500L12 3a4 4 0 0 1 5.700 5.700l-8.600 8.500a2 2 0 0 1-2.800-2.800L14.500 6"/>',
    settings: '<circle cx="12" cy="12" r="3"/><path d="M19.400 13a7.500 7.500 0 0 0 0-2l2-1.500-2-3.400-2.300 1a7.500 7.500 0 0 0-1.700-1L15 3.500h-4l-.4 2.600a7.500 7.500 0 0 0-1.700 1l-2.300-1-2 3.400 2 1.500a7.500 7.500 0 0 0 0 2l-2 1.500 2 3.400 2.300-1a7.500 7.500 0 0 0 1.700 1l.4 2.600h4l.4-2.600a7.500 7.500 0 0 0 1.700-1l2.300 1 2-3.400z"/>',
    search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.900 4.900l1.400 1.400M17.700 17.700l1.400 1.400M2 12h2M20 12h2M4.900 19.100l1.400-1.400M17.700 6.300l1.400-1.400"/>',
    moon: '<path d="M21 12.800A9 9 0 1 1 11.200 3 7 7 0 0 0 21 12.800z"/>',
    close: '<path d="M6 6l12 12M18 6 6 18"/>',
    clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
    check: '<path d="m4 12.500 5 5L20 6.500"/>',
    alert: '<path d="M12 3 2 20h20z"/><path d="M12 10v4M12 17.200h.01"/>',
    file: '<path d="M6 2h9l4 4v16H6z"/><path d="M14 2v5h5"/>',
    trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14"/>',
    download: '<path d="M12 3v13M6 11l6 6 6-6M4 21h16"/>',
    upload: '<path d="M12 17V4M6 9l6-6 6 6M4 21h16"/>',
    more: '<path d="M5 12h.01M12 12h.01M19 12h.01"/>',
    board: '<path d="M4 4h4v16H4zM10 4h4v11h-4zM16 4h4v7h-4z"/>',
    mail: '<path d="M3 5h18v14H3z"/><path d="m3 7 9 6 9-6"/>',
    user: '<circle cx="12" cy="8" r="4"/><path d="M4 21c0-4 4-6 8-6s8 2 8 6"/>',
    key: '<circle cx="8" cy="15" r="5"/><path d="m11.500 11.500 9-9M17 6l3 3M14 9l3 3"/>',
    eye: '<path d="M2 12s3.500-7 10-7 10 7 10 7-3.500 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
    eyeOff: '<path d="M4 4l16 16M9.500 5.400A10 10 0 0 1 12 5c6.500 0 10 7 10 7a17 17 0 0 1-3 3.800M6.500 6.800A17 17 0 0 0 2 12s3.500 7 10 7a10 10 0 0 0 4-.8"/>',
    code: '<path d="m8 7-5 5 5 5M16 7l5 5-5 5M14 4l-4 16"/>',
    briefcase: '<path d="M3 8h18v12H3z"/><path d="M8 8V4h8v4M3 13h18"/>',
    sparkles: '<path d="M11 3l1.8 5.200L18 10l-5.200 1.800L11 17l-1.800-5.200L4 10l5.200-1.800z"/><path d="M19 15l.7 1.800 1.8.7-1.8.7L19 20l-.7-1.800-1.8-.7 1.8-.7z"/>',
    send: '<path d="M4 12l16-8-6 16-3-6z"/><path d="m11 14 9-10"/>',
    copy: '<path d="M9 9h11v11H9z"/><path d="M15 9V4H4v11h5"/>',
    palette: '<path d="M12 3a9 9 0 1 0 0 18c1.500 0 2-1 2-2s-.7-1.500-.2-2.300c.5-.9 1.500-.7 2.700-.7A4.500 4.500 0 0 0 21 11.500C21 6.800 17 3 12 3z"/><path d="M7.500 11h.01M10 7.500h.01M14.500 7.500h.01"/>',
    reply: '<path d="M9 7 4 12l5 5"/><path d="M4 12h10a6 6 0 0 1 6 6"/>',
    trophy: '<path d="M8 4h8v5a4 4 0 0 1-8 0z"/><path d="M8 6H4v1a4 4 0 0 0 4 4M16 6h4v1a4 4 0 0 1-4 4M12 13v4M8 20h8M9.500 20l.5-3h4l.5 3"/>',
    people: '<circle cx="9" cy="8" r="3.500"/><path d="M2.500 20c0-3.500 3-5.500 6.500-5.500s6.500 2 6.500 5.500M16 5a3.500 3.500 0 0 1 0 6.500M17.500 15c2.500.6 4 2.400 4 5"/>',
    arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
    logout: '<path d="M10 4H5v16h5M15 8l4 4-4 4M19 12H9"/>',
    lock: '<path d="M5 11h14v10H5z"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>'
};

export function icon(name, label) {
    const holder = document.createElement("template");
    holder.innerHTML = '<svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" '
        + 'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + (ICONS[name] || "") + "</svg>";
    const svg = holder.content.firstChild;
    if (label) {
        svg.removeAttribute("aria-hidden");
        svg.setAttribute("aria-label", label);
    }
    return svg;
}

export function button(label, { kind = "", icon: iconName, onClick, type = "button", title, disabled } = {}) {
    return h("button", { class: "btn " + kind, type, title, disabled, onClick },
        iconName && icon(iconName), h("span", null, label));
}

/** Disables a button while its action runs, so nothing can be submitted twice. */
export async function busy(el, work) {
    if (el.disabled) return undefined;
    el.disabled = true;
    el.classList.add("is-busy");
    try {
        return await work();
    } catch (error) {
        toast(error.message, { tone: "error" });
        return undefined;
    } finally {
        el.disabled = false;
        el.classList.remove("is-busy");
    }
}

export function toast(message, { tone = "ok", action, actionLabel } = {}) {
    const host = document.getElementById("toasts");
    const item = h("div", { class: "toast toast--" + tone },
        icon(tone === "error" ? "alert" : "check"),
        h("span", { class: "toast-text" }, message),
        action && h("button", { class: "toast-action", type: "button", onClick: () => { item.remove(); action(); } }, actionLabel),
        h("button", { class: "toast-close", type: "button", "aria-label": "Dismiss", onClick: () => item.remove() }, icon("close")));
    host.append(item);
    while (host.children.length > 4) host.firstChild.remove();
    setTimeout(() => item.remove(), tone === "error" ? 12000 : 6000);
}

/** Modal built on <dialog>, which gives focus trapping and Escape for free. */
export function modal({ title, body, actions = [], className = "", onClose }) {
    const dialog = h("dialog", { class: "modal " + className, "aria-label": title });
    const close = () => dialog.close();
    append(dialog,
        h("div", { class: "modal-head" },
            h("h2", null, title),
            h("button", { class: "icon-btn", type: "button", "aria-label": "Close", onClick: close }, icon("close"))),
        h("div", { class: "modal-body" }, body),
        actions.length ? h("div", { class: "modal-foot" }, actions) : null);
    dialog.addEventListener("close", () => {
        dialog.remove();
        if (onClose) onClose();
    });
    let pressedOutside = false;
    dialog.addEventListener("mousedown", (e) => { pressedOutside = e.target === dialog; });
    dialog.addEventListener("click", (e) => { if (pressedOutside && e.target === dialog) close(); });
    document.body.append(dialog);
    dialog.showModal();
    return { dialog, close };
}

export function confirmDialog({ title, message, rows = [], confirmLabel = "Confirm", tone = "primary" }) {
    return new Promise((resolve) => {
        let answer = false;
        let view;
        const yes = button(confirmLabel, { kind: "btn--" + tone, onClick: () => { answer = true; view.close(); } });
        const no = button("Cancel", { kind: "btn--quiet", onClick: () => view.close() });
        view = modal({
            title,
            body: [
                message && h("p", { class: "muted" }, message),
                rows.length ? h("dl", { class: "facts" }, rows.map(([k, v]) => [h("dt", null, k), h("dd", null, v)])) : null
            ],
            actions: [no, yes],
            onClose: () => resolve(answer)
        });
        yes.focus();
    });
}

const star = () => h("span", { class: "req", "aria-hidden": "true" }, "*");

/** Required controls get a * beside their label. Screen readers already announce "required". */
export function field(label, control, hint) {
    const id = control.id || "f" + Math.random().toString(36).slice(2, 9);
    control.id = id;
    const mark = star();
    mark.hidden = !control.required;
    return h("div", { class: "field" },
        h("label", { for: id }, label, mark),
        control,
        hint && h("p", { class: "hint" }, hint));
}

/** For fields that are only sometimes required: keeps the attribute and the * in step. */
export function setRequired(control, on) {
    control.required = on;
    const mark = control.closest(".field")?.querySelector(".req");
    if (mark) mark.hidden = !on;
}

export const requiredNote = () => h("p", { class: "req-note" }, "Fields marked ", star(), " are required.");

/** For fields outside a submitted form: shows the browser's message on the first one missing. */
export const valid = (...controls) => controls.every((c) => c.reportValidity());

export function select(options, value, props = {}) {
    return h("select", { ...props, value },
        options.map(([v, label]) => h("option", { value: v }, label)));
}

export function checkbox(label, checked, hint) {
    const input = h("input", { type: "checkbox", checked });
    const el = h("label", { class: "check" }, input,
        h("span", null, label, hint && h("small", null, hint)));
    return { el, input };
}

export function debounce(fn, ms) {
    let timer;
    return (...args) => {
        clearTimeout(timer);
        timer = setTimeout(() => fn(...args), ms);
    };
}

// ---------------------------------------------------------------- dates

const DAY = 86400000;

export function shortDate(value) {
    if (!value) return "";
    const d = new Date(value);
    const sameYear = d.getFullYear() === new Date().getFullYear();
    return d.toLocaleDateString("en-GB", { day: "numeric", month: "short", year: sameYear ? undefined : "numeric" });
}

export function dateTime(value) {
    if (!value) return "";
    return shortDate(value) + ", " + new Date(value).toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" });
}

function startOfDay(d) {
    return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
}

/** "today", "yesterday", "in 3 days" — compared by calendar day. */
export function relativeDay(value) {
    if (!value) return "";
    const days = Math.round((startOfDay(new Date(value)) - startOfDay(new Date())) / DAY);
    if (days === 0) return "today";
    if (days === 1) return "tomorrow";
    if (days === -1) return "yesterday";
    if (Math.abs(days) > 30) return shortDate(value);
    return days > 0 ? "in " + days + " days" : -days + " days ago";
}

export function plural(n, word, many) {
    return n + " " + (n === 1 ? word : many || word + "s");
}
