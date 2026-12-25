import { h, replace, button, busy, icon, toast, confirmDialog, shortDate } from "../dom.js";
import { post, put, del } from "../api.js";
import { store, refresh } from "../store.js";

export function mount(root, { user }) {
    const input = h("input", { type: "file", accept: "application/pdf,.pdf", class: "sr-only", id: "resume-file" });
    const drop = h("label", { class: "dropzone", for: "resume-file" },
        icon("upload"),
        h("strong", null, "Drop a PDF here, or choose a file"),
        h("span", { class: "muted" }, "Up to 5 MB. It is ready to attach straight away."));
    const list = h("ul", { class: "files" });

    async function upload(file) {
        if (!file) return;
        if (file.size > 5 * 1024 * 1024) {
            toast("Keep the resume under 5 MB.", { tone: "error" });
            return;
        }
        drop.classList.add("is-busy");
        try {
            const data = new FormData();
            data.append("file", file);
            await post("resumes", data);
            toast("Uploaded " + file.name);
            await refresh();
        } catch (error) {
            toast(error.message, { tone: "error" });
        } finally {
            drop.classList.remove("is-busy");
            input.value = "";
        }
    }

    input.addEventListener("change", () => upload(input.files[0]));
    ["dragenter", "dragover"].forEach((type) => drop.addEventListener(type, (e) => {
        e.preventDefault();
        drop.classList.add("over");
    }));
    ["dragleave", "drop"].forEach((type) => drop.addEventListener(type, (e) => {
        e.preventDefault();
        drop.classList.remove("over");
    }));
    drop.addEventListener("drop", (e) => upload(e.dataTransfer.files[0]));

    root.append(input, drop, list,
        h("p", { class: "hint" },
            store.state && store.state.persistent
                ? "Uploads are saved in your database, encrypted."
                : "Uploads live in the service's memory. "
                + (user.owner ? "After a restart only the resume from your project is loaded again, " : "A restart clears them, ")
                + "so include uploaded files in a downloaded backup (Settings) to keep them."));

    return {
        update(state) {
            replace(list, state.resumes.length
                ? state.resumes.map((r) => {
                    const prefer = button("Make default", { kind: "btn--small" });
                    prefer.addEventListener("click", () => busy(prefer, async () => {
                        await put("settings", { resumeId: r.id });
                        await refresh();
                    }));
                    const remove = button("Delete", { kind: "btn--small btn--quiet btn--danger-text" });
                    remove.addEventListener("click", () => busy(remove, async () => {
                        const yes = await confirmDialog({ title: "Delete this resume?", message: r.fileName, confirmLabel: "Delete", tone: "danger" });
                        if (!yes) return;
                        await del("resumes/" + r.id);
                        await refresh();
                    }));
                    return h("li", { class: "panel file" },
                        h("span", { class: "file-icon" }, icon("file")),
                        h("div", { class: "grow" },
                            h("strong", null, r.fileName),
                            h("small", { class: "muted" }, Math.ceil(r.size / 1024) + " KB, "
                                + (r.id === "bundled" ? "from your project" : "uploaded " + shortDate(r.uploadedAt)))),
                        r.preferred ? h("span", { class: "badge badge--sent" }, "Default") : prefer,
                        h("a", { class: "btn btn--small", href: "api/resumes/" + r.id + "/file", target: "_blank", rel: "noopener" }, "Open"),
                        remove);
                })
                : h("li", { class: "panel pad muted" }, "No resume yet. Upload one to start sending."));
        }
    };
}
