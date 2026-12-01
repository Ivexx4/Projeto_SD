Este guia explica, passo a passo, como correr a bateria automatizada, como
interpretar os resultados, como acrescentar novos testes e como executar os
procedimentos manuais da checklist (incluindo a defesa em duas máquinas).

- Cobertura ponto a ponto: [`../docs/checklist-cobertura.md`](../docs/checklist-cobertura.md)
- Manifesto legível por máquina: [`../docs/checklist-cobertura.tsv`](../docs/checklist-cobertura.tsv)
- Relatório: `../main.pdf`

---

## 1. Pré-requisitos

- JDK 17 ou superior (`java -version`).
- Na primeira execução, ligação à Internet para o Maven Wrapper descarregar
  plugins e o jsoup.
- Nenhum servidor Googol pode estar a usar a porta 1099 durante os testes: cada
  teste cria o seu próprio RMI Registry num porto livre e um ficheiro de fila
  temporário.
- Executar sempre a partir da raiz do projeto (a pasta que contém `../pom.xml`).

---

## 2. Correr toda a bateria

Windows (PowerShell), na raiz:

```powershell
.\mvnw.cmd test
```

Linux/macOS:

```bash
./mvnw test
```

A bateria tem **69 testes** em 19 classes. No fim deve aparecer algo como:

```text
[INFO] Tests run: 69, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Nota sobre o PowerShell

Se a saída do Maven aparecer como erro no PowerShell, confirme o código de saída
e o resumo produzido pelo Surefire. Para guardar e mostrar a saída completa sem
perder o código de saída do Maven:

```powershell
$ErrorActionPreference = 'Continue'
.\mvnw.cmd test *> target\test-output.log
$mavenExitCode = $LASTEXITCODE
Get-Content target\test-output.log
if ($mavenExitCode -ne 0) {
    throw "Maven terminou com código $mavenExitCode"
}
```

---

## 3. Correr um teste ou uma classe

Uma classe:

```powershell
.\mvnw.cmd -Dtest=BarrelSyncTest test
```

Um método:

```powershell
.\mvnw.cmd -Dtest=BarrelSyncTest#novoBarrelSincronizaIndiceComExistente test
```

Várias classes (separadas por vírgula):

```powershell
.\mvnw.cmd -Dtest=BarrelSyncTest,ReplicationTest test
```

Linux/macOS: trocar `.\mvnw.cmd` por `./mvnw`.

---

## 4. Onde ver os resultados

Depois de cada execução:

| Caminho                                     | Conteúdo                                           |
| ------------------------------------------- | -------------------------------------------------- |
| `target/surefire-reports/<Classe>.txt`      | Resumo e stack trace de cada classe                |
| `target/surefire-reports/TEST-<Classe>.xml` | Resultado detalhado por teste                      |
| `target/test-output.log`                    | Saída completa, se usar o comando com `Tee-Object` |

Para listar apenas falhas no PowerShell:

```powershell
Select-String -Path target\surefire-reports\*.txt -Pattern 'FAILURE|ERROR'
```

---

## 5. Como os testes estão organizados

| Classe                          | Testes | O que valida                                                                     |
| ------------------------------- | -----: | -------------------------------------------------------------------------------- |
| `AdvancedSearchTest`            |      2 | Ranking por título e exclusão de termos (`-termo`)                               |
| `BarrelPersistenceTest`         |      6 | Persistência do índice em disco, recuperação e gravação periódica               |
| `BarrelRemoteRegistrationTest`  |      3 | Registo remoto de Barrels via Gateway (token, ID autorizado, falhas)             |
| `BarrelSyncTest`                |      6 | Novo Barrel sincroniza; Barrel reiniciado recupera estado                        |
| `CleanStateTest`                |      2 | Limpeza do índice e da fila antes da defesa                                      |
| `ConfigPropertiesTest`          |      4 | Chaves, valores e leitura de `../googol.properties`                              |
| `DownloaderRetryTest`           |      5 | Retries em falhas transitórias (5xx, 429, timeout); falha em 4xx                  |
| `EndToEndIndexingTest`          |      1 | Cliente → Gateway → Downloader → 2 Barrels → pesquisa                            |
| `GatewayExclusionSearchTest`    |      3 | Pesquisa avançada com exclusões (`-termo`): exclusão, separadores e página vazia |
| `GatewayReindexTest`            |      1 | Reindexação explícita (indexUrl) de URL já processado reprocessa sem ciclo timeout |
| `GatewayFailoverTest`           |      2 | Failover com um Barrel caído; erro sem Barrels                                   |
| `GatewayLoadBalancingTest`      |      4 | Round-robin, um só Barrel, reinício, callback inalcançável                       |
| `GatewaySearchTest`             |      6 | Paginação, in-links, conjunção, normalização                                     |
| `GatewayStatsTest`              |      5 | Estatísticas e callbacks                                                         |
| `MulticastParallelTest`         |      3 | Paralelismo e timeouts na entrega a Barrels (réplicas lentas/falhadas)           |
| `ParallelDownloadersTest`       |      1 | Downloaders em paralelo e entrega exatamente uma vez                             |
| `RecursiveCrawlTest`            |      1 | Indexação iterativa/recursiva                                                    |
| `ReplicationTest`               |      4 | Reliable multicast: identidade, retransmissão, descoberta dinâmica, idempotência |
| `UrlQueueTest`                  |     10 | Validação, persistência e semântica at-least-once                                |

Quase todas as classes estendem `GatewayTestSupport`, que oferece:

- `registry` / `remote`: RMI Registry isolado e a sua vista remota;
- `queueFile`: ficheiro de fila temporário;
- `startBarrel(id, paginas, termo)`: cria e registra um Barrel;
- `startGateway()` / `restartGateway()` / `closeGateway()`;
- `stopBarrel(barrel)`: simula uma queda abrupta;
- `track(objetoRemoto)`: desexporta automaticamente no fim;
- `await(condicao, timeoutMs)`: espera assíncrona sem `Thread.sleep` fixo.

No fim de cada teste, `@AfterEach` fecha a Gateway, desexporta os objetos remotos,
destrói o Registry e apaga o ficheiro temporário.

---

## 6. Acrescentar um teste novo (tutorial)

### Passo 1 — Identificar o ponto da checklist

Consulte [`../docs/checklist-cobertura.md`](../docs/checklist-cobertura.md). Se o ponto já tiver
um teste, acrescente uma asserção a esse teste. Se não tiver, crie uma classe.

### Passo 2 — Criar o ficheiro em ``

Os testes ficam em ``(não em`src/test/java`). O pacote é o default, tal
como o código de produção.

Exemplo completo — `test/ExemploTest.java`:

```java
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Exemplo mínimo de teste de integração com a Gateway e um Barrel. */
class ExemploTest extends GatewayTestSupport {

