# Googol – Motor de Pesquisa Distribuído

Sistemas Distribuídos 2026/27 · Gonçalo Lopes (2024225777) e Ivo Rosa (2024209219)

---

## 1. Visão Geral da Arquitetura

O **Googol** é um motor de pesquisa totalmente distribuído, tolerante a faltas e modular, desenvolvido em **Java 25+** com recurso a **Java RMI (Remote Method Invocation)**. O sistema está organizado em pacotes coesos (`pt.uc.sd.googol.*`) e divide-se em quatro componentes principais independentes:

1. **Gateway RPC/RMI** (`pt.uc.sd.googol.gateway`):
   - Ponto de entrada único e transparente para os clientes.
   - Orquestra pesquisas com balanceamento de carga **Round-Robin** e **Failover transparente** sobre os Storage Barrels ativos.
   - Implementa uma cache LRU de pesquisas com TTL configurável e monitorização em tempo real com notificação por *callbacks* RMI (`StatsListener`).
   - Incorpora uma **fila de URLs resiliente**, protegida contra concorrência e persistida em disco (com logs de append e compactação automática).

2. **Storage Barrels** (`pt.uc.sd.googol.barrel`):
   - Réplicas unificadas em memória que mantêm o índice invertido, metadados das páginas, grafos de hiperligações de saída (*out-links*) e de entrada (*in-links*).
   - Suportam **pesquisa avançada (Extra 3)** com ranking composto (que combina autoridade por *in-links*, bónus por ocorrência no título e densidade de termos) e suporte a operadores de exclusão (`-termo`).
   - Sincronização automática bidirecional no arranque: cada Barrel importa as páginas em falta das réplicas ativas e envia-lhes as suas páginas em falta antes de começar a receber multicast.

3. **Downloaders** (`pt.uc.sd.googol.downloader`):
   - Rastejadores concorrentes (*multi-threaded*) baseados em **jsoup** para extração de conteúdo e descoberta recursiva de hiperligações.
   - Utilizam um **Filtro de Bloom (Extra 2)** altamente eficiente para evitar visitas redundantes a URLs já processados.
   - A profundidade máxima é configurável pela Gateway em `crawler.max.depth` (por omissão, `-1`, sem limite; URL inicial = nível `0`). Valores positivos definem um limite e `0` indexa apenas os URLs submetidos.

4. **Storage Barrels – Persistência (Obrigatório M1)**:
   - Os Barrels guardam o seu estado (índice invertido, metadados, grafos de ligações) num ficheiro `data/barrel_<id>.dat` ao arrancar, periodicamente e no encerramento.
   - A escrita é atómica (ficheiro temporário + `rename` atómico) para evitar corrupção em falhas de energia/processo.
   - Ao arrancar, o Barrel carrega o snapshot persistido **antes** de sincronizar nos dois sentidos com os Barrels ativos; a sincronização funde páginas sem apagar dados existentes.
   - Ficheiros em falta ou corrompidos são tratados graciosamente (aviso + início vazio).
   - Configuração via `googol.properties`: `barrel.data.dir` (diretório) e `barrel.persist.interval.ms` (intervalo, 0 = desativado).

5. **Cliente RMI** (`pt.uc.sd.googol.client`):
   - Interface de consola interativa para pesquisas paginadas (10 em 10), indexação de novos URLs, consulta de ligações e visualização de estatísticas do sistema.

A documentação da arquitetura e especificações encontra-se em `report/main.tex`. Sempre que o relatório for alterado, regenerar `report/main.pdf` com o Makefile em `report/`; o PDF existente pode não refletir as alterações mais recentes.

---

## 2. Requisitos de Execução

- **Java Development Kit (JDK) 25 ou superior** (Java 25 é a versão LTS alvo).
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

### 1. Iniciar a Gateway (Cria o RMI Registry no porto 1099)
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

---

## 5. Execução em Duas Máquinas (Registo Remoto de Barrels)

O `BarrelServer` agora suporta registo remoto via Gateway quando o RMI Registry está numa máquina diferente. Isto permite executar Barrels em máquinas separadas da Gateway.

