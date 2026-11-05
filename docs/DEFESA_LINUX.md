# Guia de comandos para a defesa — Linux

Comandos para Linux, executados a partir da pasta do projeto (a pasta que
contém `pom.xml`). Para comandos em terminais separados, abra um terminal novo
para cada componente e mantenha-o aberto enquanto o componente estiver a correr.

## 1. Preparação e verificação

Confirmar a versão de Java e compilar o projeto:

```bash
java -version
./mvnw clean package
```

Se `./mvnw` não tiver permissões de execução:

```bash
chmod +x mvnw
./mvnw clean package
```

Executar a bateria de testes:

```bash
./mvnw test
```

Consultar os resultados guardados pelo Maven:

```bash
grep -h 'Tests run:' target/surefire-reports/*.txt
```

Verificar se existem falhas:

```bash
grep -nE 'FAILURE|ERROR' target/surefire-reports/*.txt
```

Se necessário, executar testes representativos individualmente:

```bash
./mvnw -Dtest=EndToEndIndexingTest test
./mvnw -Dtest=GatewayFailoverTest test
./mvnw -Dtest=ReplicationTest test
./mvnw -Dtest=BarrelSyncTest test
./mvnw -Dtest=CleanStateTest test
```

## 2. Demonstração numa máquina

Arrancar os componentes pela ordem indicada, cada um no seu próprio terminal.
Executar primeiro a compilação da secção 1.

**Terminal 1 — Gateway e RMI Registry**

```bash
java -cp 'target/classes:target/dependency/*' GatewayServer 1099
```

**Terminal 2 — primeiro Storage Barrel**

```bash
java -cp 'target/classes:target/dependency/*' BarrelNode 1 1099
```

**Terminal 3 — segundo Storage Barrel**

```bash
java -cp 'target/classes:target/dependency/*' BarrelNode 2 1099
```

**Terminal 4 — Downloaders**

```bash
java -cp 'target/classes:target/dependency/*' DownloaderMain localhost 1099 4 1,2
```

**Terminal 5 — cliente**

```bash
java -cp 'target/classes:target/dependency/*' GoogolClient localhost 1099
```

No menu do cliente, demonstrar:

1. Escolher `2` para enviar um URL para indexação e introduzir um URL HTTP/HTTPS
   controlado para a demonstração.
2. Escolher `1` e pesquisar um termo que exista nessa página. Usar `n`/`p` para
   navegar entre páginas de resultados e `l <n>` para consultar os in-links do
   resultado indicado.
3. Escolher `3` para consultar as ligações para uma página.
4. Escolher `4` para mostrar estatísticas, incluindo Barrels ativos e pesquisas.
5. Escolher `5` para acompanhar estatísticas em tempo real; premir ENTER para
   sair dessa visualização.
6. Escolher `0` para sair do cliente.

O crawler segue iterativamente os links HTTP/HTTPS descobertos, sem limite de
profundidade ou de domínio. Para evitar uma exploração extensa, usar um site
controlado e parar os Downloaders com `Ctrl+C` quando a demonstração terminar.

## 3. Demonstração em duas máquinas

Substituir os endereços de exemplo abaixo pelos IPs reais da rede. Os exemplos
assumem:

- Máquina 1: Gateway e Barrel 1, IP `192.168.1.10`.
- Máquina 2: Barrel 2 e cliente, IP `192.168.1.11`.
- Um Downloader em cada máquina.

Copiar o projeto para ambas as máquinas e executar `./mvnw clean package` em
cada uma antes da demonstração.

Confirmar a conectividade a partir da Máquina 2:

```bash
ping -c 4 192.168.1.10
nc -vz 192.168.1.10 1099
```

Se `nc` não estiver instalado, verificar o porto com Bash:

```bash
timeout 3 bash -c '</dev/tcp/192.168.1.10/1099' \
  && echo 'Porto 1099 acessível' \
  || echo 'Não foi possível ligar ao porto 1099'
```

A firewall tem de permitir a comunicação RMI entre as máquinas. Além do porto
`1099`, o RMI pode usar portos dinâmicos.

`-Dsun.rmi.registry.registryAccessFilter=all` apenas desativa as restrições do
filtro de classes do Registry; não desbloqueia IPs nem configura a firewall.
Como `all` aceita todas as classes, mantém essa opção apenas se for necessária
para o ambiente de demonstração.

### Máquina 1 — IP `192.168.1.10`

Abrir terminais separados nesta ordem.

**Terminal 1 — Gateway**

