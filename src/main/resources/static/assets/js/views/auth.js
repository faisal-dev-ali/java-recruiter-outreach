import { h, replace, button, busy, icon } from "../dom.js";
import { post } from "../api.js";
import { APP_NAME } from "../chrome.js";

let count = 0;

/** A labelled input with an icon inside it. Every field on these screens is required. */
function inputRow(label, input, glyph, ...below) {
    input.id = input.id || "auth" + ++count;
    input.required = true;
    const secret = input.type === "password";
    const reveal = secret && h("button", {
        type: "button", class: "reveal", "aria-label": "Show " + label.toLowerCase(), "aria-pressed": "false"
    }, icon("eye"));
    if (reveal) {
        reveal.addEventListener("click", () => {
            const show = input.type === "password";
            input.type = show ? "text" : "password";
            reveal.setAttribute("aria-pressed", String(show));
            replace(reveal, icon(show ? "eyeOff" : "eye"));
        });
    }
    const caps = secret && h("p", { class: "caps", hidden: true }, icon("alert"), "Caps Lock is on.");
    if (caps) {
        const check = (e) => { caps.hidden = !(e.getModifierState && e.getModifierState("CapsLock")); };
        input.addEventListener("keydown", check);
        input.addEventListener("keyup", check);
        input.addEventListener("blur", () => { caps.hidden = true; });
    }
    return h("div", { class: "field" },
        h("label", { for: input.id }, label, h("span", { class: "req", "aria-hidden": "true" }, "*")),
        h("div", { class: "input-wrap" }, icon(glyph), input, reveal),
        caps,
        below);
}

/** A rough guide only: longer and more varied is better. */
function rate(password) {
    if (!password) return [0, "At least 8 characters."];
    if (password.length < 8) return [1, "Too short. Use at least 8 characters."];
    let score = 2;
    if (password.length >= 12) score++;
    if ([/[a-z]/, /[A-Z]/, /\d/, /[^A-Za-z0-9]/].filter((r) => r.test(password)).length >= 3) score++;
    return [score, ["Fair password.", "Good password.", "Strong password."][score - 2]];
}

function strengthMeter(input) {
    const label = h("p", { class: "hint", "aria-live": "polite" });
    const bars = h("div", { class: "strength", "aria-hidden": "true" }, h("i"), h("i"), h("i"), h("i"));
    const draw = () => {
        const [score, text] = rate(input.value);
        bars.dataset.score = score;
        label.textContent = text;
    };
    input.addEventListener("input", draw);
    draw();
    return h("div", { class: "meter" }, bars, label);
}

/** Runs a sign-in or sign-up call and shows what went wrong next to the form. */
function authForm(submitLabel, fields, send, done) {
    const problem = h("p", { class: "form-error", role: "alert", hidden: true });
    const submit = button(submitLabel, { kind: "btn--primary btn--block btn--large", type: "submit" });
    return h("form", {
        onSubmit: (e) => {
            e.preventDefault();
            busy(submit, async () => {
                problem.hidden = true;
                try {
                    await send();
                    done();
                } catch (error) {
                    problem.textContent = error.message;
                    problem.hidden = false;
                }
            });
        }
    }, fields, problem, submit,
        h("p", { class: "req-note" }, "Fields marked ", h("span", { class: "req", "aria-hidden": "true" }, "*"),
            " are required."));
}

const emailInput = () => h("input", {
    type: "email", maxlength: 254, autocomplete: "username", spellcheck: "false", placeholder: "you@example.com"
});

const passwordInput = (autocomplete, props) => h("input", { type: "password", maxlength: 200, autocomplete, ...props });

function signIn(done) {
    const email = emailInput();
    const password = passwordInput("current-password", { placeholder: "Your password" });
    const el = authForm("Sign in",
        [inputRow("Email", email, "mail"), inputRow("Password", password, "lock")],
        () => post("auth/login", { email: email.value, password: password.value }), done);
    return { el, first: email };
}

