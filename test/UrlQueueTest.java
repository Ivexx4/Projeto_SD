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
}
