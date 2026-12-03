# Googol – Motor de Pesquisa Distribuído

Sistemas Distribuídos 2026/27 · Gonçalo Lopes (2024225777) e Ivo Rosa (2024209219)

---

## 1. Visão Geral da Arquitetura

O **Googol** é um motor de pesquisa totalmente distribuído, tolerante a faltas e modular, desenvolvido em **Java 17+** com recurso a **Java RMI (Remote Method Invocation)**. O sistema está organizado em pacotes coesos (`pt.uc.sd.googol.*`) e divide-se em quatro componentes principais independentes:

1. **Gateway RPC/RMI** (`pt.uc.sd.googol.gateway`):
   - Ponto de entrada único e transparente para os clientes.
   - Orquestra pesquisas com balanceamento de carga **Round-Robin** e **Failover transparente** sobre os Storage Barrels ativos.
   - Implementa uma cache LRU de pesquisas com TTL configurável e monitorização em tempo real com notificação por *callbacks* RMI (`StatsListener`).
   - Incorpora uma **fila de URLs resiliente**, protegida contra concorrência e persistida em disco (com logs de append e compactação automática).

2. **Storage Barrels** (`pt.uc.sd.googol.barrel`):
   - Réplicas unificadas em memória que mantêm o índice invertido, metadados das páginas, grafos de hiperligações de saída (*out-links*) e de entrada (*in-links*).
   - Suportam **pesquisa avançada (Extra 3)** com ranking composto (que combina autoridade por *in-links*, bónus por ocorrência no título e densidade de termos) e suporte a operadores de exclusão (`-termo`).
   - Sincronização automática de novos Barrels através de snapshots transmitidos por multicast fiável.

3. **Downloaders** (`pt.uc.sd.googol.downloader`):
   - Rastejadores concorrentes (*multi-threaded*) baseados em **jsoup** para extração de conteúdo e descoberta recursiva de hiperligações.
   - Utilizam um **Filtro de Bloom (Extra 2)** altamente eficiente para evitar visitas redundantes a URLs já processados.

4. **Storage Barrels – Persistência (Obrigatório M1)**:
   - Os Barrels guardam o seu estado (índice invertido, metadados, grafos de ligações) num ficheiro `data/barrel_<id>.dat` ao arrancar, periodicamente e no encerramento.
   - A escrita é atómica (ficheiro temporário + `rename` atómico) para evitar corrupção em falhas de energia/processo.
   - Ao arrancar, o Barrel carrega o snapshot persistido **antes** de tentar sincronizar com outros Barrels; a sincronização só ocorre se o índice estiver vazio após o carregamento.
   - Ficheiros em falta ou corrompidos são tratados graciosamente (aviso + início vazio).
   - Configuração via `googol.properties`: `barrel.data.dir` (diretório) e `barrel.persist.interval.ms` (intervalo, 0 = desativado).

5. **Cliente RMI** (`pt.uc.sd.googol.client`):
   - Interface de consola interativa para pesquisas paginadas (10 em 10), indexação de novos URLs, consulta de ligações e visualização de estatísticas do sistema.

A documentação detalhada da arquitetura e especificações encontra-se em `report/main.tex` (compilado em `main.pdf`).

---

## 2. Requisitos de Execução

- **Java Development Kit (JDK) 17 ou superior** (testado e validado com Java 23).
- **Apache Maven Wrapper** (`mvnw` / `mvnw.cmd`) incluído no repositório — **não é necessário instalar o Maven localmente nem configurar plugins numa IDE**.
- A ligação à Internet é necessária apenas na primeira execução do Maven para descarregar as dependências de compilação e teste (como o *jsoup* e o *JUnit 5*).

---

## 3. Guia de Compilação

O projeto é estruturado como um projeto Maven standard. Qualquer IDE moderna (IntelliJ IDEA, Eclipse, VS Code, NetBeans) deteta e importa o ficheiro `pom.xml` automaticamente.

### Compilação por Linha de Comandos

Na raiz do projeto:

