/* Runs before first paint so the page never flashes the wrong theme. */
(function () {
    var theme = null;
    var accent = null;
    try {
        theme = localStorage.getItem("outreach-theme");
        accent = localStorage.getItem("outreach-accent");
    } catch (e) { /* storage blocked */ }
    document.documentElement.dataset.theme = theme === "light" ? "light" : "dark";
    document.documentElement.dataset.accent = accent === "ocean" || accent === "sunset" ? accent : "aurora";
})();
