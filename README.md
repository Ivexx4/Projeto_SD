# Googol – Motor de pesquisa (Meta 1)

Sistemas Distribuídos 2026/27 · Gonçalo Lopes (2024225777) e Ivo Rosa (2024209219)

## 1. Arquitetura e organização do código

Quatro programas, comunicando por Java RMI:

| Componente | Classe(s) | Responsabilidade |
|---|---|---|
| RPC/RMI Gateway | `GatewayServer`, `GatewayService`, `UrlQueueService` | Ponto de entrada dos clientes; fila de URLs, cache LRU, round-robin, failover, estatísticas e callbacks |
| Storage Barrel | `StorageBarrelServer`, `BarrelService`, `BarrelIndex`, `BarrelSnapshot` | Réplica do índice invertido e do grafo de ligações; pesquisa e in-links |
| Recetor de multicast | `BarrelReceiver`, `BarrelReceiverServer`, `BarrelNode`, `ReliableMulticast` | Receção das páginas enviadas pelos Downloaders e sincronização por snapshot |
| Downloader | `Downloader`, `DownloaderMain`, `PageData` | Descarga/análise HTML com jsoup, indexação e descoberta recursiva de URLs |
| Cliente RMI | `GoogolClient`, `SearchPage`, `SearchResult`, `SystemStats`, `StatsListener` | Consola de pesquisa, indexação, in-links e estatísticas em tempo real |
| Configuração | `GoogolConfig`, `googol.properties` | Parâmetros sem recompilação |

O relatório detalhado está em `report/main.tex` (PDF em `main.pdf`).

## 2. Requisitos

- JDK 17 ou superior (testado com Java 23).
- Ligação à Internet apenas na primeira compilação com Maven (para descarregar o Maven Wrapper, os plugins e o jsoup).
- **Não é necessário instalar Maven nem configurar uma IDE**: o projeto inclui o Maven Wrapper (`mvnw`/`mvnw.cmd`).
- RMI faz parte do JDK; não são necessárias outras dependências.

## 3. Compilação (independente da IDE)

O projeto é um projeto Maven standard: qualquer IDE (IntelliJ IDEA, Eclipse, VS Code,
NetBeans, etc.) o reconhece ao abrir/importar o `pom.xml`. Não existem ficheiros de
configuração específicos de uma IDE.

Windows (PowerShell), na raiz do projeto:

```powershell
.\mvnw.cmd clean package
```

No PowerShell, o prefixo `.\` é obrigatório para executar o wrapper na pasta
atual.

Linux/macOS:

```bash
./mvnw clean package
```

O resultado fica em `target/`:

- `target/classes/` — classes compiladas;
- `target/dependency/jsoup-1.18.3.jar` — dependências copiadas para execução;
- `target/googol-1.0.0.jar` — JAR do projeto (sem `Main-Class`, porque há vários pontos de entrada).

### Importar numa IDE

- **IntelliJ IDEA:** `File → Open` e escolher `pom.xml` (ou a pasta do projeto) → *Open as Project*.
- **Eclipse:** `File → Import → Maven → Existing Maven Projects` → escolher a pasta.
- **VS Code:** instalar *Extension Pack for Java* e abrir a pasta; o `pom.xml` é detetado.
- **NetBeans:** `File → Open Project` → escolher a pasta.

A IDE passa a compilar e a resolver o jsoup automaticamente através do Maven.

### Alternativa sem Maven (javac)

Se não houver Maven nem Internet, o jsoup está incluído em `lib/jsoup-1.18.3.jar`.
Nesse caso, compilar com o classpath explícito:

```powershell
$sources = Get-ChildItem -Path src -Filter '*.java' |
    ForEach-Object { "src\$($_.Name)" }
javac -cp "lib/*" -d out $sources
```

```bash
javac -cp "lib/*" -d out $(find src -name '*.java')
```

O `-cp "lib/*"` não pode ser omitido: sem ele o `javac` falha com
`package org.jsoup does not exist`, porque `Downloader` usa a biblioteca jsoup.

## 4. Execução (tudo na mesma máquina)

Depois de `.\mvnw.cmd clean package` (Windows) ou `./mvnw clean package`
(Linux/macOS), por esta ordem, em terminais separados.

Windows:

```powershell
# 1. Gateway (cria o RMI Registry)
java -cp "target/classes;target/dependency/*" GatewayServer 1099

# 2. Storage Barrels (com recetor de multicast)
java -cp "target/classes;target/dependency/*" BarrelNode 1 1099
java -cp "target/classes;target/dependency/*" BarrelNode 2 1099
java -cp "target/classes;target/dependency/*" BarrelNode 3 1099

