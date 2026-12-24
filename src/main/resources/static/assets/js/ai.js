/* The AI provider the signed-in user connected, shared by every screen that offers AI. */
import { get, put } from "./api.js";

const listeners = new Set();
let view = null;

export const aiView = () => view;
export const aiReady = () => !!(view && view.ready);

export function onAiChange(listener) {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

function set(next) {
    view = next;
    listeners.forEach((listener) => listener(view));
    return view;
}

export const loadAi = async () => set(await get("ai"));
export const saveAi = async (change) => set(await put("ai", change));
