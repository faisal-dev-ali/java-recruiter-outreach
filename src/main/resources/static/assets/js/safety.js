/*
 * The server keeps everything in memory. This keeps a copy in the browser so a
 * restart or redeploy can be undone with one click. It never contains the mail
 * password (the server does not export it) or uploaded resume files.
 */
const COPY = "outreach-safety-copy";
const OFF = "outreach-safety-off";

let copyKey = COPY;
let offKey = OFF;
let pending = null;
let timer = null;

function read(key) {
    try { return localStorage.getItem(key); } catch (e) { return null; }
}

function write(key, value) {
    try {
        if (value === null) localStorage.removeItem(key);
        else localStorage.setItem(key, value);
        return true;
    } catch (e) {
        return false;
    }
}

/** Each account on this browser has its own copy. The one saved before accounts is the owner's. */
export function use(email, owner) {
    copyKey = COPY + ":" + email;
    offKey = OFF + ":" + email;
    pending = null;
    if (!owner) return;
    [[COPY, copyKey], [OFF, offKey]].forEach(([from, to]) => {
        const value = read(from);
        if (value !== null && read(to) === null && write(to, value)) write(from, null);
    });
}

export const enabled = () => read(offKey) !== "1";

export function setEnabled(on) {
    write(offKey, on ? null : "1");
    if (!on) clear();
}

export function clear() {
    clearTimeout(timer);
    write(copyKey, null);
    pending = null;
}

export function saved() {
    try { return JSON.parse(read(copyKey)); } catch (e) { return null; }
}

/** Returns what could be restored after a restart, or null. */
export function offer(state) {
    if (!enabled()) return null;
    const copy = saved();
    if (!copy || copy.instanceId === state.instanceId) return null;
    const here = new Set(state.apps.map((a) => a.id));
    const missing = (copy.applications || []).filter((a) => !here.has(a.id)).length;
    const templatesDiffer = state.revision === 0
        && JSON.stringify(copy.templates) !== JSON.stringify(state.templates);
    pending = missing || templatesDiffer ? { copy, missing } : null;
    return pending;
}

export const current = () => pending;

export function resolved() {
    pending = null;
}

export function schedule(state, fetchBackup) {
    // Never overwrite the copy while the user still has to decide about restoring it.
    if (!enabled() || pending || state.revision === 0) return;
    clearTimeout(timer);
    timer = setTimeout(async () => {
        try {
            const data = await fetchBackup();
            if (!write(copyKey, JSON.stringify(data))) {
                // Over quota: drop the message history, keep the applications.
                data.applications.forEach((a) => { a.events = []; });
                write(copyKey, JSON.stringify(data));
            }
        } catch (e) {
            /* the next change will try again */
        }
    }, 800);
}