# 3. Downloaders (4 threads, réplicas 1, 2 e 3)
java -cp "target/classes;target/dependency/*" DownloaderMain localhost 1099 4 1,2,3 1

# 4. Cliente
java -cp "target/classes;target/dependency/*" GoogolClient localhost 1099
```

Executar cada comando `java` no seu próprio terminal PowerShell.
Linux/macOS: trocar `;` por `:` no classpath.
O quinto argumento opcional do `DownloaderMain` é o ID inicial, útil para
identificar processos em máquinas diferentes (por exemplo, usar `1` num processo
e `2` no outro).
Os Downloaders também descobrem automaticamente novos recetores
`BarrelReceiver_*` registados no Registry, sem precisarem de reiniciar; o Barrel
recém-iniciado sincroniza primeiro as páginas existentes por snapshot.

O `BarrelNode` aceita um terceiro argumento opcional com o host do RMI Registry
(por omissão `localhost`). Se correr noutra máquina, regista-se através da Gateway,
porque o Registry RMI padrão não aceita `rebind` remoto. Para autorizar essa
operação, define o mesmo segredo não vazio em `barrel.registration.token` nos
ficheiros `googol.properties` das duas máquinas:

```powershell
java "-Djava.rmi.server.hostname=192.168.1.11" -cp "target/classes;target/dependency/*" BarrelNode 2 1099 192.168.1.10
```

O guia completo de execução em duas máquinas está em `test/TESTES.md`.

Se tiveres compilado pelo método alternativo (`javac`), usa `-cp "out;lib/*"`
(Windows) ou `-cp "out:lib/*"` (Linux/macOS).

Alternativamente, o Maven arranca qualquer ponto de entrada (sem IDE; `GatewayServer`
é o `mainClass` por omissão):

Escolher apenas um comando por terminal; cada processo fica em execução.

```powershell
.\mvnw.cmd exec:java
```

Ou, para arrancar o `BarrelNode`:

```powershell
.\mvnw.cmd exec:java -Dexec.mainClass=BarrelNode
```

Para testar a Gateway sem Downloaders, pode arrancar-se um Barrel isolado com dados
sintéticos (25 páginas, termo comum `pesquisa`), um por terminal:

```powershell
java -cp "target/classes;target/dependency/*" StorageBarrelServer 1 1099 25
```

Num segundo terminal:

```powershell
java -cp "target/classes;target/dependency/*" StorageBarrelServer 2 1099 25
```

## 5. Configuração (`googol.properties`)

O ficheiro é lido da diretoria de trabalho. Pode indicar-se outro com
`-Dgoogol.config=caminho/googol.properties`. Alterar valores não exige recompilação.

| Chave | Omissão | Descrição |
|---|---|---|
| `registry.port` | `1099` | Porto do RMI Registry usado pela Gateway |
| `search.page.size` | `10` | Resultados por página |
| `cache.ttl.ms` | `30000` | Validade das entradas da cache LRU |
| `cache.max.entries` | `200` | Número máximo de pesquisas em cache |
| `queue.file` | `urls_queue.dat` | Log persistente da fila de URLs |
| `queue.compact.threshold` | `200` | Operações de log antes de compactar |
| `queue.inflight.timeout.ms` | `120000` | Tempo após o qual um URL sem `ack` é reenfileirado |
| `barrel.registration.token` | vazio | Segredo partilhado, obrigatório para registo de um Barrel noutra máquina |
| `barrel.replicas` | `1,2` | IDs das réplicas autorizadas (Elemento 1) |
| `downloader.threads` | `4` | Nº de Downloaders por omissão (Elemento 1) |

## 6. Utilização do cliente

Menu: `1` Pesquisar (`n`/`p` para páginas, `l <n>` para in-links do resultado n) ·
`2` Indexar URL · `3` Ligações para uma página · `4` Estatísticas atuais ·
`5` Estatísticas em tempo real (ENTER para sair) · `0` Sair.

A pesquisa devolve páginas que contenham **todos** os termos, ordenadas por número
de ligações recebidas (in-links), em grupos de 10.

### Adicionar um novo URL introduzido pelo utilizador

Pré-requisitos: Gateway, pelo menos um Storage Barrel e pelo menos um Downloader
ativos, como na secção 4.

1. Arrancar o cliente (`GoogolClient`) e escolher a opção `2` (**Indexar URL**).
2. Introduzir um URL absoluto com esquema `http://` ou `https://`, por exemplo
   `https://example.com/noticia`.