- **Windows (PowerShell):**
  ```powershell
  .\mvnw.cmd clean package
  ```
- **Linux / macOS:**
  ```bash
  ./mvnw clean package
  ```

Os artefatos gerados na pasta `target/` incluem:
- `target/classes/` — Classes compiladas organizadas por pacotes.
- `target/dependency/` — Dependências de runtime (ex: `jsoup-1.18.3.jar`).
- `target/googol-1.0.0.jar` — Arquivo JAR do projeto.

---

## 4. Execução do Sistema (Exemplo Local)

Para colocar o sistema em funcionamento na mesma máquina, abra terminais separados para cada componente na seguinte ordem:

Antes de executar os componentes, compile o projeto e copie as dependências:

```powershell
.\mvnw.cmd clean package
```

### 1. Iniciar a Gateway (cria o RMI Registry no porto 1099)
```powershell
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099
```
*(No Linux/macOS, substitua o ponto-e-vírgula `;` por dois-pontos `:` no classpath).*

### 2. Iniciar os Storage Barrels
```powershell
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 1 1099
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.barrel.BarrelServer 2 1099
```

### 3. Iniciar os Downloaders
```powershell
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.downloader.DownloaderMain localhost 1099 4 1,2 1
```

### 4. Iniciar o Cliente RMI
```powershell
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.client.GoogolClient localhost 1099
```

### 5. Iniciar a aplicação Web com WebSocket e GitHub

Se apenas precisar da aplicação Web e das estatísticas em tempo real, mantenha a Gateway,
os Barrels e, opcionalmente, os Downloaders a correr. Em seguida, abra outro terminal
na raiz do projeto.

**Windows (PowerShell):**
```powershell
$env:GITHUB_CLIENT_ID = "<CLIENT_ID>"
$env:GITHUB_CLIENT_SECRET = "<CLIENT_SECRET>"
$env:GITHUB_REDIRECT_URI = "http://localhost:8080/oauth/github/callback"
$env:GOOGOL_GATEWAY_HOST = "localhost"
$env:GOOGOL_GATEWAY_PORT = "1099"
.\mvnw.cmd spring-boot:run
```

**Linux/macOS:**
```bash
export GITHUB_CLIENT_ID="<CLIENT_ID>"
export GITHUB_CLIENT_SECRET="<CLIENT_SECRET>"
export GITHUB_REDIRECT_URI="http://localhost:8080/oauth/github/callback"
export GOOGOL_GATEWAY_HOST="localhost"
export GOOGOL_GATEWAY_PORT="1099"
./mvnw spring-boot:run
```

Depois abra:

- Aplicação de integrações: http://localhost:8080/integrations
- Canal WebSocket: `ws://localhost:8080/ws/stats`

O registo OAuth pode ser criado em
https://github.com/settings/developers, escolhendo como Authorization callback URL
`http://localhost:8080/oauth/github/callback`.

`GITHUB_*` são opcionais se não se pretender utilizar a integração GitHub. A aplicação Web
ainda pode ser iniciada sem credenciais, mas o botão de ligação ao GitHub fica indisponível.
Para terminar a aplicação Web ou qualquer componente Java em execução, use `Ctrl+C`.

---

## 5. Execução em Duas Máquinas (Registo Remoto de Barrels)

O `BarrelServer` agora suporta registo remoto via Gateway quando o RMI Registry está numa máquina diferente. Isto permite executar Barrels em máquinas separadas da Gateway.

### Configuração prévia (`googol.properties`)

Certifique-se de que o ficheiro `googol.properties` contém o token de registo e as réplicas autorizadas:

```properties
barrel.registration.token=123
barrel.replicas=1,2,3
```

> **Importante**: O mesmo ficheiro `googol.properties` deve estar presente nas máquinas da Gateway e dos Barrels (ou o token deve ser passado via propriedade de sistema `-Dgoogol.config=/caminho/googol.properties`).

### Máquina 1: Gateway + RMI Registry

