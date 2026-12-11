package pt.uc.sd.googol.downloader;

import org.jsoup.HttpStatusException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.UnsupportedMimeTypeException;

import pt.uc.sd.googol.config.GoogolConfig;
import pt.uc.sd.googol.config.StopWords;
import pt.uc.sd.googol.gateway.UrlQueueService;
import pt.uc.sd.googol.gateway.GatewayServer;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Um Downloader (web crawler). Corre numa thread e repete:
 * <ol>
 *   <li>pede um URL à fila da Gateway ({@link UrlQueueService#take()});</li>
 *   <li>descarrega e analisa a página com o jsoup (título, citação, palavras, links);</li>
 *   <li>entrega o resultado a todos os Barrels via {@link ReliableMulticast};</li>
 *   <li>devolve à fila os links encontrados.</li>
 * </ol>
 * Vários Downloaders correm em paralelo (ver {@link DownloaderMain}). A Gateway mantém
 * o conjunto persistente de URLs já visitados e é a autoridade final de deduplicação
 * (visited/queued/in-flight): qualquer URL devolvido pela fila é processado e
 * confirmado com {@code ack()}, mesmo que já tenha sido visitado localmente (por
 * exemplo numa reindexação manual). O conjunto local {@code visited} e o BloomFilter
 * servem apenas como otimização para filtrar os links descobertos antes de os
 * devolver à fila, evitando chamadas RMI desnecessárias. Se a Gateway cair, o
 * Downloader volta a ligar-se sozinho.
 *
 * <p><b>Retry logic:</b> Falhas transitórias (timeout, erro de rede, HTTP 5xx, 429) são
 * repetidas até {@code downloader.max.retries} vezes com backoff exponencial
 * ({@code downloader.retry.base.delay.ms} * 2^tentativa, limitado a
 * {@code downloader.retry.max.delay.ms}). Falhas permanentes (4xx exceto 429, conteúdo
 * não-HTML, URL malformado) não são repetidas. O {@code ack()} só acontece após o último
 * falhanço (ou sucesso) para não bloquear a fila.</p>
 */
public class Downloader implements Runnable {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";
    private static final int TIMEOUT_MS = 15_000;
    private static final int CITATION_CHARS = 600;
    private static final long IDLE_MS = 1000;
    private static final long RECONNECT_MS = 2000;

    // Parâmetros de retry configuráveis
    private final int maxRetries;
    private final long baseRetryDelayMs;
    private final long maxRetryDelayMs;

    private final String host;
    private final int port;
    private final Set<String> visited;      // otimização local (evita chamadas RMI redundantes)
    private final BloomFilter bloomFilter;  // otimização probabilística local
    private final ReliableMulticast multicast;
    private volatile boolean running = true;
    private UrlQueueService queue; // stub da fila (usado só por esta thread)

    /**
     * Cria um Downloader.
     *
     * @param id          identificador deste Downloader
     * @param host        máquina onde está o RMI Registry
     * @param port        porto do RMI Registry
     * @param visited     conjunto local de URLs já visitados (otimização, thread-safe)
     * @param bloomFilter filtro de Bloom local para otimização
     * @param multicast   emissor que entrega as páginas aos Barrels
     */
    public Downloader(int id, String host, int port, Set<String> visited, BloomFilter bloomFilter, ReliableMulticast multicast) {
        this.host = host;
        this.port = port;
        this.visited = visited;
        this.bloomFilter = bloomFilter;
        this.multicast = multicast;

        // Carregar configuração de retry
        this.maxRetries = GoogolConfig.getInt("downloader.max.retries", 3);
        this.baseRetryDelayMs = GoogolConfig.getLong("downloader.retry.base.delay.ms", 1000);
        this.maxRetryDelayMs = GoogolConfig.getLong("downloader.retry.max.delay.ms", 30_000);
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
                // Qualquer URL devolvido pela fila é processado e confirmado com ack(),
                // sempre. A Gateway é a autoridade de deduplicação
                // (visited/queued/inFlight): um URL re-enfileirado — por exemplo por uma
                // indexação manual (indexUrl) de um URL que este Downloader já conhecia —
                // tem de ser reprocessado, não ignorado localmente.
                // O BloomFilter e o conjunto local alimentam apenas o filtro de links
                // descobertos (ver {@link #enqueueNew}), para reduzir chamadas RMI.
                bloomFilter.add(url);
                visited.add(url);
                process(url);
            }
        }
    }

    /** Descarrega e analisa uma página, entrega-a aos Barrels e devolve os links à fila. */
    private void process(String url) {
        boolean success = false;
        String failureReason = null;
        int attempts = 0;

        try {
            for (int attempt = 0; attempt <= maxRetries; attempt++) {
                attempts++;
                try {
                    Document doc = Jsoup.connect(url)
                            .timeout(TIMEOUT_MS)
                            .userAgent(USER_AGENT)
                            .followRedirects(true)
                            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                            .header("Accept-Language", "pt-PT,pt;q=0.9,en-US;q=0.8,en;q=0.7")
                            .get();

                    String title = doc.title().isBlank() ? url : doc.title().trim();
                    String text = extractContentText(doc);
                    String citation = createCitation(text);

                    Set<String> words = new LinkedHashSet<>();
                    for (String w : (title + " " + text).toLowerCase().split("[^\\p{L}\\p{N}]+"))
                        if (StopWords.shouldIndex(w)) words.add(w);

                    Set<String> links = new LinkedHashSet<>();
                    for (Element a : doc.select("a[href]")) {
                        String l = clean(a.attr("abs:href"));
                        if (l != null && !l.equals(url)) links.add(l);
                    }

                    multicast.sendNonBlocking(new PageData(url, title, citation, new ArrayList<>(words), new ArrayList<>(links)));
                    // sendNonBlocking: a entrega aos Barrels corre em background (pendentes +
                    // retransmissão a 2 s); o crawler não espera os Barrels para prosseguir.
                    enqueueNew(url, links);
                    System.out.printf("[Downloader] %s (%d palavras, %d links)%n", url, words.size(), links.size());
                    success = true;
                    break; // Sucesso - sai do loop de retry

                } catch (UnsupportedMimeTypeException e) {
                    // Conteúdo não-HTML (PDF, imagem, etc.) - falha permanente
                    failureReason = "conteúdo não-HTML (" + e.getMimeType() + ")";
                    break; // Não tenta de novo

                } catch (HttpStatusException e) {
                    int statusCode = e.getStatusCode();
                    // 4xx (exceto 429 e 403 que podem ser temporários/bloqueios de bot) = permanente; 5xx e estes códigos = transitório
                    if (statusCode >= 400 && statusCode < 500 && statusCode != 429 && statusCode != 403) {
                        failureReason = "HTTP " + statusCode;
                        break; // Erro de cliente permanente - não tenta de novo
                    }
                    // 5xx ou 429/403 = transitório, continua para retry
                    failureReason = "HTTP " + statusCode;
                    if (attempt < maxRetries) {
                        long delay = calculateBackoff(attempt);
                        System.err.printf("[Downloader] %s falhou (%s), tentativa %d/%d, espera %dms%n",
                                url, failureReason, attempt + 1, maxRetries, delay);
                        pause(delay);
                        continue;
                    }
                    break; // Última tentativa falhou

                } catch (SocketTimeoutException | SocketException e) {
                    // Erros de rede/timeout = transitório
                    failureReason = e.getClass().getSimpleName() + ": " + e.getMessage();
                    if (attempt < maxRetries) {
                        long delay = calculateBackoff(attempt);
                        System.err.printf("[Downloader] %s falhou (%s), tentativa %d/%d, espera %dms%n",
                                url, failureReason, attempt + 1, maxRetries, delay);
                        pause(delay);
                        continue;
                    }
                    break; // Última tentativa falhou

                } catch (IOException e) {
                    // Outros erros de I/O de rede (SSL, reset, EOF, etc.) = transitório
                    failureReason = e.getClass().getSimpleName() + ": " + e.getMessage();
                    if (attempt < maxRetries) {
                        long delay = calculateBackoff(attempt);
                        System.err.printf("[Downloader] %s falhou (%s), tentativa %d/%d, espera %dms%n",
                                url, failureReason, attempt + 1, maxRetries, delay);
                        pause(delay);
                        continue;
                    }
                    break; // Última tentativa falhou

                } catch (RuntimeException e) {
                    // Erros de código/lógica - considerar permanente
                    failureReason = e.getClass().getSimpleName() + ": " + e.getMessage();
                    break; // Não tenta de novo
                }
            }
        } finally {
            // At-least-once: em qualquer saída de process() (sucesso, falha
            // permanente ou retries esgotados) o URL é confirmado exatamente uma
            // vez, para não ficar preso no estado in-flight da Gateway e não ser
            // reenfileirado pelo timeout.
            if (!success) {
                System.err.println("[Downloader] desistiu de " + url + " após " + attempts
                        + " tentativa(s): " + failureReason);
            }
            ack(url);
        }
    }

    static String extractContentText(Document doc) {
        Element main = doc.selectFirst("main, article, [role=main]");
        Element content = main != null
                ? main.clone()
                : doc.body() != null ? doc.body().clone() : doc.clone();
        content.select(
                "script, style, noscript, template, svg, iframe, canvas, nav, footer, aside, form, "
                        + "[hidden], [aria-hidden=true], [role=navigation], [role=banner], [role=contentinfo]")
                .remove();
        if (main == null) {
            content.select("header").remove();
        }
        return content.text();
    }

    static String createCitation(String text) {
        return text.length() > CITATION_CHARS
                ? text.substring(0, CITATION_CHARS) + "..."
                : text;
    }

    /**
     * Calcula o atraso de backoff exponencial com jitter.
     * baseDelay * 2^attempt, limitado a maxDelay, mais jitter aleatório (0-25%).
     */
    private long calculateBackoff(int attempt) {
        long delay = baseRetryDelayMs * (1L << attempt); // base * 2^attempt
        if (delay > maxRetryDelayMs) delay = maxRetryDelayMs;
        // Adiciona jitter (0-25%) para evitar thundering herd
        long jitter = (long) (delay * ThreadLocalRandom.current().nextDouble() * 0.25);
        return delay + jitter;
    }

    /**
     * Devolve à fila os links descobertos, filtrando primeiro os que este Downloader
     * já conhece (BloomFilter + conjunto local) para reduzir chamadas RMI à Gateway.
     * A Gateway continua a ser a autoridade final de deduplicação: um falso positivo do
     * Bloom filter apenas deixa de enviar o link por este caminho, mas uma indexação
     * manual ({@code indexUrl}) passa por cima deste filtro e é sempre re-enfileirada.
     */
    private void enqueueNew(String parentUrl, Set<String> links) {
        if (links == null || links.isEmpty()) return;
        List<String> fresh = new ArrayList<>();
        for (String link : links) {
            // Otimização local: links já conhecidos (com confirmação por visited, para
            // minimizar o efeito de falsos positivos do Bloom) não são enviados.
            if (bloomFilter.mightContain(link) && visited.contains(link)) continue;
            bloomFilter.add(link);
            visited.add(link);
            fresh.add(link);
        }
        if (fresh.isEmpty()) return;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                queue().enqueueChildren(parentUrl, fresh);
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