3. O cliente invoca `GatewayService.indexUrl(url)` e apresenta:
   - `URL enviado para indexação.` — o URL foi validado e colocado na fila;
   - `URL inválido (deve utilizar o protocolo http:// ou https://).` — nada foi
     enfileirado (ex.: `ftp://...` ou `sem-host`).
4. A Gateway remove espaços nas extremidades e evita duplicados: submeter o mesmo
   URL outra vez mantém apenas uma entrada pendente (operação idempotente).
5. Um Downloader retira o URL com `take()`, descarrega e analisa a página, entrega-a
   às réplicas dos Barrels e só então chama `ack(url)`, removendo-o da fila.
6. Para confirmar que a página foi indexada, usar a opção `1` (pesquisar um termo
   visível na página) ou a opção `3` (ligações para o URL).
7. Se a Gateway ou o Downloader falhar antes do `ack`, o URL não se perde: é
   restaurado no reinício da Gateway ou reenfileirado após
   `queue.inflight.timeout.ms`.

A chamada RMI equivalente, útil para scripts ou testes, é:

```java
GatewayService gateway = (GatewayService) LocateRegistry
        .getRegistry(host, port)
        .lookup(GatewayServer.GATEWAY_NAME);
boolean aceite = gateway.indexUrl("https://example.com/noticia");
```

O teste automático deste fluxo está em `UrlQueueTest` e submete o URL pelo mesmo
stub RMI usado pelo cliente, verificando validação, normalização, entrega e `ack`.

### Indexar iterativamente todos os URLs descobertos

O crawler não recorre a recursão na pilha: a exploração é **iterativa** e baseada na
fila da Gateway, produzindo um percurso em largura. Cada Downloader repete o ciclo
`take → descarregar → indexar → enqueueAll` até a fila ficar vazia.

1. Arrancar a Gateway, os Barrels e os Downloaders (secção 4).
2. No cliente, escolher a opção `2` (**Indexar URL**) e indicar apenas o URL
   **semente**, por exemplo `https://example.com/`.
3. Um Downloader retira a semente com `take()`, descarrega a página com jsoup e
   indexa-a nos Barrels.
4. Para cada hiperligação `<a href="...">` encontrada, o Downloader:
   - resolve o URL absoluto;
   - remove o fragmento `#...`;
   - mantém apenas esquemas `http://` ou `https://`;
   - ignora links para o próprio URL e links já visitados;
   - devolve os restantes à fila com `enqueueAll(...)`.
5. A Gateway elimina duplicados pendentes e o conjunto `visited`, partilhado pelos
   Downloaders, impede revisitas. Assim, ciclos entre páginas não provocam repetição
   infinita e cada URL é indexado no máximo uma vez.
6. O processo repete-se para os URLs entretanto descobertos. Quando a fila fica
   vazia, os Downloaders entram em espera e voltam a trabalhar assim que surja um
   novo URL.
7. Para confirmar o resultado, pesquisar (opção `1`) termos que existam apenas numa
   das páginas descobertas ou consultar as ligações de entrada (opção `3`).
8. Parar e reiniciar os Downloaders ou a Gateway é seguro: URLs ainda sem `ack`
   permanecem na fila persistente e são retomados automaticamente.

> **Atenção:** a implementação atual segue todos os links `http(s)` alcançáveis, sem
> limite de profundidade ou de domínio, e não consulta `robots.txt`. Em demonstrações,
> usar uma semente controlada (por exemplo, um pequeno site local) e parar os
> Downloaders quando se pretender limitar a exploração.

O teste automático deste comportamento está em `RecursiveCrawlTest`: sobe um site
HTTP local com quatro páginas interligadas (incluindo ciclos e um link repetido),
arranca a Gateway, um Barrel, um Downloader e confirma que todas as páginas
alcançáveis ficam indexadas e a fila termina vazia.

## 7. Replicação do índice e reliable multicast (Elemento 1)

Cada Downloader entrega a página a **todas** as réplicas via `BarrelReceiver.deliver()`.
O retorno sem exceção funciona como ACK. Se uma réplica estiver em baixo, a página fica
pendente numa fila por réplica e é retransmitida a cada 2 s até ser confirmada. A entrega
é idempotente (`BarrelIndex.addPage` substitui a versão anterior do mesmo URL), pelo que
duplicados e reenvios não corrompem o índice.