```powershell
# Windows
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099

# Linux/macOS
java -cp "target/classes:target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099
```

### Máquina 2 (ou mais): Storage Barrels

**Windows:**
```powershell
java -Djava.rmi.server.hostname=<IP_DESTA_MAQUINA> ^
     -cp "target/classes;target/dependency/*" ^
     pt.uc.sd.googol.barrel.BarrelServer 3 1099 <IP_DA_GATEWAY>
```

**Linux/macOS:**
```bash
java -Djava.rmi.server.hostname=<IP_DESTA_MAQUINA> \
     -cp "target/classes:target/dependency/*" \
     pt.uc.sd.googol.barrel.BarrelServer 3 1099 <IP_DA_GATEWAY>
```

Onde:
- `<IP_DESTA_MAQUINA>` — Endereço IP da máquina onde o Barrel está a correr (ex: `192.168.1.50`). **Obrigatório** para que o callback RMI do Barrel funcione corretamente quando contactado pela Gateway.
- `<IP_DA_GATEWAY>` — Endereço IP da máquina onde a Gateway (e o Registry) está a correr (ex: `192.168.1.10`).
- `3` — ID do Barrel (deve constar em `barrel.replicas` no `googol.properties`).
- `1099` — Porto do RMI Registry na máquina da Gateway.

### Exemplo Concreto

**Máquina Gateway (IP: 192.168.1.10):**
```powershell
java -cp "target/classes;target/dependency/*" pt.uc.sd.googol.gateway.GatewayServer 1099
```

**Máquina Barrel 3 (IP: 192.168.1.50):**
```powershell
java -Djava.rmi.server.hostname=192.168.1.50 ^
     -cp "target/classes;target/dependency/*" ^
     pt.uc.sd.googol.barrel.BarrelServer 3 1099 192.168.1.10
```

### Como funciona

1. O `BarrelServer` detecta automaticamente se o host do Registry é local (`localhost`, `127.0.0.1`, `::1` ou IPs da máquina) ou remoto.
2. Se **local**: faz `registry.rebind()` direto (comportamento original).
3. Se **remoto**: invoca `Gateway.registerBarrel(id, barrelStub, token)` — a Gateway valida o token, verifica se o ID está em `barrel.replicas`, e faz o `bind` no Registry local dela.
4. No encerramento (Ctrl+C), o shutdown hook invoca o inverso: `registry.unbind()` local ou `Gateway.unregisterBarrel(id, token)` remoto.

### Requisitos de Rede

- A máquina do Barrel deve conseguir contactar o porto 1099 da máquina da Gateway.
- A máquina da Gateway deve conseguir contactar o porto RMI do Barrel (definido por `-Djava.rmi.server.hostname` e porta efémera do `UnicastRemoteObject`).
- Firewalls devem permitir tráfego bidirecional nas portas RMI.

---

## 5. Configuração (`googol.properties`)

O comportamento do sistema é totalmente configurável através de `googol.properties` na raiz do projeto, sem necessidade de recompilação (**ponto obrigatório M3**):

| Chave | Valor Omissão | Descrição |
|---|---|---|
| `registry.port` | `1099` | Porto do RMI Registry |
| `search.page.size` | `10` | Resultados por página de pesquisa |
| `cache.ttl.ms` | `30000` | TTL da cache LRU de pesquisas (ms) |
| `cache.max.entries` | `200` | Capacidade máxima da cache |
| `queue.file` | `urls_queue.dat` | Ficheiro de persistência da fila de URLs |
| `queue.compact.threshold` | `200` | Limiar para compactação do log da fila |
| `queue.inflight.timeout.ms` | `120000` | Timeout para reenvio de URLs em processamento |
| `barrel.registration.token` | vazio | Token de segurança para registo remoto de Barrels |
| `barrel.replicas` | `1,2` | IDs das réplicas ativas esperadas |
| `downloader.threads` | `4` | Número de threads do downloader por omissão |
| `barrel.data.dir` | `data` | Diretório onde guardar os ficheiros de persistência dos Barrels |
| `barrel.persist.interval.ms` | `30000` | Intervalo de gravação periódica do índice (ms, 0 = desativado) |