### Configuração prévia (`googol.properties`)

Certifique-se de que o ficheiro `googol.properties` contém o token de registo e as réplicas autorizadas:

```properties
barrel.registration.token=<segredo aleatório partilhado apenas pelas máquinas autorizadas>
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
| `crawler.max.depth` | `-1` | Profundidade máxima; `-1` sem limite, `0` apenas URLs submetidos, positivo define o limite |
| `barrel.registration.token` | vazio | Token de segurança para registo remoto de Barrels |
| `barrel.replicas` | `1,2` | IDs das réplicas ativas esperadas |
| `downloader.threads` | `4` | Número de threads do downloader por omissão |
| `barrel.data.dir` | `data` | Diretório onde guardar os ficheiros de persistência dos Barrels |
| `barrel.persist.interval.ms` | `30000` | Intervalo de gravação periódica do índice (ms, 0 = desativado) |

---

## 6. Módulo Web (Meta 2)

O módulo Spring Boot oferece uma interface Thymeleaf e uma API REST sobre a Gateway RMI. Inicie primeiro a Gateway, os Barrels e os Downloaders conforme a secção 4; depois, num terminal com JDK 25:

```powershell
.\mvnw.cmd spring-boot:run
```

Abra `http://localhost:8080`. O módulo permite submeter URLs para indexação, pesquisar com paginação de 10 resultados, consultar ligações recebidas e observar estatísticas via WebSocket (`/ws/stats`). A Gateway é configurável por `GOOGOL_GATEWAY_HOST` e `GOOGOL_GATEWAY_PORT`. As operações RMI têm timeout de 2 segundos. A Web tenta novamente ligar à Gateway a cada 5 segundos e publica as estatísticas no WebSocket; assim, os valores atualizam-se automaticamente quando a Gateway regressa, sem depender de callbacks RMI de entrada na Máquina 2.

Endpoints JSON:

| Método | Caminho | Função |
|---|---|---|
| `GET` | `/api/search?query=...&page=0` | Pesquisar |
| `POST` | `/api/index` | Submeter `{"url":"https://..."}` para indexação |
| `GET` | `/api/links?url=...` | Consultar ligações recebidas |
| `GET` | `/api/stats` | Obter estatísticas |
| `WebSocket` | `/ws/stats` e `/ws/integrations/stats` | Publicar estatísticas em tempo real nas páginas |
| `POST` | `/api/ai/summary` | Resumir a página atual de resultados |
| `POST` | `/api/github/index` | Pesquisar ficheiros no GitHub com `GITHUB_TOKEN` (fluxo legado) |
| `POST` | `/api/github/search-and-index` | Pesquisar código autenticado via OAuth e enviar os ficheiros encontrados para indexação |
| `GET` | `/integrations` | Abrir a página de integrações e estatísticas |

O resumo manual usa o formato OpenAI-compatible Chat Completions (`POST /api/ai/summary`). Configure `AI_API_KEY`, `AI_MODEL` e `AI_API_BASE_URL` no ambiente do servidor. O URL base deve incluir a versão da API, normalmente `/v1`; por omissão usa `https://api.openai.com/v1`. Para trocar de fornecedor compatível, altera estes valores, sem mudanças no código. A chave nunca é enviada ao browser nem deve ser guardada no repositório. `OPENAI_API_KEY`, `OPENAI_MODEL` e `OPENAI_BASE_URL` também são aceites como alternativas.

### Configurar GitHub OAuth no Windows

O fluxo OAuth da página `/integrations` usa `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`
e `GITHUB_REDIRECT_URI`. Não uses aqui um Personal Access Token. Para obter as credenciais:

