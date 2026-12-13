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
- Validação focada: a bateria completa (112 testes) passa — `BUILD SUCCESS` confirmado na tarefa 7 (2026-12-11); os testes MVC e OpenAI passam; a chamada real requer uma chave OpenAI válida.

## Extras

- HTTPS: não implementado; aplicar com proxy reverso/TLS na máquina do servidor web.
- Smartphone/tablet: a interface usa viewport responsiva em CSS; testado em telemóvel em 2026-12-13 via tethering (`http://10.213.72.55:8080`, firewall em perfil público era a única barreira). O dispositivo tem placa de rede instável, de modo a latência irregular é do telemóvel, não do sistema.

## Evidência prática ainda pendente

| Verificação | Estado neste ambiente | Próximo passo |
|---|---|---|
| Chamada real ao fornecedor de IA | `AI_API_KEY` e `AI_API_BASE_URL` já configurados no `.env`; a chamada real ainda não foi executada neste ambiente. | Arrancar o módulo web e testar `POST /api/ai/summary`; não partilhar a chave. |
| Chamada autenticada ao GitHub | `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET` e `GITHUB_REDIRECT_URI` já preenchidos no `.env`; a ligação de conta ainda não foi testada. | Arrancar o módulo web, ligar a conta em `/integrations` e testar `POST /api/github/search-and-index`. |
| Execução em duas máquinas | Procedimento documentado (`docs/DEFESA.md` no Windows e `docs/DEFESA_LINUX.md` no Linux), mas não executado. | Seguir o guia correspondente com os IPs reais e ambas as máquinas na mesma rede. |
| Firewall/RMI entre máquinas | Não verificável sem o segundo computador e a rede da defesa. | Testar TCP 1099 e a comunicação RMI dinâmica, limitada aos IPs das duas máquinas. |
| Relatório PDF | `report/main.pdf` compilado a 2026-12-11 (depois da última alteração ao `main.tex`), já alinhado com o estado final. | Regenerar apenas se o `.tex` for alterado antes da defesa. |
| Estado limpo para a defesa | Não apagado para preservar dados existentes (`data/barrel_1.dat` e `urls_queue.dat`). | Parar todos os processos e seguir a secção “Começar com estado limpo” em `docs/DEFESA.md` imediatamente antes da demonstração. |
| Extra mobile | Validado: a Web abriu no telemóvel em 2026-12-13 (tethering, `http://10.213.72.55:8080`); as páginas renderizam com o CSS responsivo. A lentidão observada é da placa de rede do dispositivo, não do sistema. | Opcional: repetir num dispositivo saudável para confirmar visualmente. |
| Extra HTTPS | Não implementado. | Opcional; configurar TLS num proxy reverso se escolhido pelo grupo. |
