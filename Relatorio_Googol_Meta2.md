# Relatório — Googol, Meta 2: Integração Web (Spring Boot) com RMI, WebSockets e REST

O Googol da Meta 1 é um motor de pesquisa distribuído em Java: uma **Gateway RMI** (fila de URLs, pesquisa agregada, estatísticas), réplicas de **Barrels** (índice invertido com multicast fiável) e **Downloaders** (crawlers em threads). A Meta 2 adicionou uma camada web em **Spring Boot 4 (MVC + Thymeleaf)** que encapsula o servidor RPC/RMI, **WebSockets** para estatísticas em tempo real e **serviços REST** com **OAuth 2.0** (GitHub) e resumo por IA. Nenhuma lógica de Meta 1 foi alterada: a camada web é um cliente RMI.

## 1. Arquitetura de software

Organização em pacotes (`src/`): `gateway/` (GatewayServer + UrlQueueService, o RMI Registry), `barrel/` (réplicas de armazenamento), `downloader/` (crawlers + ReliableMulticast), `client/` (cliente RMI de consola), `config/` (GoogolConfig) e `web/` (Meta 2): `web/mvc` (views Thymeleaf), `web/api` (endpoints REST), `web/websocket` (handler de estatísticas), `web/gateway` (adaptador RMI), `web/github` (OAuth + cliente da API do GitHub), `web/openai` (resumo IA e indexação do GitHub).

Processos e threads: (1) processo **Gateway** — exporta `GatewayService`/`UrlQueueService` via RMI e gerencia a fila persistente (`urls_queue.dat`); (2) processos **Barrel** — cada um é um objeto RMI com índice invertido e persistência em disco; (3) processo **Downloader** — N threads `Downloader` + thread de retransmissão do multicast (pendentes a 2 s); (4) processo **Spring Boot** — thread pool do Tomcat para HTTP, thread do agendador (`@Scheduled`) para monitorizar a Gateway, e as threads de atualização dos WebSockets partilham o Tomcat. A separação MVC: *views* (templates Thymeleaf em `src/main/resources/templates`), *controllers* (`WebPageController`, `WebApiController`), *model* (records de API como `SearchPage`, `SystemStats`, `IndexRequest`). A Gateway nunca é importada diretamente pelos controllers — todos passam pela interface `GatewayClient` (injeção de dependência), o que permite testar a camada web com um dublê.

## 2. Integração Spring Boot ↔ Servidor RPC/RMI

O ponto de entrada é `WebApplication` (`@SpringBootApplication @EnableScheduling`), que define timeouts RMI (2 s) antes do arranque. O adaptador `RmiGatewayClient` (implementa `GatewayClient`) faz `LocateRegistry.getRegistry(host, port).lookup("googol.gateway")` uma única vez e guarda o stub; host/porto vêm de `application.properties` (`googol.gateway.host/port`, overridáveis por variáveis de ambiente — é assim que, na demonstração em duas máquinas, o processo web corre na máquina do Barrel 2 e fala com a Gateway na máquina 1). Como o RMI não avisa a morte do servidor remoto, um método `@Scheduled(fixedDelayString="${googol.gateway.reconnect-interval-ms:5000}")` monitoriza a ligação a cada 5 s: tenta `getStats()`, e em caso de `RemoteException` descarta o stub (que é recriado no pedido seguinte) — resiliência *failover/recovery* do padrão Meta 1. As operações `search`, `indexUrl`, `getIncomingLinks`, `getStats` e `ack` usam um helper genérico `invoke` que centraliza o tratamento de falhas.

## 3. WebSockets

O handler `StatsWebSocketHandler` estende `TextWebSocketHandler` e é registado em `/ws/stats` e `/ws/integrations/stats` por `WebSocketConfig` (`@EnableWebSocket`). Mantém um `Set<WebSocketSession>` thread-safe; a ligação da Gateway (secção 2) publica cada `SystemStats` via `publish()`, que serializa para JSON (Jackson) e envia a todas as sessões, protegido por `synchronized(session)` (requisito do Tomcat: escrita não concorrente na mesma sessão). Deduz envios iguais e remove sessões fechadas com erro. O front-end (JavaScript em `templates/`) mostra, em tempo real: top 10 de pesquisas, Barrels ativos com o tamanho do índice e tempos médios de resposta em décimas de segundo — os campos pedidos pela Meta 2. Teste unitário: `StatsWebSocketHandlerTest`.

## 4. Serviços REST e OAuth 2.0

`WebApiController` (`@RestController @RequestMapping("/api")`) expõe: `GET /api/search` (pesquisa paginada), `POST /api/index` (envia URL para a fila; 202/400), `GET /api/links` (in-links), `GET /api/stats`, `POST /api/ai/summary` (resumo dos resultados por IA, chave em `ai.api.key`) e `POST /api/github/index` (indexa URLs de código do GitHub encontrados por pesquisa). Validação de entrada em todos; `WebApiExceptionHandler` devolve JSON de erro.

