# 🛡️ Guia Rápido de Defesa — Googol (Meta 1)

Este documento foi criado para **facilitar a defesa oral** do projeto perante os docentes, resumindo os pilares arquiteturais, as escolhas de design e as respostas diretas às perguntas mais frequentes.

---

## 1. Arquitetura em 3 Linhas (Elevator Pitch)
O Googol é um motor de pesquisa distribuído baseado em **Java RMI**. Divide-se em três componentes principais:
1. **Gateway (`GatewayServer`)**: Ponto de entrada único. Faz balanceamento (*round-robin*), cache LRU de pesquisas, monitorização de nós e gere a fila de URLs pendentes (com persistência em disco).
2. **Storage Barrels (`BarrelServer`)**: Réplicas unificadas que mantêm o índice invertido em memória e o grafo de in-links. Sincronizam-se automaticamente por snapshots RMI e recebem dados dos crawlers.
3. **Downloaders (`DownloaderMain`)**: Crawlers concorrentes que descarregam páginas via `jsoup`, extraem texto e hiperligações, e distribuem de forma fiável pelos Barrels.

---

## 2. Perguntas Frequentes dos Professores (FAQs de Defesa)

### Q: "Como é que a Gateway descobre os Barrels?"
**R:** A Gateway consulta dinamicamente o **RMI Registry** à procura de todos os objetos registados com o prefixo `Barrel_`. Valida cada um com um método `ping()` e mantém um mapa em memória (`ConcurrentHashMap`) dos Barrels ativos. Se um Barrel falhar, é imediatamente removido.

### Q: "Como funciona o Failover e a Tolerância a Falhas?"
**R:** 
- **Nas Pesquisas:** Se a Gateway tentar invocar um Barrel e receber uma `RemoteException` (ex: queda abrupta), remove-o da lista de ativos em tempo de execução e repete o pedido (*failover*) no Barrel seguinte, de forma totalmente transparente para o cliente.
- **Nos Barrels:** Quando um novo Barrel arranca, ele contacta o RMI Registry, descobre os seus pares e pede um snapshot completo (`getSnapshot()`) para sincronizar o seu índice instantaneamente.

### Q: "Como evitam perder a fila de URLs se a Gateway for abaixo?"
**R:** A fila de URLs da Gateway (`UrlQueueService`) utiliza **persistência em disco com log de append e compactação periódica** (`urls_queue.dat`). Se a Gateway reiniciar, lê o estado persistido do disco e recupera exatamente os URLs pendentes.

### Q: "E o estado dos Barrels, como é persistido?"  *(Nova Meta 1)*
**R:** Cada `BarrelServer` guarda o seu estado completo (índice invertido, metadados, grafos de in/out-links) num ficheiro `data/barrel_<id>.dat`:
- **Escrita atómica:** usa ficheiro temporário + `Files.move(ATOMIC_MOVE)` para evitar corrupção em falhas de energia/processo.
- **Carregamento ao arrancar:** lê o snapshot persistido **antes** de tentar sincronizar com outros Barrels; a sincronização só ocorre se o índice estiver vazio após o carregamento.
- **Gravação periódica:** configurável via `barrel.persist.interval.ms` (por omissão 30s, `0` = desativado); só reescreve se o índice mudou (`saveSnapshotIfChanged`).
- **Encerramento gracioso:** shutdown hook grava snapshot final só se alterado.
- **Ficheiros em falta/corrompidos:** tratados com aviso + início vazio (não falha).

### Q: "Porquê unificar os Barrels numa única classe (`BarrelServer`)?"
**R:** Anteriormente tínhamos serviços separados para pesquisa e receção (`BarrelService` e `BarrelReceiver`). Ao unificá-los na interface comum [`Barrel`](src/Barrel.java) e na classe [`BarrelServer`](src/BarrelServer.java), eliminámos duplicação de código, reduzimos a complexidade RMI e tornámos a sincronização e os testes muito mais limpos e robustos (comprovado pelos **43 testes unitários e de integração** a passar a 100%).

---

## 3. Demonstração Rápida (Como arrancar na defesa)

Se precisares de demonstrar o sistema a funcionar localmente em terminais separados:

```powershell
# 1. Compilar o projeto
.\mvnw.cmd clean package

# 2. Terminal 1: Gateway (cria o RMI Registry na porta 1099)
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099

# 3. Terminais 2, 3: Barrels (várias réplicas)
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 1 1099
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 2 1099

# 4. Terminal 4: Downloader (4 threads de crawl)
#    Uso: DownloaderMain [host] [porto] [nThreads] [idsRéplicas] [idInicial]
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.downloader.DownloaderMain localhost 1099 4 1,2 1

# 5. Terminal 5: Cliente RMI (Consola interativa de pesquisa e indexação)
#    Uso: GoogolClient [host] [porto]
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.client.GoogolClient localhost 1099
```

---

## 4. Garantia de Qualidade
O projeto inclui uma bateria rigorosa de **54 testes automatizados (JUnit 5)** que cobrem concorrência, persistência (fila de URLs e índices dos Barrels), failover, sincronização, filtro de Bloom, pesquisa avançada e rastreabilidade da checklist. Para correr todos os testes e garantir que tudo está verde:
```powershell
.\mvnw.cmd test
```
