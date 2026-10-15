import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.Scanner;

/**
 * Cliente RMI com UI de consola simples. Se a Gateway falhar a meio de uma operação,
 * volta a ligar-se (com espera crescente) e repete a operação.
 * Uso: java GoogolClient [host] [porto]
 */
public class GoogolClient {
    private static final int MAX_RETRIES = 10;

    private interface Op<T> { T run(GatewayService gw) throws RemoteException; }

    /** Callback RMI para receber estatísticas em tempo real. */
    private static class StatsPrinter extends UnicastRemoteObject implements StatsListener {
        StatsPrinter() throws RemoteException { super(); }
        @Override public void onStatsChanged(SystemStats s) { System.out.println("\n" + s); }
    }

    private final String host;
    private final int port;
    private GatewayService gateway;

    GoogolClient(String host, int port) { this.host = host; this.port = port; }

    private void connect() throws RemoteException, NotBoundException {
        gateway = (GatewayService) LocateRegistry.getRegistry(host, port).lookup(GatewayServer.GATEWAY_NAME);
    }

    private <T> T call(Op<T> op) {
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                if (gateway == null) connect();
                return op.run(gateway);
            } catch (RemoteException | NotBoundException e) {
                gateway = null;
                System.err.println("Gateway indisponível (tentativa " + attempt + "/" + MAX_RETRIES + "). A tentar de novo...");
                try { Thread.sleep(Math.min(1000L * attempt, 5000L)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
        }
        System.err.println("Não foi possível contactar a Gateway.");
        return null;
    }

    private void search(Scanner in) {
        System.out.print("Termos de pesquisa: ");
        String query = in.nextLine();
        int page = 0;
        while (true) {
            final int p = page;
            SearchPage sp = call(gw -> gw.search(query, p));
            if (sp == null) return;
            if (sp.getResults().isEmpty()) { System.out.println("Sem resultados."); return; }
            int n = 1;
            for (SearchResult r : sp.getResults()) {
                System.out.printf("%d. %s%n   %s%n   %s%n   (%d ligações recebidas)%n",
                        n++, r.getTitle(), r.getUrl(), r.getCitation(), r.getIncomingLinks());
            }
            System.out.printf("Página %d/%d (%d resultados)%n", sp.getPage() + 1, sp.getTotalPages(), sp.getTotalResults());
            System.out.print("[n]ext, [p]revious, [l]igações de um resultado (ex: l 3), [s]air: ");
            String cmd = in.nextLine().trim().toLowerCase();
            if (cmd.equals("n") && sp.hasNext()) page++;
            else if (cmd.equals("p") && sp.hasPrevious()) page--;
            else if (cmd.startsWith("l")) {
                try {
                    int idx = Integer.parseInt(cmd.substring(1).trim()) - 1;
                    incoming(sp.getResults().get(idx).getUrl());
                } catch (RuntimeException e) {
                    System.out.println("Resultado inválido.");
                }
            } else if (cmd.equals("s")) return;
        }
    }

    private void incoming(String url) {
        List<String> links = call(gw -> gw.getIncomingLinks(url));
        if (links == null) return;
        System.out.println("Páginas que ligam para " + url + ":");
        if (links.isEmpty()) System.out.println("  (nenhuma conhecida)");
        for (String l : links) System.out.println("  " + l);
    }

    private void liveStats(Scanner in) {
        try {
            StatsPrinter listener = new StatsPrinter();
            if (call(gw -> { gw.registerStatsListener(listener); return Boolean.TRUE; }) == null) return;
            System.out.println("(estatísticas em tempo real; prima ENTER para sair)");
            in.nextLine();
            call(gw -> { gw.unregisterStatsListener(listener); return Boolean.TRUE; });
            UnicastRemoteObject.unexportObject(listener, true);
        } catch (RemoteException e) {
            System.err.println("Erro: " + e.getMessage());
        }
    }

    private void run() {
        Scanner in = new Scanner(System.in);
        while (true) {
            System.out.println("\n=== Googol ===\n1) Pesquisar\n2) Indexar URL\n3) Ligações para uma página\n"
                    + "4) Estatísticas (atuais)\n5) Estatísticas em tempo real\n0) Sair");
            System.out.print("> ");
            String opt = in.nextLine().trim();
            switch (opt) {
                case "1": search(in); break;
                case "2": {
                    System.out.print("URL: ");
                    String url = in.nextLine().trim();
                    Boolean ok = call(gw -> gw.indexUrl(url));
                    if (ok != null) System.out.println(ok ? "URL enviado para indexação." : "URL inválido (use http:// ou https://).");
                    break;
                }
                case "3": {
                    System.out.print("URL: ");
                    incoming(in.nextLine().trim());
                    break;
                }
                case "4": {
                    SystemStats s = call(GatewayService::getStats);
                    if (s != null) System.out.println(s);
                    break;
                }
                case "5": liveStats(in); break;
                case "0": return;
                default: System.out.println("Opção inválida.");
            }
        }
    }

    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
        new GoogolClient(host, port).run();
        System.exit(0); // termina também o callback exportado
    }
}
