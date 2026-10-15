# Googol – Motor de pesquisa (Meta 1)
Sistemas Distribuídos 2026/27 · Grupo: Gonçalo Lopes (2024________) e Ivo Rosa (2024209219)

## 1. Arquitetura e organização do código
Programas: **Gateway** (`GatewayServer`), **Storage Barrels** (`StorageBarrelServer`), **Downloaders** (*E1: classe*), **Cliente** (`GoogolClient`). A fila de URLs está na Gateway. Tabela de ficheiros e responsabilidades: ver `RELATORIO.md` §1.2.

## 2. Requisitos e compilação
- Java 17+ *(confirmar versão usada)*; biblioteca **jsoup** (*E1: nome do JAR e onde colocar, p. ex. `lib/jsoup-x.y.z.jar`*).
```
javac -cp "lib/*" *.java
```
*(E1: ajustar o comando se houver pacotes/estrutura de pastas.)*

## 3. Execução (por esta ordem, mesma máquina)
1. Gateway (cria o RMI Registry): `java GatewayServer 1099`
2. Barrels: `java -cp ".:lib/*" StorageBarrelServer 1 1099` e `... StorageBarrelServer 2 1099` *(E1: acrescentar argumentos do multicast)*
3. Downloaders: *(E1: comando e nº de Downloaders)*
4. Cliente: `java GoogolClient localhost 1099`
(No Windows, usar `;` em vez de `:` no classpath.)

## 4. Configuração
Porto do Registry: 1099 (argumento). Nomes RMI: `GatewayService`, `BarrelService_<id>`. Tamanho de página: 10. TTL da cache: 30 s. *(E1: restantes parâmetros: nº de réplicas, timeouts, ficheiros de persistência.)*

## 5. Utilização do cliente
Menu: 1 Pesquisar (n/p para páginas, `l <n>` para ligações do resultado n) · 2 Indexar URL · 3 Ligações para uma página · 4 Estatísticas · 5 Estatísticas em tempo real (ENTER para sair).

## 6. Replicação do índice *(Elemento 1)*
Resumo do reliable multicast e como arrancar/reiniciar réplicas. Detalhe em `RELATORIO.md` §2.

## 7. RPC/RMI, failover e estatísticas *(Elemento 2)*
Round-robin entre Barrels, failover automático na Gateway, retry no cliente, callbacks de estatísticas só quando há alterações. Detalhe em `RELATORIO.md` §3.

## 8. Distribuição de tarefas
Ver `RELATORIO.md` §4.

## 9. Testes
Ver tabela em `RELATORIO.md` §5.

## 10. Limitações conhecidas
Fila de URLs em memória (perde-se se a Gateway reiniciar); Registry e Barrels na mesma máquina; *(E1: persistência e outras)*.
