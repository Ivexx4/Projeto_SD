package pt.uc.sd.googol.downloader;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Arranca o programa dos Downloaders: várias threads em paralelo a partilhar o mesmo
 * emissor de multicast e o mesmo conjunto de URLs visitados.
 * <p>
 * Uso: {@code java DownloaderMain [host] [porto] [nThreads] [idsRéplicas] [idInicial]}<br>
 * Exemplo: {@code java DownloaderMain localhost 1099 4 1,2 1}
 */
public class DownloaderMain {

    /**
     * Ponto de entrada.
     *
     * @param args [host] [porto] [nº de Downloaders] [ids das réplicas separados por vírgula] [id inicial]
     */
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
        int n = args.length > 2 ? Integer.parseInt(args[2]) : 4;
        List<String> replicas = args.length > 3 ? List.of(args[3].split(",")) : List.of("1", "2");
        int firstId = args.length > 4 ? Integer.parseInt(args[4]) : 1;
        if (n < 0 || firstId < 1) {
            throw new IllegalArgumentException("O número de Downloaders não pode ser negativo e o ID inicial tem de ser positivo.");
        }
        int lastId = n == 0 ? firstId - 1 : Math.addExact(firstId, n - 1);

        ReliableMulticast multicast = new ReliableMulticast(host, port, replicas);
        Set<String> visited = ConcurrentHashMap.newKeySet();
        BloomFilter bloomFilter = new BloomFilter(1_000_000, 5);
        for (int i = 0; i < n; i++) {
            int id = firstId + i;
            new Thread(new Downloader(id, host, port, visited, bloomFilter, multicast), "downloader-" + id).start();
        }
        String idRange = n == 0 ? "nenhum" : firstId + "-" + lastId;
        System.out.println(n + " Downloaders a correr (IDs: " + idRange
                + ", réplicas: " + replicas + "). Ctrl+C para parar.");
    }
}