---

## 6. Meta 2: estado da implementação

O módulo Web usa Spring Boot e comunica com o sistema existente através da Gateway RMI.
Atualmente estão implementadas a integração de pesquisa/indexação no GitHub com OAuth 2.0
e a transmissão de estatísticas em tempo real:

- A aplicação Web subscreve o callback RMI de estatísticas da Gateway e transmite alterações
  aos browsers em `/ws/stats`. Uma nova ligação recebe o snapshot atual; não há polling.
- A página `/integrations` permite ligar uma conta GitHub, procurar código e pedir à Gateway
  a indexação de até cinco URLs devolvidos pelo endpoint `/search/code`.
- A integração GitHub usa OAuth 2.0 com estado de sessão e as credenciais ficam em variáveis
  de ambiente, não no repositório.

Ainda não estão implementadas a análise contextual com um serviço de IA por REST nem uma
interface Web completa para pesquisa Googol, submissão manual de URLs, paginação e consulta
de ligações. A pesquisa e essas operações continuam disponíveis através do cliente RMI.

### Executar a integração Web

1. Criar uma **GitHub OAuth App** e definir o callback para
   `http://localhost:8080/oauth/github/callback`.
2. Definir as credenciais no ambiente (não as guardar no repositório):
   ```powershell
   $env:GITHUB_CLIENT_ID = "..."
   $env:GITHUB_CLIENT_SECRET = "..."
   $env:GITHUB_REDIRECT_URI = "http://localhost:8080/oauth/github/callback"
   ```
3. Iniciar a Gateway RMI e os restantes componentes como descrito acima.
4. Iniciar a aplicação Web:
   ```powershell
   .\mvnw.cmd spring-boot:run
   ```
5. Abrir `http://localhost:8080/integrations`, autorizar no GitHub e experimentar a pesquisa.

Por omissão, a aplicação Web liga-se à Gateway em `localhost:1099`. Para outra máquina,
configurar `GOOGOL_GATEWAY_HOST` e `GOOGOL_GATEWAY_PORT`. O host da aplicação Web também
tem de ser alcançável pela Gateway para o callback RMI; em execução distribuída, definir
`-Djava.rmi.server.hostname=<IP_DA_MAQUINA_WEB>` no arranque da aplicação Web.

### Distribuição do trabalho

Mantém-se a distribuição já documentada para a Meta 1: Gonçalo Lopes desenvolveu os
Downloaders, o reliable multicast e o Barrel unificado; Ivo Rosa desenvolveu a Gateway,
o failover, a cache, as estatísticas com callbacks, o cliente RMI e a fila persistente.
Como complemento relativo à Meta 2:

- **Ivo Rosa:** integração com o GitHub (OAuth 2.0, pesquisa de código e pedido de indexação)
  e integração das estatísticas em tempo real entre callbacks RMI, WebSocket e browser.
- **Gonçalo Lopes:** restante trabalho da Meta 2 e requisitos gerais da aplicação, em termos
  gerais.

## 7. Testes Automatizados (JUnit 5)

O projeto possui uma bateria de testes automatizados que cobre os requisitos funcionais,
tolerância a faltas, persistência, extras e integrações. Na execução registada em
3 de dezembro de 2026, os 81 testes passaram:

```powershell
.\mvnw.cmd test
```

A cobertura de testes inclui validações para:
- Conectividade e failover RMI (`GatewayFailoverTest`, `GatewayLoadBalancingTest`).
- Indexação e persistência da fila (`UrlQueueTest`, `CleanStateTest`).
- Sincronização por snapshots e multicast (`BarrelSyncTest`, `ReplicationTest`).
- Filtro de Bloom nos downloaders (`DownloaderBloomFilterTest`).
- Pesquisa avançada e ranking composto (`AdvancedSearchTest`).
- Pesquisa GitHub autenticada e envio de atualizações WebSocket.
