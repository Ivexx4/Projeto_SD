import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Arranca o programa dos Downloaders: várias threads em paralelo a partilhar o mesmo
 * emissor de multicast e o mesmo conjunto de URLs visitados.
 * <p>
 * Uso: {@code java DownloaderMain [host] [porto] [nThreads] [idsRéplicas]}<br>
 * Exemplo: {@code java DownloaderMain localhost 1099 4 1,2}
 */
public class DownloaderMain {

    /**
     * Ponto de entrada.
     *
     * @param args [host] [porto] [nº de Downloaders] [ids das réplicas separados por vírgula]
     */
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
        int n = args.length > 2 ? Integer.parseInt(args[2]) : 4;
        List<String> replicas = args.length > 3 ? List.of(args[3].split(",")) : List.of("1", "2");

        ReliableMulticast multicast = new ReliableMulticast(host, port, replicas);
        Set<String> visited = ConcurrentHashMap.newKeySet();
        for (int i = 1; i <= n; i++)
            new Thread(new Downloader(i, host, port, visited, multicast), "downloader-" + i).start();
        System.out.println(n + " Downloaders a correr (réplicas: " + replicas + "). Ctrl+C para parar.");
    }
}