```bash
java -Djava.rmi.server.hostname=192.168.1.10 \
  -Dsun.rmi.registry.registryAccessFilter=all \
  -cp 'target/classes:target/dependency/*' GatewayServer 1099
```

**Terminal 2 — Barrel 1**

```bash
java -Djava.rmi.server.hostname=192.168.1.10 \
  -cp 'target/classes:target/dependency/*' BarrelNode 1 1099
```

**Terminal 3 — Downloader**

```bash
java -cp 'target/classes:target/dependency/*' \
  DownloaderMain 192.168.1.10 1099 1 1,2
```

### Máquina 2 — IP `192.168.1.11`

Abrir terminais separados.

**Terminal 1 — Barrel 2, registado na Gateway da Máquina 1**

```bash
java -Djava.rmi.server.hostname=192.168.1.11 \
  -cp 'target/classes:target/dependency/*' \
  BarrelNode 2 1099 192.168.1.10
```

**Terminal 2 — Downloader**

```bash
java -cp 'target/classes:target/dependency/*' \
  DownloaderMain 192.168.1.10 1099 1 1,2
```

**Terminal 3 — cliente**

```bash
java -cp 'target/classes:target/dependency/*' \
  GoogolClient 192.168.1.10 1099
```

No cliente, usar as opções `1` e `4` para confirmar que a pesquisa funciona e
que as estatísticas mostram os dois Barrels.

## 4. Demonstração de sincronização de um Barrel novo

Esta demonstração deve ser feita numa execução limpa e com apenas o Barrel 1
ativo:

1. Arrancar a Gateway, o Barrel 1, os Downloaders e o cliente, seguindo a
   secção 2.
2. Indexar uma página e confirmar resultados com uma pesquisa.
3. Arrancar o Barrel 2:

   ```bash
   java -cp 'target/classes:target/dependency/*' BarrelNode 2 1099
   ```

4. Confirmar na consola do Barrel 2 a mensagem de sincronização automática.
5. No cliente, escolher `4` e confirmar que os dois Barrels estão ativos; repetir
   uma pesquisa para verificar a disponibilidade dos resultados.

Para fazer esta demonstração em duas máquinas, seguir a secção 3, mas adiar o
arranque do Barrel 2. Depois de indexar e confirmar uma página através do cliente,
executar na Máquina 2:

```bash
java -Djava.rmi.server.hostname=192.168.1.11 \
  -cp 'target/classes:target/dependency/*' \
  BarrelNode 2 1099 192.168.1.10
```

## 5. Começar com estado limpo

Antes de apagar o estado, parar todos os processos do Googol premindo `Ctrl+C`
nos respetivos terminais. Confirmar que não há outra instância a usar a fila.
O comando seguinte remove apenas o ficheiro de fila predefinido:

```bash
rm -f -- urls_queue.dat
```

Se `googol.properties` definir outro valor em `queue.file`, substituir
`urls_queue.dat` pelo caminho configurado. Depois, voltar a arrancar a Gateway,
os Barrels, os Downloaders e o cliente. O índice dos Barrels é mantido em
memória; reiniciá-los limpa os dados indexados. Confirmar o estado vazio com uma
pesquisa antes de começar a demonstração.

## 6. Parar os componentes

Premir `Ctrl+C` em cada terminal que esteja a executar a Gateway, um Barrel ou
um Downloader. Sair do cliente escolhendo `0` ou fechando o respetivo terminal.
Não apagar a fila enquanto os Downloaders ou a Gateway ainda estiverem ativos.

## 7. Problemas frequentes

- **`Address already in use`**: outra instância está a usar o porto `1099`.
  Parar essa instância ou escolher o mesmo porto alternativo para todos os
  componentes da execução.
- **`Connection refused` na Máquina 2**: confirmar a Gateway na Máquina 1,
  conectividade, endereço IP e regras da firewall.
- **O Barrel 2 não sincroniza**: confirmar que o Barrel 1 já tem páginas
  indexadas e que o Barrel 2 arrancou vazio.
- **`ClassNotFoundException`**: executar a partir da raiz do projeto e usar o
  classpath `target/classes:target/dependency/*`.
- **O Maven parece falhar apesar dos testes passarem**: consultar os ficheiros
  em `target/surefire-reports` com os comandos da secção 1.

Para a descrição da arquitetura, dos testes e das responsabilidades, consultar
[`README.md`](../README.md) e [`TESTES.md`](../test/TESTES.md). O guia equivalente
para PowerShell está em [`DEFESA.md`](./DEFESA.md).