function signUp(status, done) {
    const name = h("input", { type: "text", maxlength: 80, autocomplete: "name", placeholder: "Priya Sharma" });
    const email = emailInput();
    const password = passwordInput("new-password", { minlength: 8, placeholder: "Create a password" });
    const again = passwordInput("new-password", { placeholder: "Type it once more" });
    const code = status.codeRequired && h("input", { type: "text", maxlength: 100, autocomplete: "off" });

    const matching = h("p", { class: "hint match", "aria-live": "polite", hidden: true });
    const match = () => {
        const same = again.value === password.value;
        again.setCustomValidity(same ? "" : "The two passwords don't match.");
        matching.hidden = !again.value;
        matching.classList.toggle("good", same);
        replace(matching, same ? [icon("check"), "Passwords match."] : "Passwords don't match yet.");
    };
    password.addEventListener("input", match);
    again.addEventListener("input", match);

    // Shown only on the server computer, until the owner's account exists.
    const owner = status.ownerEmail && h("p", { class: "owner-hint" },
        "Running this server? Sign up with " + status.ownerEmail + " to keep your resume and settings. ",
        h("button", { type: "button", class: "link", onClick: () => { email.value = status.ownerEmail; name.focus(); } },
            "Use this email"));

    const el = authForm("Create account", [
        owner,
        inputRow("Your name", name, "user"),
        inputRow("Email", email, "mail"),
        h("div", { class: "pair" },
            inputRow("Password", password, "lock", strengthMeter(password)),
            inputRow("Repeat password", again, "lock", matching)),
        code && inputRow("Invite code", code, "key",
            h("p", { class: "hint" }, "Ask the person who runs this server."))
    ], () => post("auth/register", {
        name: name.value, email: email.value, password: password.value, code: code ? code.value : ""
    }), done);
    return { el, first: name };
}

/** The product showing itself: an application moving forward, and the copilot spotting what is due. */
function demo() {
    const chip = (name, hue, extra) => {
        const tile = h("i");
        tile.style.background = "linear-gradient(140deg, hsl(" + hue + " 70% 55%), hsl(" + (hue + 45) + " 70% 42%))";
        return h("div", { class: "demo-chip" + (extra ? " " + extra : "") }, tile, name);
    };
    const lane = (title, tint, ...chips) => {
        const el = h("div", { class: "demo-lane" }, h("b", null, title), chips);
        el.style.setProperty("--tint", tint);
        return el;
    };
    return h("div", { class: "demo", "aria-hidden": "true" },
        h("div", { class: "demo-board" },
            lane("Applied", "var(--applied)", chip("Northwind", 255), chip("Kestrel", 320, "mover")),
            lane("Replied", "var(--replied)", chip("Lumen", 190)),
            lane("Interview", "var(--interview)", chip("Brightpay", 25))),
        h("div", { class: "demo-chat" },
            h("div", { class: "msg msg--user" }, "Who should I follow up with?"),
            h("div", { class: "msg msg--ai" }, h("p", null,
                "Northwind hasn't replied in 8 days. Shall I draft a short, friendly note?"))));
}

function showcase() {
    return h("div", { class: "showcase" },
        h("h1", null, "Keep every application", h("span", null, "moving forward.")),
        h("p", null, APP_NAME + " writes your job email with AI, sends it from your own inbox and tells you when to follow up."),
        demo());
}

/** The sign-in and sign-up screen shown before the app. */
export function authScreen(status, done) {
    const pane = h("div", { class: "auth" });
    const focusable = window.matchMedia("(pointer: fine)").matches;
    const draw = (mode) => {
        const tabs = status.signupOpen && h("div", { class: "segmented tabs", role: "group", "aria-label": "Sign in or create an account" },
            [["in", "Sign in"], ["up", "Create account"]].map(([key, label]) => h("button", {
                type: "button", "aria-pressed": String(mode === key), onClick: () => draw(key)
            }, label)));
        const form = mode === "up" ? signUp(status, done) : signIn(done);
        replace(pane,
            // A host that runs several copies cannot keep accounts without a database.
            status.serverless && !status.persistent && h("p", { class: "owner-hint" },
                "No database is connected, so accounts and data will be forgotten. "
                + "Connect Upstash Redis to this project in Vercel, then redeploy."),
            tabs,
            h("header", null,
                h("h2", null, mode === "up" ? "Create your account" : "Welcome back"),
                h("p", { class: "muted" }, mode === "up"
                    ? "Your own private workspace."
                    : "Sign in to your applications and templates.")),
            form.el,
            !status.signupOpen && h("p", { class: "muted" }, "New sign-ups are closed on this server."));
        if (focusable) queueMicrotask(() => form.first.focus({ preventScroll: true }));
    };
    draw(status.firstRun && status.signupOpen ? "up" : "in");
    return h("div", { class: "auth-card" }, showcase(), h("section", { class: "auth-pane" }, pane));
}
