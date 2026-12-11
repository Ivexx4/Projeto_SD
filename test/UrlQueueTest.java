import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.UrlQueueService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes da fila de URLs da Gateway: validação de URLs, idempotência,
 * persistência em disco entre reinícios e semântica at-least-once
 * ({@code take()} sem {@code ack()} não perde o URL).
 * <p>
 * Não são necessários Barrels: a fila é local à Gateway.
 * </p>
 */
class UrlQueueTest extends GatewayTestSupport {

    private static final String URL = "https://example.com/a";

    @BeforeEach
    void startGatewayInstance() throws Exception {
        startGateway();
    }

    @Test
    @DisplayName("URLs com esquema inválido ou sem host são rejeitados")
    void rejeitaUrlsInvalidos() throws Exception {
        assertFalse(gateway.indexUrl("ftp://invalido"), "Esquema ftp não é suportado");
        assertFalse(gateway.indexUrl("sem-host"), "URL sem esquema/host é inválido");
        assertEquals(0, gateway.size(), "Nenhum URL inválido deve entrar na fila");
    }

    @Test
    @DisplayName("URL http(s) válido é aceite e a submissão repetida é idempotente")
    void aceitaHttpEIdempotente() throws Exception {
        assertTrue(gateway.indexUrl(URL), "Um URL https válido deve ser aceite");
        assertTrue(gateway.indexUrl(URL), "Re-submeter o mesmo URL continua a ser aceite");
        assertEquals(1, gateway.size(), "O URL não deve ser duplicado na fila");
    }

    @Test
    @DisplayName("URL introduzido pelo utilizador via cliente RMI é enfileirado e confirmado")
    void urlIntroduzidoPeloUtilizadorViaRmi() throws Exception {
        // O cliente real usa GatewayService (opção 2 do menu) e o Downloader usa
        // UrlQueueService; ambos obtêm os respetivos stubs do mesmo Registry.
        GatewayService client = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);
        UrlQueueService downloader = (UrlQueueService) remote.lookup(GatewayServer.GATEWAY_NAME);
        String submetido = "  https://Example.COM/noticia?id=7#topo  ";

        assertFalse(client.indexUrl("ftp://invalido"), "O cliente recebe false para esquema não suportado");
        assertTrue(client.indexUrl(submetido), "Um URL http(s) introduzido pelo utilizador deve ser aceite");
        assertEquals(1, downloader.size(), "O URL introduzido pelo utilizador entra na fila");

        String entregue = downloader.take();
        assertEquals(submetido.trim(), entregue,
                "O Downloader recebe o URL normalizado (sem espaços nas extremidades)");

