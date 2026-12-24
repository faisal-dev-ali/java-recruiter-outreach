import { get } from "./api.js";
import * as safety from "./safety.js";

const listeners = new Set();
let pulseTimer = null;
let lastRevision = -1;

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
    if (document.hidden || !store.state) return;
    try {
        const p = await get("pulse");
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
    }
}

export function startPolling() {
    clearInterval(pulseTimer);
    pulseTimer = setInterval(pulse, 3000);
    document.addEventListener("visibilitychange", pulse);
}

export function stopPolling() {
    clearInterval(pulseTimer);
    store.state = null;
    lastRevision = -1;
}

export const appById = (id) => store.state.apps.find((a) => a.id === id);