    @Test
    @DisplayName("Um Barrel vazio responde com zero resultados")
    void barrelVazioNaoDevolveResultados() throws Exception {
        startBarrel("1", 0, "irrelevante");
        startGateway();

        assertEquals(0, gateway.search("qualquer", 0).getTotalResults(),
                "Sem páginas indexadas não há resultados");
    }
}
```

Regras práticas:

1. Estenda `GatewayTestSupport` se precisar de RMI, Gateway ou Barrels.
2. Use `startBarrel(...)`, `startGateway()` e `track(...)`; não crie registries
   nem portas fixas.
3. Use nomes de métodos em português e `@DisplayName` descritivo.
4. Todas as asserções devem ter uma mensagem que explique a falha.
5. Para esperar por operações assíncronas use `await(...)`, nunca um
   `Thread.sleep` longo.
6. Feche threads/HTTP/multicast em `@AfterEach` (ver `ParallelDownloadersTest`).
7. Não dependa da Internet: use `com.sun.net.httpserver.HttpServer` local.

### Passo 3 — Correr só o teste novo

```powershell
.\mvnw.cmd -Dtest=ExemploTest test
```

### Passo 4 — Correr a bateria completa

```powershell
.\mvnw.cmd test
```

Confirme `Failures: 0, Errors: 0` nos relatórios. Testes que passam isolados mas
falham em conjunto normalmente indicam estado partilhado (porta fixa, ficheiro
ou variável estática); isole esse estado no próprio teste.

### Passo 5 — Atualizar a rastreabilidade

1. Abra [`../docs/checklist-cobertura.tsv`](../docs/checklist-cobertura.tsv).
2. Altere a linha do ponto para `AUTO` e indique `Classe#metodo`.
3. Atualize a tabela correspondente em [`../docs/checklist-cobertura.md`](../docs/checklist-cobertura.md).
4. Atualize `../report/tables/testes.tex` e o total de testes em `README.md`,
   `report/chapters/11_resultados.tex` e neste guia.
5. Volte a correr `.\mvnw.cmd test`: o `ChecklistTraceabilityTest` falha se a
   referência não existir.

Formato de uma linha do TSV (6 colunas separadas por tabulação):

```text
RF8	Requisitos Funcionais	Descrição do novo ponto	AUTO	ExemploTest#barrelVazioNaoDevolveResultados	Nota opcional
```

Estados aceites: `AUTO`, `DOC`, `MANUAL`, `SUITE`, `NONE`.

### Passo 6 — Acrescentar um ponto novo à checklist (opcional)

Se a checklist oficial tiver um ponto que ainda não está no manifesto:

