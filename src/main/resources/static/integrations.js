(() => {
    const connection = document.getElementById("connection");
    const stats = document.getElementById("stats");
    const socketProtocol = location.protocol === "https:" ? "wss:" : "ws:";
    const socket = new WebSocket(`${socketProtocol}//${location.host}/ws/integrations/stats`);
    socket.addEventListener("open", () => connection.textContent = "Ligado; atualiza apenas quando as estatísticas mudam.");
    socket.addEventListener("message", event => stats.textContent = JSON.stringify(JSON.parse(event.data), null, 2));
    socket.addEventListener("close", () => connection.textContent = "Ligação WebSocket terminada.");
    socket.addEventListener("error", () => connection.textContent = "Erro na ligação WebSocket.");

    const form = document.getElementById("github-form");
    form.addEventListener("submit", async event => {
        event.preventDefault();
        const output = document.getElementById("github-result");
        output.hidden = false;
        output.textContent = "A pesquisar no GitHub…";
        try {
            const body = new URLSearchParams({query: document.getElementById("query").value});
            const response = await fetch("/api/github/search-and-index", {method: "POST", body});
            const result = await response.json();
            if (!response.ok) {
                if (response.status === 401) {
                    output.textContent = "A conta GitHub não está ligada. Usa o link OAuth acima e volta a tentar.";
                    return;
                }
                throw new Error(result.message || `Pedido falhou (${response.status}).`);
            }
            output.textContent = JSON.stringify(result, null, 2);
        } catch (error) {
            output.textContent = error.message;
        }
    });
})();
