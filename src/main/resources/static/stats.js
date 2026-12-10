(() => {
    const connection = document.getElementById("stats-connection");
    const topQueries = document.getElementById("top-queries");
    const barrelStats = document.getElementById("barrel-stats");
    if (!connection || !topQueries || !barrelStats) {
        return;
    }

    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const socket = new WebSocket(`${protocol}//${window.location.host}/ws/stats`);

    socket.addEventListener("open", () => {
        connection.textContent = "Atualizações em tempo real ligadas";
    });
    socket.addEventListener("close", () => {
        connection.textContent = "Canal de estatísticas desligado";
    });
    socket.addEventListener("error", () => {
        connection.textContent = "Não foi possível ligar às estatísticas";
    });
    socket.addEventListener("message", (event) => {
        const stats = JSON.parse(event.data);
        renderQueries(stats.topQueries || {});
        renderBarrels(stats.barrelIndexSizes || {}, stats.avgResponseDeciseconds || {});
    });

    function renderQueries(queries) {
        topQueries.replaceChildren();
        const entries = Object.entries(queries);
        if (entries.length === 0) {
            addTextRow(topQueries, "Ainda não existem pesquisas.");
            return;
        }
        for (const [query, count] of entries) {
            const item = document.createElement("li");
            item.textContent = `${query} (${count})`;
            topQueries.append(item);
        }
    }

    function renderBarrels(sizes, timings) {
        barrelStats.replaceChildren();
        const entries = Object.entries(sizes);
        if (entries.length === 0) {
            const row = document.createElement("tr");
            addTextRow(row, "Não existem Barrels ativos.", 3);
            barrelStats.append(row);
            return;
        }
        for (const [name, size] of entries) {
            const row = document.createElement("tr");
            addTextRow(row, name);
            addTextRow(row, size);
            addTextRow(row, timings[name] ?? 0);
            barrelStats.append(row);
        }
    }

    function addTextRow(parent, text, colSpan = 1) {
        const element = document.createElement(parent.tagName === "OL" ? "li" : "td");
        element.textContent = String(text);
        if (colSpan > 1) {
            element.colSpan = colSpan;
        }
        parent.append(element);
    }
})();
