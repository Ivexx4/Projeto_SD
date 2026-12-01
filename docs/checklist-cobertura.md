# Cobertura da checklist da Meta 1

Este documento liga cada ponto de `sd_checklist_meta1_2027.pdf` a um teste
automatizado, a um documento do relatório ou a um procedimento manual.

A fonte de verdade legível por máquina é [`checklist-cobertura.tsv`](checklist-cobertura.tsv).
O teste `ChecklistTraceabilityTest` valida esse manifesto: confirma que todos os
pontos existem uma só vez, que as referências `AUTO` apontam para métodos `@Test`
reais e que as referências `DOC` apontam para ficheiros existentes. Se um teste for
renomeado ou um capítulo do relatório desaparecer, a bateria falha.

## Legenda dos estados

| Estado | Significado |
|---|---|
| `AUTO` | Verificado por um teste JUnit indicado em `Classe#metodo`. |
| `DOC` | Coberto por um ficheiro do relatório indicado na referência. |
| `MANUAL` | Procedimento humano descrito em [`../test/TESTES.md`](../test/TESTES.md); não é automatizável. |
| `SUITE` | Verificado por toda a bateria automatizada (passar sem falhas). |
| `NONE` | Ponto extra não implementado; a justificação está nas notas. |

## Requisitos funcionais (7 × 8 pontos)

| ID | Descrição | Estado | Teste / documento |
|---|---|---|---|
| RF1 | Indexar um novo URL indicado pelo utilizador | `AUTO` | `EndToEndIndexingTest#urlDoUtilizadorFicaPesquisavel` |
| RF2 | Indexação iterativa e recursiva dos URLs descobertos | `AUTO` | `RecursiveCrawlTest#indexaTodosOsUrlsDescobertos` |
| RF3 | Pesquisar um conjunto de palavras (conjunção) | `AUTO` | `GatewaySearchTest#conjuncaoDeTermos` |
| RF4 | Ordenar resultados por número de in-links | `AUTO` | `GatewaySearchTest#ordenacaoPorInLinks` |
| RF5 | Listar páginas com ligações para uma página | `AUTO` | `GatewaySearchTest#consultaDeInLinks` |
| RF6 | Estatísticas em tempo real | `AUTO` | `GatewayStatsTest#pesquisaNotificaAlteracao` |
| RF7 | Apresentar resultados 10 em 10 | `AUTO` | `GatewaySearchTest#primeiraPagina`, `GatewaySearchTest#paginasSeguintes` |

## Tolerância a falhas (7 × 5 pontos)

| ID | Descrição | Estado | Teste |
|---|---|---|---|
| TF1 | Informação idêntica em todos os Barrels | `AUTO` | `ReplicationTest#entregaIdenticaATodasAsReplicas`, `MulticastParallelTest#replicaLentaNaoAtrasaRapida` |
| TF2 | Serviço correto com pelo menos um Barrel e a Gateway | `AUTO` | `GatewayLoadBalancingTest#continuaAServirComUmSoBarrel` |
| TF3 | Barrels recuperam o estado após uma queda | `AUTO` | `BarrelSyncTest#barrelReiniciadoRecuperaEstado` |
| TF4 | Balanceamento de carga das pesquisas | `AUTO` | `GatewayLoadBalancingTest#roundRobinDistribuiPesquisas` |
| TF5 | Downloaders executam em paralelo | `AUTO` | `ParallelDownloadersTest#downloadersProcessamEmParaleloSemDuplicar`, `DownloaderRetryTest#servidorFalhaDuasVezesDepoisSucesso` |
| TF6 | A Gateway recupera de avarias internas | `AUTO` | `GatewayLoadBalancingTest#gatewayReiniciaEServeNovosPedidos`, `GatewayLoadBalancingTest#listenerInalcancavelNaoAfetaPesquisas` |
| TF7 | Cada pedido de indexação é respondido por um só Downloader | `AUTO` | `ParallelDownloadersTest#downloadersProcessamEmParaleloSemDuplicar` |

## Relatório (9 pontos)

