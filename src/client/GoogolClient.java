package pt.uc.sd.googol.client;

import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.barrel.SearchResult;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Cliente RMI da aplicação Googol com interface de consola.
 * <p>
 * Apresenta alta tolerância a falhas na comunicação com a Gateway:
 * se a Gateway estiver temporariamente indisponível ou reiniciar durante qualquer operação,
 * o cliente tenta automaticamente reconectar-se recorrendo a backoff exponencial com espera progressiva.
 * </p>
 * <p>
 * O ciclo de vida do callback de estatísticas em tempo real ({@link StatsListener})
 * é gerido de forma estrita com {@code try ... finally} e shutdown hooks, garantindo que o objeto
 * remoto é sempre limpo via {@link UnicastRemoteObject#unexportObject}.
 * </p>
 * <p>
 * Uso: {@code java GoogolClient [host] [porto]}
 * </p>
 */
public class GoogolClient {
    private static final int MAX_RETRIES = 10;
    private static final long INITIAL_BACKOFF_MS = 500;
    private static final long MAX_BACKOFF_MS = 8000;

    /**
     * Interface funcional para executar chamadas remotas através do stub da Gateway.
     *
     * @param <T> Tipo de retorno da operação
     */
    private interface Op<T> {
        T run(GatewayService gw) throws RemoteException;
    }

    /**
     * Callback RMI para receção assíncrona de atualizações das estatísticas globais do sistema.
     */
    private static class StatsPrinter extends UnicastRemoteObject implements StatsListener {
        StatsPrinter() throws RemoteException {
            super();
        }

        @Override
        public void onStatsChanged(SystemStats s) {
            System.out.println("\n" + s);
        }
    }

    private final String host;
    private final int port;
    private GatewayService gateway;
    private final AtomicReference<StatsPrinter> activePrinter = new AtomicReference<>(null);

    /**
     * Constrói uma nova instância do cliente Googol associada ao endereço da Gateway.
     *
     * @param host Endereço IP ou hostname onde a Gateway se encontra (ex: "localhost")
     * @param port Porto do RMI Registry (ex: 1099)
     */
    public GoogolClient(String host, int port) {
        this.host = host;
        this.port = port;

        // Regista shutdown hook para assegurar que o listener RMI é desexportado caso o cliente seja interrompido
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            StatsPrinter p = activePrinter.getAndSet(null);
            if (p != null) {
                try {
                    UnicastRemoteObject.unexportObject(p, true);
                } catch (Exception ignored) {}
            }
        }, "googol-client-shutdown"));
    }

    /**
     * Estabelece a ligação inicial ao RMI Registry e obtém a referência remota para o serviço Gateway.
     *
     * @throws RemoteException se ocorrer uma falha de rede/RMI
     * @throws NotBoundException se o nome do serviço Gateway ainda não estiver registado
     */
    private void connect() throws RemoteException, NotBoundException {
        gateway = (GatewayService) LocateRegistry.getRegistry(host, port).lookup(GatewayServer.GATEWAY_NAME);
    }

    /**
     * Executa uma operação RMI com tolerância a falhas e reconexão automática com backoff exponencial.
     *
     * @param <T> Tipo do valor retornado pela operação
     * @param op Ação a invocar sobre a Gateway
     * @return O resultado retornado pela Gateway, ou {@code null} se esgotadas todas as tentativas
     */
    private <T> T call(Op<T> op) {
        long currentBackoff = INITIAL_BACKOFF_MS;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                if (gateway == null) {
                    connect();
                }
                return op.run(gateway);
            } catch (RemoteException | NotBoundException e) {
                gateway = null;
                if (attempt == MAX_RETRIES) {
                    System.err.println("Erro: Falha definitiva após " + MAX_RETRIES
                            + " tentativas (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ").");
                    break;
                }
                System.err.printf("Gateway indisponível (tentativa %d/%d: %s). A aguardar %d ms...%n",
                        attempt, MAX_RETRIES, e.getClass().getSimpleName(), currentBackoff);
                try {
                    Thread.sleep(currentBackoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    System.err.println("Operação interrompida pelo utilizador.");
                    return null;
                }
                currentBackoff = Math.min(currentBackoff * 2, MAX_BACKOFF_MS);
            }
        }
        System.err.println("Não foi possível contactar a Gateway. Verifique se o servidor está ativo.");
        return null;
    }

    /**
     * Menu interativo de pesquisa de páginas com suporte a paginação (10 em 10) e consulta de in-links.
     *
     * @param in Scanner para leitura dos comandos da consola
     */
    private void search(Scanner in) {
        System.out.print("Termos de pesquisa: ");
        String query = in.nextLine();
        int page = 0;
        while (true) {
            final int p = page;
            SearchPage sp = call(gw -> gw.search(query, p));
            if (sp == null) return;
            if (sp.getResults().isEmpty()) {
                System.out.println("Sem resultados para os termos indicados.");
                return;
            }
            int n = p * sp.getPageSize() + 1;
            for (SearchResult r : sp.getResults()) {
                System.out.printf("%d. %s%n   %s%n   %s%n   (%d ligações recebidas)%n",
                        n++, r.getTitle(), r.getUrl(), r.getCitation(), r.getIncomingLinks());
            }
            System.out.printf("Página %d/%d (%d resultados)%n",
                    sp.getPage() + 1, Math.max(1, sp.getTotalPages()), sp.getTotalResults());
            System.out.print("[n]ext, [p]revious, [l]igações de um resultado (ex: l 3), [s]air: ");
            String cmd = in.nextLine().trim().toLowerCase();
            if (cmd.equals("n")) {
                if (sp.hasNext()) {
                    page++;
                } else {
                    System.out.println("Já se encontra na última página.");
                }
            } else if (cmd.equals("p")) {
                if (sp.hasPrevious()) {
                    page--;
                } else {
                    System.out.println("Já se encontra na primeira página.");
                }
            } else if (cmd.startsWith("l")) {
                try {
                    int idx = Integer.parseInt(cmd.substring(1).trim()) - 1;
                    if (idx >= 0 && idx < sp.getResults().size()) {
                        incoming(sp.getResults().get(idx).getUrl());
                    } else {
                        System.out.println("Número de resultado fora dos limites da página atual.");
                    }
                } catch (NumberFormatException e) {
                    System.out.println("Comando inválido. Exemplo de uso: 'l 2'");
                }
            } else if (cmd.equals("s")) {
                return;
            }
        }
    }

    /**
     * Consulta e apresenta na consola os URLs que possuem hiperligações a apontar para o URL especificado.
     *
     * @param url URL da página alvo
     */
    private void incoming(String url) {
        List<String> links = call(gw -> gw.getIncomingLinks(url));
        if (links == null) return;
        System.out.println("Páginas que ligam para " + url + ":");
        if (links.isEmpty()) {
            System.out.println("  (nenhuma página conhecida)");
        } else {
            for (String l : links) {
                System.out.println("  " + l);
            }
        }
    }

    /**
     * Subscreve e apresenta as estatísticas globais do sistema em tempo real via callback RMI.
     * O unexportObject do listener é rigorosamente garantido em bloco finally e no shutdown hook.
     *
     * @param in Scanner para aguardar confirmação de saída do utilizador
     */
    private void liveStats(Scanner in) {
        StatsPrinter listener = null;
        try {
            listener = new StatsPrinter();
            activePrinter.set(listener);
            final StatsPrinter finalListener = listener;

            Boolean registered = call(gw -> {
                gw.registerStatsListener(finalListener);
                return Boolean.TRUE;
            });

            if (Boolean.TRUE.equals(registered)) {
                System.out.println("(Estatísticas em tempo real ativas; prima ENTER para terminar a subscrição)");
                in.nextLine();
                try {
                    call(gw -> {
                        gw.unregisterStatsListener(finalListener);
                        return Boolean.TRUE;
                    });
                } catch (Exception e) {
                    System.err.println("Aviso ao desregistar listener da Gateway: " + e.getMessage());
                }
            } else {
                System.err.println("Não foi possível subscrever as estatísticas em tempo real.");
            }
        } catch (RemoteException e) {
            System.err.println("Erro ao inicializar callback de estatísticas: " + e.getMessage());
        } finally {
            if (listener != null) {
                activePrinter.compareAndSet(listener, null);
                try {
                    UnicastRemoteObject.unexportObject(listener, true);
                    System.out.println("(Callback de estatísticas terminado limpo)");
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Ciclo principal da aplicação cliente com menu interativo.
     */
    public void run() {
        Scanner in = new Scanner(System.in);
        while (true) {
            System.out.println("""

=== Googol ===
1) Pesquisar
2) Indexar URL
3) Ligações para uma página
4) Estatísticas (atuais)
5) Estatísticas em tempo real
0) Sair""");
            System.out.print("> ");
            String opt = in.nextLine().trim();
            switch (opt) {
                case "1" -> search(in);
                case "2" -> {
                    System.out.print("URL: ");
                    String url = in.nextLine().trim();
                    Boolean ok = call(gw -> gw.indexUrl(url));
                    if (ok != null) {
                        System.out.println(ok ? "URL enviado para indexação."
                                : "URL inválido (deve utilizar o protocolo http:// ou https://).");
                    }
                }
                case "3" -> {
                    System.out.print("URL: ");
                    incoming(in.nextLine().trim());
                }
                case "4" -> {
                    SystemStats s = call(GatewayService::getStats);
                    if (s != null) System.out.println(s);
                }
                case "5" -> liveStats(in);
                case "0" -> {
                    return;
                }
                default -> System.out.println("Opção inválida.");
            }
        }
    }

    /**
     * Ponto de entrada do cliente Googol.
     *
     * @param args Argumentos da linha de comandos: [host] [porto]
     */
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
        try {
            new GoogolClient(host, port).run();
        } finally {
            System.exit(0);
        }
    }
}
