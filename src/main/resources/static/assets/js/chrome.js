/* What every screen shares: the app's name, the colour themes, the header, the footer and the About box. */
import { h, icon, modal } from "./dom.js";

export const APP_NAME = "HirePost";
export const TAGLINE = "Job application emails that remember to follow up.";

export const ACCENTS = [["aurora", "Aurora"], ["ocean", "Ocean"], ["sunset", "Sunset"]];

const save = (key, value) => {
    try { localStorage.setItem(key, value); } catch (e) { /* not saved */ }
};

export function toggleTheme() {
    const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    save("outreach-theme", next);
}

export function setAccent(name) {
    document.documentElement.dataset.accent = name;
    save("outreach-accent", name);
    document.querySelectorAll(".swatch").forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.accent === name)));
}

export function nextAccent() {
    const at = ACCENTS.findIndex(([key]) => key === document.documentElement.dataset.accent);
    setAccent(ACCENTS[(at + 1) % ACCENTS.length][0]);
}

const DEVELOPER = {
    handle: "faisal.dev",
    name: "Faisal Ali",
    role: "Software Engineer, Java and Spring Boot",
    city: "Bangalore, India"
};

const CONTACTS = [
    ["LinkedIn", "briefcase", "https://www.linkedin.com/in/faisal-ali-877bb4219/", "linkedin.com/in/faisal-ali-877bb4219"],
    ["GitHub", "code", "https://github.com/faisal-dev-ali", "github.com/faisal-dev-ali"],
    ["Email", "mail", "mailto:faisal.dev.ali@gmail.com", "faisal.dev.ali@gmail.com"]
];

const outside = (href) => href.startsWith("mailto:") ? {} : { target: "_blank", rel: "noopener noreferrer" };

export function brand(href) {
    return h(href ? "a" : "span", { class: "brand", href },
        h("img", { src: "assets/icon.svg", alt: "", width: 36, height: 36 }),
        h("span", null, APP_NAME));
}

/** Stays at the top of every screen. */
export function siteHeader(home, ...actions) {
    return h("header", { class: "site-head" }, brand(home), h("div", { class: "head-actions" }, actions));
}

/** Stays at the bottom of every screen. */
export function siteFooter() {
    return h("footer", { class: "site-foot" },
        h("p", { class: "foot-about" }, h("strong", null, APP_NAME), h("span", null, TAGLINE),
            h("button", { type: "button", class: "foot-link", onClick: openAbout }, "About")),
        h("p", { class: "foot-by" }, "Developed by ", h("strong", null, DEVELOPER.handle)),
        h("nav", { class: "foot-contacts", "aria-label": "Contact the developer" },
            CONTACTS.map(([label, glyph, href]) => h("a", { href, ...outside(href) },
                icon(glyph), h("span", null, label)))),
        h("p", { class: "foot-year" }, "© " + new Date().getFullYear() + " " + DEVELOPER.name));
}

export function openAbout() {
    if (document.querySelector("dialog.about")) return;
    const point = (glyph, title, text) => h("li", null, icon(glyph),
        h("div", null, h("strong", null, title), h("p", null, text)));
    modal({
        title: "About " + APP_NAME,
        className: "about",
        body: [
            h("p", null, APP_NAME + " writes a personal job application email, attaches your resume, sends it from "
                + "your own email account and reminds you when to follow up. An AI copilot can draft and coach "
                + "if you connect a model."),
            h("ul", { class: "about-points" },
                point("compose", "Send", "One email per recruiter, with a preview of exactly what they receive."),
                point("sparkles", "AI copilot", "Claude, Gemini, Groq, OpenAI or a local model, with your own key."),
                point("clock", "Follow up", "Reminders, and replies kept in the same conversation."),
                point("lock", "Private", "Each account has its own workspace. Passwords are stored only as hashes.")),
            h("section", { class: "developer" },
                h("span", { class: "avatar", "aria-hidden": "true" }, DEVELOPER.name.slice(0, 1)),
                h("div", null,
                    h("h3", null, DEVELOPER.name),
                    h("p", null, DEVELOPER.role),
                    h("p", { class: "muted" }, DEVELOPER.city + " · " + DEVELOPER.handle))),
            h("ul", { class: "contact-list" }, CONTACTS.map(([label, glyph, href, shown]) => h("li", null,
                h("a", { href, ...outside(href) }, icon(glyph),
                    h("span", null, h("strong", null, label), h("small", null, shown))))))
        ]
    });
}