        downloader.ack(entregue);
        assertEquals(0, downloader.size(), "Após o ack do Downloader o URL sai definitivamente da fila");
    }

    @Test
    @DisplayName("take() entrega o URL e retira-o da fila")
    void takeRemoveDaFila() throws Exception {
        gateway.indexUrl(URL);

        assertEquals(URL, gateway.take(), "take() devolve o URL enfileirado");
        assertEquals(0, gateway.size(), "A fila fica vazia após take()");
    }

    @Test
    @DisplayName("URL sem ack sobrevive ao reinício da Gateway (at-least-once)")
    void urlSemAckSobreviveAoReinicio() throws Exception {
        gateway.indexUrl(URL);
        assertEquals(URL, gateway.take(), "O URL é entregue ao Downloader");

        restartGateway();

        assertEquals(1, gateway.size(), "O URL sem ack é restaurado no arranque seguinte");
        assertEquals(URL, gateway.take(), "O URL restaurado volta a ser entregue");
    }

    @Test
    @DisplayName("ack() remove o URL definitivamente, mesmo após novo reinício")
    void ackRemoveDefinitivamente() throws Exception {
        gateway.indexUrl(URL);
        String taken = gateway.take();

        gateway.ack(taken);
        assertEquals(0, gateway.size(), "ack() remove o URL da fila");

        restartGateway();
        assertEquals(0, gateway.size(), "Um URL confirmado não reaparece após reinício");
    }

    @Test
    @DisplayName("enqueueAll valida cada URL e ignora os inválidos")
    void enqueueAllIgnoraInvalidos() throws Exception {
        gateway.enqueueAll(List.of("https://example.com/b", "lixo", "ftp://x"));

        assertEquals(1, gateway.size(), "Só o URL válido deve entrar na fila");
    }

    @Test
    @DisplayName("A profundidade máxima é respeitada depois de reiniciar a Gateway")
    void limiteDeProfundidadePersisteAposReinicio() throws Exception {
        String root = "https://example.com/root";
        String levelOne = "https://example.com/one";
        String levelTwo = "https://example.com/two";
        String levelThree = "https://example.com/three";

        String previousDepth = System.getProperty("crawler.max.depth");
        System.setProperty("crawler.max.depth", "2");
        try {
            restartGateway();
            assertTrue(gateway.indexUrl(root));
            assertEquals(root, gateway.take());
            gateway.enqueueChildren(root, List.of(levelOne));
            gateway.ack(root);

            restartGateway();

            assertEquals(levelOne, gateway.take());
            gateway.enqueueChildren(levelOne, List.of(levelTwo));
            gateway.ack(levelOne);
            assertEquals(levelTwo, gateway.take());
            gateway.enqueueChildren(levelTwo, List.of(levelThree));
            gateway.ack(levelTwo);

            assertEquals(0, gateway.size(), "A página acima do limite não deve entrar na fila");
        } finally {
            if (previousDepth == null) {
                System.clearProperty("crawler.max.depth");
            } else {
                System.setProperty("crawler.max.depth", previousDepth);
            }
        }
    }

    @Test
    @DisplayName("Uma fila antiga continua a exploração ilimitada após reiniciar")
    void filaAntigaContinuaExploracaoIlimitada() throws Exception {
        closeGateway();
        java.nio.file.Files.writeString(
                queueFile.toPath(),
                "+ https://example.com/legacy" + System.lineSeparator());
        startGateway();

        String legacy = gateway.take();
        gateway.enqueueChildren(legacy, List.of("https://example.com/child"));
        gateway.ack(legacy);

        assertEquals(1, gateway.size(), "A entrada legada deve continuar a exploração sem limite");
    }

    @Test
    @DisplayName("A profundidade -1 permite explorar mais de dez níveis")
    void profundidadeNegativaPermiteExploracaoIlimitada() throws Exception {
        String previousDepth = System.getProperty("crawler.max.depth");
        System.setProperty("crawler.max.depth", "-1");
        try {
            restartGateway();
            String parent = "https://example.com/level-0";
            assertTrue(gateway.indexUrl(parent));

            for (int depth = 1; depth <= 12; depth++) {
                assertEquals(parent, gateway.take());
                gateway.ack(parent);
                String child = "https://example.com/level-" + depth;
                gateway.enqueueChildren(parent, List.of(child));
                parent = child;
            }

            assertEquals(parent, gateway.take(), "O URL no nível 12 deve ser aceite");
        } finally {
            if (previousDepth == null) {
                System.clearProperty("crawler.max.depth");
            } else {
                System.setProperty("crawler.max.depth", previousDepth);
            }
        }
    }

    @Test
    @DisplayName("Dois Downloaders simulados nunca processam o mesmo URL (deduplicação centralizada)")
    void doisDownloadersNaoDuplicamUrl() throws Exception {
        // Simula dois Downloaders obtendo stubs separados da mesma Gateway
        UrlQueueService d1 = (UrlQueueService) remote.lookup(GatewayServer.GATEWAY_NAME);
        UrlQueueService d2 = (UrlQueueService) remote.lookup(GatewayServer.GATEWAY_NAME);

        // Downloader 1 descobre links e enfileira
        d1.enqueueAll(List.of("https://example.com/a", "https://example.com/b", "https://example.com/c"));

        // Downloader 2 descobre os mesmos links (ex: páginas com links partilhados)
        d2.enqueueAll(List.of("https://example.com/b", "https://example.com/c", "https://example.com/d"));

        // A fila deve conter apenas 4 URLs únicos (a, b, c, d)
        assertEquals(4, gateway.size(), "A fila deve ter 4 URLs únicos após enqueueAll de ambos");

        // Cada URL deve ser processado exatamente uma vez
        var processados = new java.util.HashSet<String>();
        for (int i = 0; i < 4; i++) {
            String url = d1.take(); // alterna entre d1 e d2 não importa
            assertFalse(processados.contains(url), "URL " + url + " não deve ser duplicado");
            processados.add(url);
            d1.ack(url);
        }
        assertEquals(4, processados.size(), "Devem ter sido processados 4 URLs únicos");
    }

    @Test
    @DisplayName("Reinício da Gateway preserva o conjunto de URLs visitados")
    void reinicioPreservaVisitados() throws Exception {
        String url1 = "https://example.com/page1";
        String url2 = "https://example.com/page2";

        gateway.indexUrl(url1);
        gateway.indexUrl(url2);

        // Processa ambos
        String t1 = gateway.take();
        String t2 = gateway.take();
        gateway.ack(t1);
        gateway.ack(t2);

        assertEquals(0, gateway.size(), "Fila vazia após processar e confirmar");

        // Reinicia a Gateway
        restartGateway();

        // O conjunto de visitados deve ser preservado: URLs descobertos por Downloaders
        // (via enqueueAll) devem ser ignorados pois já foram visitados
        gateway.enqueueAll(List.of(url1, url2));
        assertEquals(0, gateway.size(), "enqueueAll deve ignorar URLs já visitados após reinício");

        // indexUrl explícito (via cliente) DEVE permitir reindexar URLs visitados
        // (requisito: pedido explícito do utilizador permite forçar reindexação)
        assertTrue(gateway.indexUrl(url1), "indexUrl explícito deve re-enfileirar URL visitado");
        assertEquals(1, gateway.size(), "URL reindexado entra na fila");

        // Processa o URL reindexado
        String reindexed = gateway.take();
        assertEquals(url1, reindexed);
        gateway.ack(reindexed);
        assertEquals(0, gateway.size(), "Fila vazia após processar reindexação");

        // URLs novos ainda devem funcionar
        String url3 = "https://example.com/page3";
        assertTrue(gateway.indexUrl(url3), "URL novo deve ser aceite");
        assertEquals(1, gateway.size(), "URL novo entra na fila");
    }

    @Test
    @DisplayName("indexUrl explícito permite reindexar um URL já visitado")
    void indexUrlExplicitoPermiteReindex() throws Exception {
        String url = "https://example.com/page";

        // Indexa e processa uma vez
        assertTrue(gateway.indexUrl(url));
        String taken = gateway.take();
        gateway.ack(taken);

        // Reinicia para simular cenário real
        restartGateway();

        // indexUrl explícito (via cliente) deve permitir reindexar
        assertTrue(gateway.indexUrl(url), "indexUrl explícito deve re-enfileirar URL visitado");
        assertEquals(1, gateway.size(), "URL reindexado entra na fila");

        // Processa novamente
        String taken2 = gateway.take();
        assertEquals(url, taken2, "Recebe o mesmo URL");
        gateway.ack(taken2);
        assertEquals(0, gateway.size(), "Fila vazia após segundo processamento");
    }
}