No arranque, um Barrel vazio sincroniza-se automaticamente com uma réplica já
registada: `StorageBarrelServer.syncFromExistingBarrel(registry)` procura os nomes
`BarrelService_*`, obtém o primeiro snapshot com conteúdo e aplica-o localmente com
`getSnapshot()`/`applySnapshot()`. O mecanismo é usado tanto por `StorageBarrelServer`
como por `BarrelNode`, pelo que um Barrel reiniciado após uma avaria recupera o estado
sem reprocessar a Web. Se o índice local já tiver páginas, a sincronização é ignorada
para não sobrescrever dados. Os testes `BarrelSyncTest` (6) e `ReplicationTest` (4)
cobrem este comportamento.

O multicast atualiza dinamicamente a lista de destinos ao consultar o Registry em
cada envio e durante a retransmissão. Assim, um Downloader que já esteja a correr
também entrega páginas a um Barrel registado depois do seu arranque; não é necessário
reiniciá-lo nem atualizar a lista de IDs no comando. Esta descoberta cobre páginas
novas; o snapshot inicial do Barrel novo recupera o histórico.

## 8. Gateway, failover e estatísticas (Elemento 2)

- **Descoberta/balanceamento:** Barrels registados como `BarrelService_<id>` são
  descobertos no Registry e validados por `ping()`; os pedidos são distribuídos em
  round-robin.
- **Failover:** qualquer `RemoteException` retira o Barrel da lista ativa e o pedido é
  repetido noutro Barrel, sem o cliente ver a falha. Se todos falharem, a Gateway
  redescobre o Registry e só depois devolve erro.
- **Fila de URLs (at-least-once):** `take()` marca o URL como in-flight; `ack()` confirma
  o processamento. Um URL retirado e não confirmado é restaurado no reinício ou
  reenfileirado após `queue.inflight.timeout.ms`, pelo que uma falha de Downloader ou da
  Gateway não o perde. O log é compactado periodicamente.
- **Cache:** LRU com TTL configurável e limite de entradas.
- **Estatísticas:** top 10 pesquisas, Barrels ativos com tamanho do índice e tempo médio
  de resposta por Barrel (décimas de segundo). Os callbacks são enviados apenas quando o
  estado muda e são removidos automaticamente os clientes inalcançáveis.
- **Cliente:** até 10 tentativas com backoff exponencial (500 ms → 8 s) e reconexão
  automática se a Gateway reiniciar.

## 9. Testes

A bateria automatizada usa **JUnit 5** e é executada pelo Maven (não precisa de
Downloaders nem de acesso à Internet depois de as dependências estarem em cache):

```powershell
.\mvnw.cmd test
```

A bateria tem **43 testes em 12 classes**. Cada teste cria um RMI Registry isolado
num porto livre e um ficheiro de fila temporário, pelo que não interfere com uma
instância real do Googol. Os testes cobrem:

- requisitos funcionais: indexação de um URL submetido pelo cliente, indexação
  iterativa/recursiva, conjunção de termos, ordenação por in-links, consulta de
  in-links, estatísticas em tempo real e paginação de 10 em 10;
- tolerância a falhas: réplicas idênticas, serviço com um só Barrel, recuperação
  de estado após queda, round-robin, Downloaders em paralelo, reinício da Gateway
  e entrega exatamente uma vez por URL;
- extras e pontos obrigatórios: sincronização de um novo Barrel (X4), configuração
  em `.properties` sem recompilar (M3) e limpeza do estado de teste (D5);
- rastreabilidade: o `ChecklistTraceabilityTest` valida que
  `docs/checklist-cobertura.tsv` cobre os 34 pontos da checklist e que todas as
  referências `Classe#metodo` e ficheiros `DOC` existem.

O relatório de execução fica em `target/surefire-reports/`. O tutorial completo
(correr um teste, interpretar resultados, acrescentar testes e executar os
procedimentos manuais da defesa) está em `test/TESTES.md`; a cobertura ponto a
ponto está em `docs/checklist-cobertura.md` e a tabela do relatório em
`report/tables/testes.tex`.

## 10. Distribuição de tarefas

Ver `report/tables/distribuicao_tarefas.tex` e `main.pdf`.

- **Elemento 1 (Gonçalo Lopes):** Downloaders, análise HTML com jsoup, reliable multicast
  e recetores dos Barrels.
- **Elemento 2 (Ivo Rosa):** Gateway RMI, fila persistente, cache, failover, estatísticas
  com callbacks, cliente de consola e testes autónomos da sua componente.

## 11. Começar com estado limpo

1. Parar Gateway, Barrels, Downloaders e clientes.
2. Apagar o log da fila (`urls_queue.dat` por omissão).
3. Reiniciar a Gateway e os Barrels.

O índice dos Barrels é mantido em memória; para uma demonstração com dados novos,
reiniciar os processos dos Barrels. O teste `CleanStateTest` automatiza esta
verificação: limpa o índice e a fila, confirma que não restam resultados e que o
estado limpo sobrevive a um reinício da Gateway.