| ID | Descrição | Estado | Documento |
|---|---|---|---|
| R1 | Tabela de testes com descrição e pass/fail | `DOC` | `report/tables/testes.tex` |
| R2 | Arquitetura detalhada | `DOC` | `report/chapters/02_arquitetura.tex` |
| R3 | Detalhes de RPC/RMI | `DOC` | `report/chapters/08_rmi.tex` |
| R4 | Replicação e reliable multicast | `DOC` | `report/chapters/04_multicast.tex`, `report/chapters/05_barrels.tex` |
| R5 | Distribuição de tarefas | `DOC` | `report/tables/distribuicao_tarefas.tex` |

## Extras (até 5 pontos)

| ID | Descrição | Estado | Notas |
|---|---|---|---|
| X1 | Aprendizagem computacional distribuída (5 p.) | `NONE` | Não implementado. |
| X2 | Índice Bloom ou WordID → DocIDs (5 p.) | `NONE` | O índice invertido em memória foi a opção adotada. |
| X3 | Pesquisas avançadas / ranking (4 p.) | `AUTO` | `AdvancedSearchTest#rankingComBonusNoTitulo`, `AdvancedSearchTest#exclusaoDeTermos` |
| X4 | Um novo Storage Barrel sincroniza-se (5 p.) | `AUTO` | `BarrelSyncTest#novoBarrelSincronizaIndiceComExistente` |
| X5 | Outros extras | `NONE` | Sem extras adicionais. |

## Pontos obrigatórios

| ID | Descrição | Estado | Cobertura |
|---|---|---|---|
| M1 | Pontualidade (−10) | `MANUAL` | Ver [`../test/TESTES.md`](../test/TESTES.md#9-defesa). |
| M2 | Correr distribuído por máquinas (−10) | `MANUAL` | Procedimento de duas máquinas em [`../test/TESTES.md`](../test/TESTES.md#8-execução-em-duas-máquinas). |
| M3 | Configuração em `.properties` sem recompilar (−5) | `AUTO` | `ConfigPropertiesTest#todasAsChavesDocumentadasExistem` |
| M4 | Sem erros, exceções ou avarias (−5) | `SUITE` | Toda a bateria (`mvnw test`) tem de passar. |
| M5 | Código legível e documentado (−5) | `MANUAL` | Javadoc e revisão da equipa. |

## Defesa

| ID | Descrição | Estado | Cobertura |
|---|---|---|---|
| D1 | Chegar 15 minutos antes | `MANUAL` | [`../test/TESTES.md`](../test/TESTES.md#9-defesa). |
| D2 | Duas máquinas preparadas | `MANUAL` | [`../test/TESTES.md`](../test/TESTES.md#8-execução-em-duas-máquinas). |
| D3 | Máquina 1: 1 Downloader + 1 Barrel + Gateway | `MANUAL` | Comandos em [`../test/TESTES.md`](../test/TESTES.md#8-execução-em-duas-máquinas). |
| D4 | Máquina 2: 1 Downloader + 1 Barrel + 1 Cliente | `MANUAL` | Comandos em [`../test/TESTES.md`](../test/TESTES.md#8-execução-em-duas-máquinas). |
| D5 | Apagar dados de teste (estado limpo) | `AUTO` | `CleanStateTest#limparIndiceEDadosDeTeste` |

## Resumo

| Categoria | Pontos | Cobertura automática/documentada |
|---|---|---|
| RF | 7 | 7 `AUTO` |
| TF | 7 | 7 `AUTO` |
| R | 5 | 5 `DOC` |
| X | 5 | 1 `AUTO`, 4 `NONE` justificados |
| M | 5 | 1 `AUTO`, 1 `SUITE`, 3 `MANUAL` |
| D | 5 | 1 `AUTO`, 4 `MANUAL` |

A bateria tem **69 testes** (19 classes), todos verdes:

```text
AdvancedSearchTest 2 · BarrelPersistenceTest 6 · BarrelRemoteRegistrationTest 3 · 
BarrelSyncTest 6 · CleanStateTest 2 · ConfigPropertiesTest 4 · 
DownloaderRetryTest 5 · EndToEndIndexingTest 1 · GatewayExclusionSearchTest 3 · 
GatewayReindexTest 1 · GatewayFailoverTest 2 · GatewayLoadBalancingTest 4 · 
GatewaySearchTest 6 · GatewayStatsTest 5 · MulticastParallelTest 3 · 
ParallelDownloadersTest 1 · RecursiveCrawlTest 1 · ReplicationTest 4 · UrlQueueTest 10
```