1. Abre [GitHub Developer Settings](https://github.com/settings/developers) e cria uma
   **OAuth App** (ou abre a que já criaste).
2. Define **Homepage URL** como `http://localhost:8080`.
3. Define **Authorization callback URL** exatamente como
   `http://localhost:8080/oauth/github/callback`.
4. Copia o **Client ID** e gera um **Client Secret**. Mantém o secret privado.

No Windows, o Spring Boot não carrega `.env` automaticamente. O repositório inclui
`.env.example` e um `.env` local ignorado pelo Git. Faz a configuração no computador
que executa o servidor Web:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath .env) {
    $lineNumber++
    $entry = $line.Trim()
    if ([string]::IsNullOrWhiteSpace($entry) -or $entry.StartsWith("#")) { continue }
    $separator = $entry.IndexOf("=")
    if ($separator -lt 1) { throw "Entrada inválida no .env, linha $lineNumber." }
    $name = $entry.Substring(0, $separator).Trim()
    $value = $entry.Substring($separator + 1).Trim()
    if ($name -notmatch "^[A-Za-z_][A-Za-z0-9_]*$") {
        throw "Nome de variável inválido no .env, linha $lineNumber."
    }
    if ($value.Length -ge 2) {
        $first = $value.Substring(0, 1)
        $last = $value.Substring($value.Length - 1, 1)
        if (($first -eq '"' -and $last -eq '"') -or ($first -eq "'" -and $last -eq "'")) {
            $value = $value.Substring(1, $value.Length - 2)
        }
    }
    [System.Environment]::SetEnvironmentVariable(
        $name, $value, [System.EnvironmentVariableTarget]::Process)
}
.\mvnw.cmd spring-boot:run
```

Preenche `GITHUB_CLIENT_ID` e `GITHUB_CLIENT_SECRET` no `.env`. Guarda o ficheiro
e não o partilhes nem o commits.
Este bloco carrega as variáveis no PowerShell atual para que o processo Maven as
herde; não altera variáveis persistentes do Windows. Se a Web já estiver a correr,
pára-a com `Ctrl+C` antes de a iniciar novamente.

Para a execução local, deixa `GOOGOL_GATEWAY_HOST=localhost`. Na Máquina 2 da
demonstração distribuída, altera esse valor no `.env` para o IP da Máquina 1.
Mantém o callback em `localhost` quando o browser e o servidor Web estão ambos
na Máquina 2. Usa um `.env` local diferente em cada computador; o `.env.example`
é apenas o modelo sem credenciais.

Abre `http://localhost:8080/integrations`, seleciona **Ligar conta GitHub
(OAuth 2.0)** e autoriza a aplicação. Depois da redireção para a página de integrações,
submete os termos de pesquisa para procurar código e enviá-lo à fila da Gateway.
Para a indexação terminar, a Gateway, os Barrels e o Downloader também têm de estar ativos.
Na página inicial, usa **Abrir integrações GitHub** para aceder a este fluxo OAuth.

Na demonstração em duas máquinas, define estas variáveis no computador onde corre a Web
(Máquina 2). Se o browser também estiver nessa máquina, mantém o callback em `localhost`.
Se o browser abrir a Web a partir de outra máquina, usa no callback um endereço acessível
por esse browser e regista exatamente o mesmo endereço na OAuth App.

O fluxo antigo `POST /api/github/index` continua disponível com `GITHUB_TOKEN`; aceita
`{"query":"termos","repository":"owner/repository"}`, sendo `repository` opcional.
Não confundas esse token com o Client Secret da OAuth App.

O indexador remove palavras vazias em português, inglês, espanhol e francês antes de guardar
os termos no índice e antes de executar uma pesquisa.

A Gateway aplica `crawler.max.depth` às ligações descobertas pelos Downloaders. A profundidade
é persistida com a fila, incluindo entradas restauradas após um reinício. O valor `-1` desativa
o limite de profundidade. Não há limite de domínio nem de quantidade de links; uma exploração
sem limite pode gerar uma fila muito grande.

## 7. Testes Automatizados

Execute a compilação e a bateria completa com:

```powershell
.\mvnw.cmd clean verify
```

Os testes cobrem o backend RMI, os fluxos MVC/Thymeleaf, os endpoints REST, a publicação de estatísticas por WebSocket e a integração OpenAI através de servidores HTTP simulados. Os testes de IA não precisam de chaves reais nem fazem pedidos pagos.