## 12. Limitações conhecidas

- O índice dos Barrels é mantido em memória. Um Barrel reiniciado recupera o estado
  de uma réplica existente por snapshot (X4), mas não existe persistência local em
  disco para o caso de nenhuma réplica estar disponível.
- Os comandos da secção 4 assumem Registry, Gateway e Barrels na mesma máquina. Para
  várias máquinas, o `BarrelNode` aceita o host do Registry como terceiro argumento e
  deve definir-se `-Djava.rmi.server.hostname` nas máquinas que exportam objetos RMI
  (procedimento completo em `test/TESTES.md`).
- O URL de uma página que falhe definitivamente é confirmado (`ack`) e não é retentado
  indefinidamente; apenas falhas de processo são recuperadas pelo timeout.
- A exploração segue todos os links `http(s)` alcançáveis, sem limite de profundidade
  ou de domínio e sem consulta de `robots.txt`; para demonstrações deve usar-se uma
  semente controlada e parar os Downloaders quando necessário.


PS C:\Users\ivoro\IdeaProjects\SD> java "-Djava.security.policy=rmi.policy" "-Djava.rmi.server.hostname=10.16.0.83" -cp "target/classes;target/dependency/*" BarrelNode 2 1099 10.16.0.144
Erro ao iniciar o Barrel: RemoteException occurred in server thread; nested exception is:
java.rmi.AccessException: Registry.rebind disallowed; origin /10.16.0.83 is non-local host
java.rmi.ServerException: RemoteException occurred in server thread; nested exception is:
java.rmi.AccessException: Registry.rebind disallowed; origin /10.16.0.83 is non-local host
at java.rmi/sun.rmi.server.UnicastServerRef.dispatch(UnicastServerRef.java:392)
at java.rmi/sun.rmi.transport.Transport$1.run(Transport.java:200)
at java.rmi/sun.rmi.transport.Transport$1.run(Transport.java:197)
at java.base/java.security.AccessController.doPrivileged(AccessController.java:714)
at java.rmi/sun.rmi.transport.Transport.serviceCall(Transport.java:196)
at java.rmi/sun.rmi.transport.tcp.TCPTransport.handleMessages(TCPTransport.java:598)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.run0(TCPTransport.java:844)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.lambda$run$0(TCPTransport.java:721)
at java.base/java.security.AccessController.doPrivileged(AccessController.java:400)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.run(TCPTransport.java:720)
at java.base/java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1144)
at java.base/java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:642)
at java.base/java.lang.Thread.run(Thread.java:1575)
at java.rmi/sun.rmi.transport.StreamRemoteCall.exceptionReceivedFromServer(StreamRemoteCall.java:304)
at java.rmi/sun.rmi.transport.StreamRemoteCall.executeCall(StreamRemoteCall.java:280)
at java.rmi/sun.rmi.server.UnicastRef.invoke(UnicastRef.java:382)
at java.rmi/sun.rmi.registry.RegistryImpl_Stub.rebind(RegistryImpl_Stub.java:158)
at BarrelNode.main(BarrelNode.java:41)
Caused by: java.rmi.AccessException: Registry.rebind disallowed; origin /10.16.0.83 is non-local host
at java.rmi/sun.rmi.registry.RegistryImpl.checkAccess(RegistryImpl.java:362)
at java.rmi/sun.rmi.registry.RegistryImpl_Skel.dispatch(RegistryImpl_Skel.java:146)
at java.rmi/sun.rmi.server.UnicastServerRef.oldDispatch(UnicastServerRef.java:470)
at java.rmi/sun.rmi.server.UnicastServerRef.dispatch(UnicastServerRef.java:299)
at java.rmi/sun.rmi.transport.Transport$1.run(Transport.java:200)
at java.rmi/sun.rmi.transport.Transport$1.run(Transport.java:197)
at java.base/java.security.AccessController.doPrivileged(AccessController.java:714)
at java.rmi/sun.rmi.transport.Transport.serviceCall(Transport.java:196)
at java.rmi/sun.rmi.transport.tcp.TCPTransport.handleMessages(TCPTransport.java:598)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.run0(TCPTransport.java:844)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.lambda$run$0(TCPTransport.java:721)
at java.base/java.security.AccessController.doPrivileged(AccessController.java:400)
at java.rmi/sun.rmi.transport.tcp.TCPTransport$ConnectionHandler.run(TCPTransport.java:720)
at java.base/java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1144)
at java.base/java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:642)
at java.base/java.lang.Thread.run(Thread.java:1575)
