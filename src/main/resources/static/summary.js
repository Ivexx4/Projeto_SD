(() => {
    const button = document.getElementById("summary-button");
    const status = document.getElementById("summary-status");
    const output = document.getElementById("summary-output");
    if (!button || !status || !output) {
        return;
    }

    button.addEventListener("click", async () => {
        button.disabled = true;
        status.hidden = false;
        status.className = "notice";
        status.textContent = "A pedir resumo à OpenAI…";
        output.hidden = true;

        try {
            const response = await fetch("/api/ai/summary", {
                method: "POST",
                headers: {"Content-Type": "application/json"},
                body: JSON.stringify({
                    query: button.dataset.query,
                    page: Number(button.dataset.page)
                })
            });
            const data = await response.json();
            if (!response.ok) {
                throw new Error(data.error || "Não foi possível gerar o resumo.");
            }
            output.textContent = data.summary;
            output.hidden = false;
            status.hidden = true;
        } catch (error) {
            status.className = "notice error";
            status.textContent = error.message;
        } finally {
            button.disabled = false;
        }
    });
})();
