/* Relative URLs, so the app works under any context path. */

let onUnauthorized = () => {};
let account = null;

/** Sent with every call, so a tab left open can never act on someone else's data. */
export function setAccount(email) {
    account = email;
}

export function whenSignedOut(handler) {
    onUnauthorized = handler;
}

export async function call(method, path, body) {
    const headers = { "X-Outreach-Client": "web" };
    if (account) headers["X-Outreach-Account"] = account;
    let payload;
    if (body instanceof FormData) {
        payload = body;
    } else if (body !== undefined) {
        headers["Content-Type"] = "application/json";
        payload = JSON.stringify(body);
    }

    let response;
    try {
        response = await fetch("api/" + path, { method, headers, body: payload, credentials: "same-origin" });
    } catch (e) {
        throw Object.assign(new Error("Can't reach the service. Check that it is running."), { offline: true });
    }

    const text = await response.text();
    let data = null;
    try {
        data = text ? JSON.parse(text) : null;
    } catch (e) {
        data = null;
    }

    if (!response.ok) {
        if (response.status === 401 && !path.startsWith("auth/")) onUnauthorized();
        const fallback = response.status === 413
            ? "That file is too large."
            : "Something went wrong (" + response.status + "). Try again.";
        throw Object.assign(new Error((data && data.message) || fallback),
            { status: response.status, code: data && data.code });
    }
    return data;
}

export const get = (path) => call("GET", path);
export const post = (path, body = {}) => call("POST", path, body);
export const put = (path, body) => call("PUT", path, body);
export const del = (path) => call("DELETE", path);
