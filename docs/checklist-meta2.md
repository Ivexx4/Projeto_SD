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
| Gerar texto contextualizado com IA | Implementado | `POST /api/ai/summary`, `OpenAiSummaryService`, `OpenAiSummaryServiceTest` |

## Pontos obrigatórios

- Aplicação distribuída por várias máquinas: procedimento manual documentado no README e em `test/TESTES.md`.
- HTML separado da lógica Java: Thymeleaf em `src/main/resources/templates`, JavaScript em `src/main/resources/static`.
- Código legível e documentado: Javadoc, nomes descritivos e separação por camadas.
- Execução sem erros: validada pela bateria Maven.

## Extras

- HTTPS: não implementado; aplicar com proxy reverso/TLS na máquina do servidor web.
- Smartphone/tablet: a interface usa viewport responsiva em CSS; ainda não foi submetido teste físico em dispositivo.
