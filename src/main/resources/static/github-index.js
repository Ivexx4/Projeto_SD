(() => {
    const button = document.getElementById("github-index-button");
    const status = document.getElementById("github-status");
    const oauthLink = document.getElementById("github-oauth-link");
    const output = document.getElementById("github-result");
    if (!button || !status || !output || !oauthLink) {
        return;
    }

    function showStatus(message, isError) {
        status.hidden = false;
        status.className = "notice" + (isError ? " error" : "");
        status.textContent = message;
    }

    button.addEventListener("click", async () => {
        button.disabled = true;
        output.hidden = true;
        oauthLink.hidden = true;
        showStatus("A pesquisar ficheiros no GitHub…", false);

        try {
            const body = new URLSearchParams({query: button.dataset.query});
            const response = await fetch("/api/github/search-and-index", {
                method: "POST",
                body
            });
            if (response.status === 401) {
                status.hidden = true;
                const returnTo = location.pathname + location.search;
                oauthLink.href = "/oauth/github?returnTo=" + encodeURIComponent(returnTo);
                oauthLink.hidden = false;
                return;
            }
            const result = await response.json();
            if (!response.ok) {
                throw new Error(result.message || "Não foi possível indexar os ficheiros do GitHub.");
            }
            showStatus(result.files.length === 0
                    ? "Não foram encontrados ficheiros de código no GitHub para esta query."
                    : "Ficheiros do GitHub enviados para indexação:", false);
            const list = document.createElement("ol");
            for (const file of result.files) {
                const item = document.createElement("li");
                item.textContent = file.name + " (" + file.repository + ") — "
                        + (file.accepted ? "aceite para indexação." : "rejeitado pela Gateway.");
                list.appendChild(item);
            }
            output.innerHTML = "";
            output.appendChild(list);
            output.hidden = false;
        } catch (error) {
            showStatus(error.message, true);
        } finally {
            button.disabled = false;
        }
    });
})();