**OAuth 2.0 (GitHub)**: `GithubOAuthController` implementa o fluxo *authorization code*: `GET /oauth/github` gera um *state* aleatório (32 bytes, `SecureRandom`) guardado na sessão e redireciona para o authorize URI; `GET /oauth/github/callback` valida o *state* em tempo constante (mitiga CSRF), troca o *code* por *access token* (`GithubApiClient.exchangeCode`), faz `changeSessionId()` (mitiga fixação) e guarda o token na sessão. A pesquisa de código (`searchCode`, max. 5 ficheiros) usa `Authorization: Bearer <token>`; os URLs encontrados são enviados à Gateway via `indexUrl` por RMI. O formulário web `/github/index` usa `GITHUB_TOKEN` (variável de ambiente) sem browser. Testes: `GithubOAuthControllerTest`, `GithubApiClientTest` (com `HttpServer` local), `GithubIndexControllerTest`.

## 5. Testes de software

Bateria JUnit 5/Maven (`mvnw test`; 107 testes em 31 classes). Última execução: **todos os 107 testes passaram com sucesso** (BUILD SUCCESS, Surefire 11/12/2026), incluindo as integrações da camada Web, APIs REST, WebSockets, GitHub e OpenAI/IA.

| Teste (classe) | Descrição | Resultado |
|---|---|---|
| `AdvancedSearchTest` | ranking por título e exclusão `-termo` | Pass |
| `BarrelPersistenceTest` | persistência/recuperação do índice em disco | Pass |
| `BarrelRemoteRegistrationTest` | registo remoto de Barrels (token, falhas) | Pass |
| `BarrelSyncTest` | sincronização de réplicas nova/reiniciada | Pass |
| `CleanStateTest` | limpeza do índice e da fila | Pass |
| `ConfigPropertiesTest` | leitura de `googol.properties` | Pass |
| `DownloaderRetryTest` | retries transitórios (5xx, 429, timeout) e falha em 4xx | Pass |
| `EndToEndIndexingTest` | cliente → Gateway → Downloader → 2 Barrels → pesquisa | Pass |
| `GatewayExclusionSearchTest` | exclusões e separadores na pesquisa avançada | Pass |
| `GatewayFailoverTest` | failover com Barrel caído | Pass |
| `GatewayLoadBalancingTest` | round-robin, reinício, callback inalcançável | Pass |
| `GatewayReindexTest` | reindexação explícita sem ciclo | Pass |
| `GatewaySearchTest` | paginação, in-links, conjunção | Pass |
| `GatewayStatsTest` | estatísticas e callbacks | Pass |
| `MulticastParallelTest` | entrega paralela a Barrels com timeouts | Pass |
| `ParallelDownloadersTest` | downloaders em paralelo, entrega 1× | Pass |
| `RecursiveCrawlTest` | indexação recursiva | Pass |
| `ReplicationTest` | multicast fiável: retransmissão, idempotência | Pass |
| `StopWordsTest` / `DownloaderContentExtractionTest` | stop-words e extração de conteúdo | Pass |
| `UrlQueueTest` | fila: validação, persistência, at-least-once | Pass |
| `StatsWebSocketHandlerTest` | publicação/dedução de estatísticas via WebSocket | Pass |
| `WebApiControllerTest` | endpoints REST `/api/*` (MockMvc) | Pass |
| `WebPageControllerTest` | páginas MVC `/`, `/search`, `/github/index` | Pass |
| `RmiGatewayClientTest` | monitorização/reconexão do adaptador RMI | Pass |
| `GithubOAuthControllerTest` | fluxo OAuth: state, CSRF, sessão | Pass |
| `GithubApiClientTest` | troca code→token e pesquisa com servidor local | Pass |
| `GithubIndexControllerTest` | endpoint de indexação do GitHub (token em falta→401) | Pass |
| `GitHubIndexServiceTest` | integração GitHub/OpenAI (pesquisa e indexação de ficheiros) | Pass |
| `OpenAiSummaryServiceTest` | resumo dos resultados via API de IA | Pass |

## 6. Distribuição de tarefas

O grupo (2 elementos) partilhou as metas; a divisão efetiva, visível no histórico Git:

- **Ivo Guerreiro Rosa** — arquitetura e Meta 1 (Gateway, fila persistente com *at-least-once*, Barrels, clientes); reorganização modular dos pacotes; retries do Downloader e multicast paralelo/fiável; **Meta 2: adaptador RMI no Spring (`RmiGatewayClient`), controllers MVC/REST, página de integrações**; documentação, checklist de cobertura e guias de defesa; bateria de testes.
- **Gonçalo (MCLovin2004)** — melhorias do Downloader (user-agent, tratamento de erros); **sincronização bilateral de Barrels**; **Web: arranque Spring, WebSocket de estatísticas consolidado e página `/integrations`**; **OAuth 2.0 GitHub e serviços REST `/api`**; configuração por ambiente (`application.properties`, variáveis).

Decisões relevantes para um novo membro: (i) a Gateway continua a ser a autoridade de deduplicação — a camada web nunca guarda estado de crawling; (ii) toda a comunicação web→RMI passa por `GatewayClient`, permitindo substituir o adaptador (ex.: por um de teste) sem tocar nos controllers; (iii) novos REST services seguem o padrão *controller fino + service + records* usado em `web/api` e `web/openai`; (iv) testes de RMI estendem `GatewayTestSupport` (registry isolado, porta livre) e os de web usam `MockMvc`/`HttpServer` locais, sem Internet.

**Arranque**: `mvnw package` → Gateway (`GatewayServer 1099`), Barrels (`BarrelServer <id> 1099`), Downloaders (`DownloaderMain`) e web (`mvnw spring-boot:run`, porta 8080). O procedimento em duas máquinas e a limpeza de estado para a defesa estão em `docs/DEFESA.md` e `test/TESTES.md`.
