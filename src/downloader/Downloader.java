package pt.uc.sd.googol.downloader;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import pt.uc.sd.googol.gateway.UrlQueueService;
import pt.uc.sd.googol.gateway.GatewayServer;

import java.io.IOException;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Um Downloader (web crawler). Corre numa thread e repete:
 * <ol>
 *   <li>pede um URL à fila da Gateway ({@link UrlQueueService#take()});</li>
 *   <li>descarrega e analisa a página com o jsoup (título, citação, palavras, links);</li>
 *   <li>entrega o resultado a todos os Barrels via {@link ReliableMulticast};</li>
 *   <li>devolve à fila os links encontrados que ainda não foram visitados.</li>
 * </ol>
 * Vários Downloaders correm em paralelo (ver {@link DownloaderMain}). Como o {@code take()}
 * retira o URL da fila, e todos partilham o mesmo conjunto de URLs já visitados, cada URL
 * é indexado por um só Downloader. Se a Gateway cair, o Downloader volta a ligar-se sozinho.
 */
public class Downloader implements Runnable {
    private static final int TIMEOUT_MS = 10_000;
    private static final int CITATION_CHARS = 150;
    private static final long IDLE_MS = 1000;
    private static final long RECONNECT_MS = 2000;

    private final String host;
    private final int port;
    private final Set<String> visited;
    private final BloomFilter bloomFilter;
    private final ReliableMulticast multicast;
    private volatile boolean running = true;
    private UrlQueueService queue; // stub da fila (usado só por esta thread)

    /**
     * Cria um Downloader.
     *
     * @param id          identificador deste Downloader
     * @param host        máquina onde está o RMI Registry
     * @param port        porto do RMI Registry
     * @param visited     conjunto partilhado de URLs já visitados (tem de ser thread-safe)
     * @param bloomFilter filtro de Bloom partilhado para otimização
     * @param multicast   emissor que entrega as páginas aos Barrels
     */
    public Downloader(int id, String host, int port, Set<String> visited, BloomFilter bloomFilter, ReliableMulticast multicast) {
        this.host = host;
        this.port = port;
        this.visited = visited;
        this.bloomFilter = bloomFilter;
        this.multicast = multicast;
    }

    /** Pede a este Downloader que termine depois da página atual. */
    public void stop() {
        running = false;
    }

    /** Ciclo principal: tirar URL, processar, repetir. */
    @Override
    public void run() {
        while (running) {
            String url;
            try {
                url = queue().take();
            } catch (RemoteException | NotBoundException e) {
                queue = null; // volta a procurar a Gateway no Registry
                System.err.println("[Downloader] Gateway indisponível, a tentar de novo...");
                pause(RECONNECT_MS);
                continue;
            }
            if (url == null) { // fila vazia
                pause(IDLE_MS);
                continue;
            }
            url = clean(url);
            if (url != null) {
                // Otimização com Bloom Filter: se o filtro disser que já existe,
                // validamos no Set seguro. Se disser que não existe, temos a certeza absoluta.
                boolean mightExist = bloomFilter.contains(url);
                if ((!mightExist || visited.contains(url)) && !visited.add(url)) {
                    // Já visitado
                    continue;
                }
                bloomFilter.add(url);
                process(url);
            }
        }
    }

    /** Descarrega e analisa uma página, entrega-a aos Barrels e devolve os links à fila. */
    private void process(String url) {
        try {
            Document doc = Jsoup.connect(url).timeout(TIMEOUT_MS).userAgent("GoogolBot/1.0").get();

            String title = doc.title().isBlank() ? url : doc.title().trim();
            String text = doc.text();
            String citation = text.length() > CITATION_CHARS ? text.substring(0, CITATION_CHARS) + "..." : text;

            Set<String> words = new LinkedHashSet<>();
            for (String w : (title + " " + text).toLowerCase().split("[^\\p{L}\\p{N}]+"))
                if (!w.isEmpty()) words.add(w);

            Set<String> links = new LinkedHashSet<>();
            for (Element a : doc.select("a[href]")) {
                String l = clean(a.attr("abs:href"));
                if (l != null && !l.equals(url)) links.add(l);
            }

            multicast.send(new PageData(url, title, citation, new ArrayList<>(words), new ArrayList<>(links)));
            enqueueNew(links);
            System.out.printf("[Downloader] %s (%d palavras, %d links)%n", url, words.size(), links.size());
        } catch (IOException | RuntimeException e) { // página inacessível, não-HTML, URL mal formado...
            System.err.println("[Downloader] ignorado " + url + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            // At-least-once: se este processo morrer antes daqui, a Gateway reenfileira o URL.
            ack(url);
        }
    }

    /** Devolve à fila os links ainda não visitados, com algumas tentativas se a Gateway falhar. */
    private void enqueueNew(Set<String> links) {
        List<String> fresh = new ArrayList<>();
        for (String l : links) {
            if (l != null) {
                boolean mightExist = bloomFilter.contains(l);
                if ((mightExist && visited.contains(l)) || !visited.contains(l)) {
                    // Se não está no Bloom filter, é garantidamente novo.
                    // Se o Bloom diz que sim mas não está no visited, pode ser falso positivo do Bloom,
                    // mas para garantir segurança tratamos como novo apenas se não estiver em nenhum.
                    if (!mightExist) {
                        fresh.add(l);
                    } else if (!visited.contains(l)) {
                        fresh.add(l);
                    }
                }
            }
        }
        if (fresh.isEmpty()) return;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                queue().enqueueAll(fresh);
                return;
            } catch (RemoteException | NotBoundException e) {
                queue = null;
                pause(RECONNECT_MS);
            }
        }
        System.err.println("[Downloader] não foi possível devolver " + fresh.size() + " links à fila");
    }

    /**
     * Confirma à Gateway que o URL foi processado. Se a confirmação falhar, o URL
     * permanece em processamento e acaba por ser reenfileirado pelo timeout da fila.
     */
    private void ack(String url) {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                queue().ack(url);
                return;
            } catch (RemoteException | NotBoundException e) {
                queue = null;
                pause(RECONNECT_MS);
            }
        }
        System.err.println("[Downloader] ack falhou para " + url + " (será reenfileirado pela Gateway)");
    }

    /** Obtém (e guarda) o stub da fila. A Gateway implementa também {@link UrlQueueService}. */
    private UrlQueueService queue() throws RemoteException, NotBoundException {
        if (queue == null)
            queue = (UrlQueueService) LocateRegistry.getRegistry(host, port).lookup(GatewayServer.GATEWAY_NAME);
        return queue;
    }

    /**
     * Normaliza um URL: tira espaços e o fragmento ("#...") e rejeita o que não for http/https.
     *
     * @param u URL bruto
     * @return URL normalizado, ou null se não servir
     */
    static String clean(String u) {
        if (u == null) return null;
        u = u.trim();
        int hash = u.indexOf('#');
        if (hash >= 0) u = u.substring(0, hash);
        String lower = u.toLowerCase();
        return (lower.startsWith("http://") || lower.startsWith("https://")) ? u : null;
    }

    private void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }
}