1. Acrescente o ID à lista `IDS` de `ChecklistTraceabilityTest`.
2. Acrescente a linha ao TSV.
3. Indique `AUTO` (com teste real), `DOC` (com ficheiro existente), `MANUAL`
   (com justificação) ou `NONE` (com justificação).
4. Atualize o Markdown e o relatório.
5. Corra a bateria.

---

## 7. Sincronização de um novo Storage Barrel

### Teste automatizado

`BarrelSyncTest` e `BarrelRemoteRegistrationTest` cobrem o ponto X4, TF3 e o registo remoto:

- `novoBarrelSincronizaIndiceComExistente` — um Barrel vazio copia o snapshot de
  `BarrelService_1` (25 páginas, índice invertido e in-links);
- `barrelReiniciadoRecuperaEstado` — um Barrel que cai e arranca vazio recupera o
  estado da réplica sobrevivente;
- `semReplicaDeOrigemNaoSincroniza` — sem outra réplica não altera nada;
- `naoSobrescreveIndiceLocal` — um Barrel com dados não é substituído;
- `gatewayPesquisaNoBarrelSincronizado` — a Gateway pesquisa no Barrel novo;
- `registryNuloNaoFalha` — o método aceita `null` sem exceção.

Correr apenas estes testes:

```powershell
.\mvnw.cmd -Dtest=BarrelSyncTest test
```

### Procedimento manual (demonstração)

Cada processo Java deve ser iniciado num terminal PowerShell separado; deixe-o
aberto e avance para o terminal seguinte.

1. Arrancar a Gateway:
   ```powershell
   java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099
   ```
2. Arrancar o primeiro Barrel:
   ```powershell
   java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 1 1099
   ```
3. Arrancar um Downloader e indexar alguns URLs pelo cliente. Confirme com uma
   pesquisa que existem resultados.
4. Arrancar o segundo Barrel:
   ```powershell
   java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 2 1099
   ```
5. Na consola do Barrel 2 deve aparecer:
   ```text
   Sincronização automática: índice copiado de Barrel_1 (N páginas).
   Barrel 2 sincronizado com uma réplica existente.
   ```
6. No cliente, a opção `4` (estatísticas) deve mostrar os dois Barrels com o
   mesmo tamanho de índice. A opção `1` deve devolver os mesmos resultados,
   independentemente da réplica escolhida pelo round-robin.

Se o Barrel 2 arrancar com dados locais (por exemplo, dados sintéticos), a
sincronização é ignorada de propósito para não sobrescrever o índice local.

---

## 8. Execução em duas máquinas

Este procedimento cobre M2 (execução distribuída) e D2–D4. As máquinas têm de
estar na mesma rede e conseguir contactar-se. Substitua os IPs pelos reais.
Em cada máquina, iniciar cada comando Java num terminal PowerShell separado.

Exemplo desta demonstração:

- **Máquina 1 (Gateway + Barrels 1 e 3 + Downloader 1):** `172.20.10.3`
- **Máquina 2 (Barrel 2 + Downloader 2 + cliente):** `172.20.10.2`

Antes de arrancar, definir o mesmo valor secreto não vazio em
`barrel.registration.token` no `googol.properties` das duas máquinas. O Barrel 2
pede à Gateway que o registe no Registry local; o Registry RMI padrão não aceita
`rebind` remoto.

### Máquina 1 — Gateway + Barrels 1 e 3 + Downloader 1 (`172.20.10.3`)

```powershell
# 1. Gateway (cria o RMI Registry e fica à escuta em 1099)
java "-Djava.rmi.server.hostname=172.20.10.3" -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099

# 2. Barrel 1 (regista-se no Registry local da máquina 1)
java "-Djava.rmi.server.hostname=172.20.10.3" -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 1 1099

# 3. Barrel 3 (também fica no Registry local)
java "-Djava.rmi.server.hostname=172.20.10.3" -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 3 1099

# 4. Downloader 1 (liga-se à Gateway da máquina 1)
#    Uso: DownloaderMain [host] [porto] [nThreads] [idsRéplicas] [idInicial]
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.downloader.DownloaderMain 172.20.10.3 1099 1 1,2,3 1
```

### Máquina 2 — Barrel 2 + Downloader 2 + Cliente (`172.20.10.2`)

```powershell
# 1. Barrel 2: anuncia o IP desta máquina e regista-se na Gateway da máquina 1
#    Uso: BarrelServer [id] [porto] [hostRegistry]
java "-Djava.rmi.server.hostname=172.20.10.2" -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 2 1099 172.20.10.3

# 2. Downloader 2 (ID diferente do Downloader 1)
#    Uso: DownloaderMain [host] [porto] [nThreads] [idsRéplicas] [idInicial]
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.downloader.DownloaderMain 172.20.10.3 1099 1 1,2,3 2

# 3. Cliente
#    Uso: GoogolClient [host] [porto]
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.client.GoogolClient 172.20.10.3 1099
```

