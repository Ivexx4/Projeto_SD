(() => {
    const connection = document.getElementById("connection");
    const topQueries = document.getElementById("top-queries");
    const barrelStats = document.getElementById("barrel-stats");
    if (connection) {
        const socketProtocol = location.protocol === "https:" ? "wss:" : "ws:";
        const socket = new WebSocket(`${socketProtocol}//${location.host}/ws/integrations/stats`);
        socket.addEventListener("open", () => connection.textContent = "Ligado; atualiza apenas quando as estatísticas mudam.");
        socket.addEventListener("message", event => {
            const stats = JSON.parse(event.data);
            renderQueries(stats.topQueries || {});
            renderBarrels(stats.barrelIndexSizes || {}, stats.avgResponseDeciseconds || {});
        });
        socket.addEventListener("close", () => connection.textContent = "Ligação WebSocket terminada.");
        socket.addEventListener("error", () => connection.textContent = "Erro na ligação WebSocket.");
    }

    function renderQueries(queries) {
        if (!topQueries) return;
        topQueries.replaceChildren();
        const entries = Object.entries(queries);
        if (entries.length === 0) {
            addRow(topQueries, "Ainda não existem pesquisas.");
            return;
        }
        for (const [query, count] of entries) {
            addRow(topQueries, `${query} (${count})`);
        }
    }

    function renderBarrels(sizes, timings) {
        if (!barrelStats) return;
        barrelStats.replaceChildren();
        const entries = Object.entries(sizes);
        if (entries.length === 0) {
            const row = document.createElement("tr");
            addRow(row, "Não existem Barrels ativos.", 3);
            barrelStats.append(row);
            return;
        }
        for (const [name, size] of entries) {
            const row = document.createElement("tr");
            addRow(row, name);
            addRow(row, size);
            addRow(row, timings[name] ?? 0);
            barrelStats.append(row);
        }
    }

    function addRow(parent, text, colSpan = 1) {
        const element = document.createElement(parent.tagName === "OL" ? "li" : "td");
        element.textContent = String(text);
        if (colSpan > 1) {
            element.colSpan = colSpan;
        }
        parent.append(element);
    }

    const form = document.getElementById("github-form");
    if (form) {
        form.addEventListener("submit", async event => {
            event.preventDefault();
            const output = document.getElementById("github-result");
            const query = document.getElementById("query");
            output.hidden = false;
            output.textContent = "A pesquisar no GitHub…";
            try {
                const body = new URLSearchParams({query: query.value});
                const response = await fetch("/api/github/search-and-index", {method: "POST", body});
                const result = await response.json();
                if (!response.ok) {
                    if (response.status === 401) {
                        output.textContent = "A conta GitHub não está ligada. Usa o link OAuth acima e volta a tentar.";
                        return;
                    }
                    throw new Error(result.message || `Pedido falhou (${response.status}).`);
                }
                renderFiles(output, result);
            } catch (error) {
                output.textContent = error.message;
            }
        });
    }

    function renderFiles(output, result) {
        output.replaceChildren();
        const files = result.files || [];
        if (files.length === 0) {
            const empty = document.createElement("p");
            empty.className = "muted";
            empty.textContent = "Não foram encontrados ficheiros de código no GitHub para esta pesquisa.";
            output.append(empty);
            return;
        }
        const intro = document.createElement("p");
        intro.textContent = `Ficheiros da pesquisa “${result.query}” enviados para indexação:`;
        output.append(intro);
        const list = document.createElement("ol");
        list.className = "stats-list";
        for (const file of files) {
            const item = document.createElement("li");
            const title = document.createElement("div");
            const name = document.createElement("strong");
            name.textContent = file.name;
            const repo = document.createElement("span");
            repo.className = "muted";
            repo.textContent = " — " + file.repository;
            title.append(name, repo);
            const link = document.createElement("div");
            const anchor = document.createElement("a");
            anchor.className = "result-url";
            anchor.href = file.url;
            anchor.target = "_blank";
            anchor.rel = "noopener";
            anchor.textContent = file.url;
            link.append(anchor);
            const status = document.createElement("div");
            const pill = document.createElement("span");
            pill.className = file.accepted ? "status status-online" : "status status-offline";
            pill.textContent = file.accepted ? "Aceite para indexação" : "Rejeitado pela Gateway";
            status.append(pill);
            item.append(title, link, status);
            list.append(item);
        }
        output.append(list);
    }
})();
