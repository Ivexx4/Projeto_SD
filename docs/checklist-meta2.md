# Cobertura da checklist da Meta 2

## Requisitos funcionais

| Ponto | Estado | Evidência |
|---|---|---|
| Indexar novo URL introduzido pelo utilizador | Implementado | Interface web `/`, endpoint `POST /api/index`, `WebPageControllerTest`, `WebApiControllerTest` |
| Indexação iterativa e recursiva | Implementado | Downloader e `RecursiveCrawlTest` |
| Pesquisa por conjunto de palavras | Implementado | Gateway RMI e `GatewaySearchTest` |
| Ordenação por ligações recebidas | Implementado | `GatewaySearchTest#ordenacaoPorInLinks` |
| Consultar páginas com ligações para uma página | Implementado | Interface `/links`, `GET /api/links`, `GatewaySearchTest#consultaDeInLinks` |
| Resultados paginados de 10 em 10 | Implementado | `SearchPage` e `GatewaySearchTest` |

## Grupos de 3

| Ponto | Estado | Evidência |
|---|---|---|
| Remoção de palavras vazias em várias línguas | Implementado | `StopWords`, aplicação no Downloader e Gateway, `StopWordsTest` |

## WebSockets

| Ponto | Estado | Evidência |
|---|---|---|
| Estatísticas em tempo real | Implementado | `/ws/stats`, `StatsWebSocketHandler`, `StatsWebSocketHandlerTest` |
| Top 10 pesquisas | Implementado | `SystemStats.topQueries`, `GatewayServer.computeStats` |
| Barrels ativos e tamanho do índice | Implementado | `SystemStats.barrelIndexSizes`, painel web |
| Tempos de resposta em décimas de segundo | Implementado | `SystemStats.avgResponseDeciseconds` |

## APIs REST

| Ponto | Estado | Evidência |
|---|---|---|
| Indexar URLs encontrados no GitHub | Implementado | `POST /api/github/index`, formulário web `/github/index`, `GitHubIndexServiceTest`, `WebApiControllerTest`, `WebPageControllerTest` |
| Gerar texto contextualizado com IA | Implementado | Gemini automático em `/search` (`GeminiSummaryService`) e OpenAI em `POST /api/ai/summary`; testes simulados |

## Pontos obrigatórios

- Aplicação distribuída por várias máquinas: procedimento manual documentado no README e em `test/TESTES.md`.
- HTML separado da lógica Java: Thymeleaf em `src/main/resources/templates`, JavaScript em `src/main/resources/static`.
- Código legível e documentado: Javadoc, nomes descritivos e separação por camadas.
- Execução sem erros: testes focados de Gemini e MVC passaram; validação completa atualizada para 93 testes.

## Extras

- HTTPS: não implementado; aplicar com proxy reverso/TLS na máquina do servidor web.
- Smartphone/tablet: a interface usa viewport responsiva em CSS; ainda não foi submetido teste físico em dispositivo.

## Evidência prática ainda pendente

| Verificação | Estado neste ambiente | Próximo passo |
|---|---|---|
| Chamada real à OpenAI/Gemini | Não executada; `OPENAI_API_KEY` e `GEMINI_API_KEY` não estão configuradas. | Configurar a chave pretendida localmente e testar a integração; não partilhar a chave. |
| Chamada autenticada ao GitHub | Não executada; `GITHUB_TOKEN` não está configurado. | Configurar o token no terminal do servidor Web e testar `/api/github/index`. |
| Execução em duas máquinas | Procedimento documentado, mas não executado. | Seguir `docs/DEFESA.md` com os IPs reais e ambas as máquinas na mesma rede. |
| Firewall/RMI entre máquinas | Não verificável sem o segundo computador e a rede da defesa. | Testar TCP 1099 e a comunicação RMI dinâmica, limitada aos IPs das duas máquinas. |
| Relatório PDF final | Código-fonte do relatório atualizado; compilador LaTeX indisponível neste PC/WSL. | Instalar/usar MiKTeX, TeX Live ou Tectonic e compilar `report/main.tex`. |
| Estado limpo para a defesa | Não apagado para preservar dados existentes (`data/barrel_1.dat` e `urls_queue.dat`). | Parar todos os processos e seguir a secção “Começar com estado limpo” em `docs/DEFESA.md` imediatamente antes da demonstração. |
| Extra mobile | CSS responsivo implementado; sem teste num dispositivo físico. | Confirmar visualmente num telemóvel/tablet se o extra for apresentado. |
| Extra HTTPS | Não implementado. | Opcional; configurar TLS num proxy reverso se escolhido pelo grupo. |
