import { get, post } from "./api.js";
import * as safety from "./safety.js";

const listeners = new Set();
let pulseTimer = null;
let lastRevision = -1;
let quietTicks = 0;
let pulsing = false;

export const store = { state: null, offline: false };

export function subscribe(listener) {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

function emit() {
    listeners.forEach((listener) => listener(store.state));
}

export async function refresh() {
    const state = await get("state");
    state.apps = state.applications.map((v) => ({ ...v.application, due: v.due, busy: v.busy }));
    const first = !store.state;
    const restarted = store.state && store.state.instanceId !== state.instanceId;
    store.state = state;
    store.offline = false;
    if (first || restarted) safety.offer(state);
    if (state.revision !== lastRevision) {
        lastRevision = state.revision;
        safety.schedule(state, () => get("backup?resumes=false"));
    }
    emit();
    return state;
}

async function pulse() {
    if (document.hidden || !store.state || pulsing) return;
    // A shared database is charged by the request, so ask less often while nothing is being sent.
    if (store.state.persistent && !store.state.queue.running && !store.offline && ++quietTicks < 5) return;
    quietTicks = 0;
    pulsing = true;
    try {
        let p = await get("pulse");
        // Where the server cannot run in the background, the open page moves the queue along.
        if (p.work) p = await post("queue/step");
        if (!store.state) return;
        const due = store.state.apps.filter((a) => a.due).length;
        if (store.offline || p.revision !== store.state.revision || p.instanceId !== store.state.instanceId
            || p.due !== due || p.queue.running !== store.state.queue.running) {
            await refresh();
        }
    } catch (error) {
        if (error.offline && !store.offline) {
            store.offline = true;
            emit();
        }
    } finally {
        pulsing = false;
    }
}

/** Coming back to the tab checks straight away. */
function wake() {
    quietTicks = 5;
    pulse();
}

export function startPolling() {
    clearInterval(pulseTimer);
    quietTicks = 5;
    pulseTimer = setInterval(pulse, 3000);
    document.addEventListener("visibilitychange", wake);
}

export function stopPolling() {
    clearInterval(pulseTimer);
    store.state = null;
    lastRevision = -1;
}

export const appById = (id) => store.state.apps.find((a) => a.id === id);
