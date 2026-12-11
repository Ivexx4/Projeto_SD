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
| Indexar URLs encontrados no GitHub | Implementado | `POST /api/github/search-and-index` (OAuth), `GithubIndexControllerTest` |
| Resumir resultados com IA | Implementado | OpenAI em `POST /api/ai/summary`; testes simulados |

## Pontos obrigatórios

- Aplicação distribuída por várias máquinas: procedimento manual documentado no README e em `test/TESTES.md`.
- HTML separado da lógica Java: Thymeleaf em `src/main/resources/templates`, JavaScript em `src/main/resources/static`.
- Código legível e documentado: Javadoc, nomes descritivos e separação por camadas.
- Validação focada: os testes MVC e OpenAI passam; a chamada real requer uma chave OpenAI válida.

## Extras

- HTTPS: não implementado; aplicar com proxy reverso/TLS na máquina do servidor web.
- Smartphone/tablet: a interface usa viewport responsiva em CSS; ainda não foi submetido teste físico em dispositivo.

## Evidência prática ainda pendente

| Verificação | Estado neste ambiente | Próximo passo |
|---|---|---|
| Chamada real ao fornecedor de IA | Não executada neste ambiente. | Configurar `AI_API_KEY` localmente e testar a integração; não partilhar a chave. |
| Chamada autenticada ao GitHub | Não executada; a OAuth App não está configurada. | Preencher `GITHUB_CLIENT_ID`/`GITHUB_CLIENT_SECRET` no `.env` e ligar a conta em `/integrations` para testar `POST /api/github/search-and-index`. |
| Execução em duas máquinas | Procedimento documentado, mas não executado. | Seguir `docs/DEFESA.md` com os IPs reais e ambas as máquinas na mesma rede. |
| Firewall/RMI entre máquinas | Não verificável sem o segundo computador e a rede da defesa. | Testar TCP 1099 e a comunicação RMI dinâmica, limitada aos IPs das duas máquinas. |
| Relatório PDF final | Código-fonte do relatório atualizado; compilador LaTeX indisponível neste PC/WSL. | Instalar/usar MiKTeX, TeX Live ou Tectonic e compilar `report/main.tex`. |
| Estado limpo para a defesa | Não apagado para preservar dados existentes (`data/barrel_1.dat` e `urls_queue.dat`). | Parar todos os processos e seguir a secção “Começar com estado limpo” em `docs/DEFESA.md` imediatamente antes da demonstração. |
| Extra mobile | CSS responsivo implementado; sem teste num dispositivo físico. | Confirmar visualmente num telemóvel/tablet se o extra for apresentado. |
| Extra HTTPS | Não implementado. | Opcional; configurar TLS num proxy reverso se escolhido pelo grupo. |