Os IDs dos Barrels têm de constar em `barrel.replicas=1,2,3` nos dois
`googol.properties`. O último argumento do `DownloaderMain` define o ID inicial:
`1` no primeiro PC e `2` no segundo, distinguindo as mensagens nos terminais.

Notas importantes:

- `-Djava.rmi.server.hostname=<IP>` é obrigatório nas máquinas que exportam
  objetos RMI (Gateway, Barrels), para que os stubs contenham um endereço
  alcançável pela outra máquina.
- A firewall de ambas as máquinas tem de permitir o porto 1099 e os portos
  dinâmicos usados pelo RMI. Em redes restritas, configure também
  `-Djava.rmi.server.port` / `-Djava.rmi.server.randomIDs` ou abra a aplicação
  Java na firewall.
- A ordem é: Gateway → Barrels → Downloaders → Cliente.
- Se o Barrel 2 arrancar depois do Barrel 1 já ter dados, deve sincronizar
  automaticamente (secção 7) e o log confirma a cópia.

### Verificação rápida

Na máquina 2:

```powershell
ping 172.20.10.3
```

No cliente, pesquise um termo e consulte as estatísticas (opção `4`): devem
aparecer `Barrel_1`, `Barrel_2` e `Barrel_3`.

---

## 9. Defesa

Checklist dos pontos manuais (M1, M2, M5, D1–D5):

- [ ] **D1** — Chegar 15 minutos antes e ligar as duas máquinas.
- [ ] **D2** — Duas máquinas na mesma rede, com o projeto compilado
      (`.\mvnw.cmd clean package`) e os IPs confirmados.
- [ ] **D3** — Máquina 1 com Gateway, Barrel 1 e Downloader 1 (secção 8).
- [ ] **D4** — Máquina 2 com Barrel 2, Downloader 2 e Cliente (secção 8).
- [ ] **D5** — Apagar os dados de teste antes da demonstração:
  1. parar Gateway, Barrels, Downloaders e clientes;
  2. apagar `urls_queue.dat` (ou o `queue.file` configurado);
  3. reiniciar a Gateway e os Barrels;
  4. confirmar no cliente que uma pesquisa devolve zero resultados.
- [ ] **M1** — Pontualidade.
- [ ] **M2** — Mostrar as duas máquinas a correr e as estatísticas com três Barrels.
- [ ] **M5** — Código legível e documentado: abrir o Javadoc de uma classe e
      explicar a divisão de responsabilidades.

O `CleanStateTest` automatiza a verificação do D5:

```powershell
.\mvnw.cmd -Dtest=CleanStateTest test
```

---

## 10. Resolução de problemas

| Sintoma                                      | Causa provável                                             | Solução                                                                 |
| -------------------------------------------- | ---------------------------------------------------------- | ----------------------------------------------------------------------- |
| `Address already in use` / `ExportException` | Já existe um Registry em 1099                              | Parar a instância antiga ou usar outro porto                            |
| Maven aparece como erro no PowerShell        | O processo Maven terminou com erro ou escreveu em `stderr` | Usar o diagnóstico da secção 2 e confirmar `../target/surefire-reports` |
| `ClassNotFoundException` ao correr um `main` | Classpath sem `../target/classes`                          | Usar `-cp "target/classes;target/dependency/*"`                         |
| `Connection refused` na máquina 2            | Registry/firewall                                          | Confirmar `GatewayServer 1099` na máquina 1 e abrir o porto             |
| Barrel 2 não sincroniza                      | Barrel 1 ainda vazio ou Barrel 2 já tem dados              | Indexar primeiro e arrancar o Barrel 2 vazio                            |
| `mvnw` não encontrado                        | Falta `.\` no PowerShell                                   | Usar `.\mvnw.cmd`                                                       |
| Teste de multicast intermitente              | Retransmissão de 2 s em produção                           | Os testes usam períodos curtos; não alterar o valor de produção         |

---

## 11. Comandos úteis

```powershell
# Bateria completa
.\mvnw.cmd test

# Uma classe
.\mvnw.cmd -Dtest=ReplicationTest test

# Um método
.\mvnw.cmd -Dtest=BarrelSyncTest#barrelReiniciadoRecuperaEstado test

# Compilar sem correr testes
.\mvnw.cmd -DskipTests package

# Ver o resumo de todas as classes
Get-ChildItem target\surefire-reports\*.txt | Select-String 'Tests run:'

# Ver apenas falhas
Select-String -Path target\surefire-reports\*.txt -Pattern 'FAILURE|ERROR'
```

Para a checklist completa, consulte [`../docs/checklist-cobertura.md`](../docs/checklist-cobertura.md).
