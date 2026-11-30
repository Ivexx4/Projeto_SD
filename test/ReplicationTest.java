import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.downloader.ReliableMulticast;
import java.util.List;
import java.util.ArrayList;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes do reliable multicast visto do lado dos Storage Barrels.
 * <p>
 * Validam os pontos da checklist «A informação é idêntica em todos os storage
 * barrels» e «Omissão/falha de Barrel durante multicast com retransmissão».
 * Cada teste usa um Registry isolado e recetores {@link BarrelServer}
 * reais, sem precisar de Downloaders nem de acesso à rede externa.
 * </p>
 */
class ReplicationTest extends GatewayTestSupport {

    private static final String COMMON = "comum";

    @Test
    @DisplayName("A mesma página entregue às duas réplicas produz índices idênticos")
    void entregaIdenticaATodasAsReplicas() throws Exception {
        BarrelIndex idx1 = new BarrelIndex();
        BarrelIndex idx2 = new BarrelIndex();
        bindReceiver("1", idx1);
        bindReceiver("2", idx2);

        try (ReliableMulticast multicast = multicast(50)) {
            for (int i = 1; i <= 5; i++) multicast.send(page(i));
            assertEquals(0, multicast.pendingCount(), "Todas as entregas devem ter ACK imediato");
        }

        assertEquals(5, idx1.size(), "A réplica 1 deve ter as 5 páginas");
        assertEquals(5, idx2.size(), "A réplica 2 deve ter as 5 páginas");
        assertEquals(idx1.search(new String[]{COMMON}), idx2.search(new String[]{COMMON}),
                "As pesquisas nas duas réplicas devem ser iguais");
        assertEquals(4, idx1.incomingLinks("https://exemplo.sd/p1").size(),
                "As duas réplicas devem manter o mesmo grafo de in-links");
        assertEquals(idx1.incomingLinks("https://exemplo.sd/p1"),
                idx2.incomingLinks("https://exemplo.sd/p1"),
                "O grafo de in-links deve ser idêntico nas duas réplicas");
    }

    @Test
    @DisplayName("Uma réplica em baixo recebe a página quando volta a estar disponível")
    void replicaEmBaixoRecebeRetransmissao() throws Exception {
        BarrelIndex idx1 = new BarrelIndex();
        BarrelIndex idx2 = new BarrelIndex();
        bindReceiver("1", idx1);
        // A réplica 2 ainda não está registada: simula um Barrel em baixo.

        try (ReliableMulticast multicast = multicast(50)) {
            multicast.send(page(1));
            assertEquals(1, multicast.pendingCount(),
                    "A entrega à réplica em baixo fica pendente");
            assertEquals(1, idx1.size(), "A réplica ativa recebe a página imediatamente");
            assertEquals(0, idx2.size(), "A réplica em baixo não recebe nada");

            // O Barrel 2 arranca: passa a estar registado e a retransmissão entrega-lhe o pendente.
            bindReceiver("2", idx2);

            assertTrue(await(() -> multicast.pendingCount() == 0, 3_000),
                    "A retransmissão deve esvaziar a fila de pendentes");
            assertTrue(await(() -> idx2.size() == 1, 3_000),
                    "A réplica que voltou deve receber a página pendente");
        }

        assertEquals(1, idx1.size(), "A réplica 1 não deve receber duplicados");
        assertEquals(idx1.search(new String[]{COMMON}), idx2.search(new String[]{COMMON}),
                "No fim, as duas réplicas devem estar iguais");
    }

    @Test
    @DisplayName("Descobre uma réplica registada depois do arranque do Downloader")
    void descobreReplicaRegistadaDepoisDoArranque() throws Exception {
        BarrelIndex idx1 = new BarrelIndex();
        BarrelIndex idx3 = new BarrelIndex();
        bindReceiver("1", idx1);

        try (ReliableMulticast multicast = multicast(50, "1")) {
            bindReceiver("3", idx3);
            multicast.send(page(1));

            assertEquals(0, multicast.pendingCount(),
                    "A réplica descoberta deve receber a página imediatamente");
        }

        assertEquals(1, idx1.size(), "A réplica 1 deve receber a página");
        assertEquals(1, idx3.size(),
                "A réplica 3 deve ser descoberta sem reiniciar o emissor");
    }

    @Test
    @DisplayName("Entregar a mesma página duas vezes não duplica dados (idempotência)")
    void entregasDuplicadasSaoIdempotentes() throws Exception {
        BarrelIndex idx = new BarrelIndex();
        bindReceiver("1", idx);
        PageData page = page(1);

        try (ReliableMulticast multicast = multicast(50, "1")) {
            multicast.send(page);
            multicast.send(page);
            assertEquals(0, multicast.pendingCount(), "As duas entregas têm ACK");
        }

        assertEquals(1, idx.size(), "A página continua a aparecer uma única vez");
        assertEquals(1, idx.search(new String[]{COMMON}).size(),
                "A pesquisa devolve um único resultado");
    }

    private ReliableMulticast multicast(long retryMs) {
        return multicast(retryMs, "1", "2");
    }

    private ReliableMulticast multicast(long retryMs, String... ids) {
        return new ReliableMulticast("localhost", registryPort, List.of(ids), retryMs);
    }

    private void bindReceiver(String id, BarrelIndex index) throws Exception {
        BarrelServer barrel = new BarrelServer(id) {
            @Override
            public BarrelIndex getIndex() { return index; }
        };
        track(barrel);
        registry.rebind(BarrelServer.NAME_PREFIX + id, barrel);
    }

    /**
     * Cria uma página com o termo comum e ligações a todas as páginas anteriores,
     * para que a página 1 acumule in-links de forma previsível.
     */
    private static PageData page(int number) {
        List<String> words = new ArrayList<>(List.of(COMMON, "termo" + number));
        List<String> links = new ArrayList<>();
        for (int i = 1; i < number; i++) links.add("https://exemplo.sd/p" + i);
        return new PageData("https://exemplo.sd/p" + number,
                "Página " + number, "Resumo " + number, words, links);
    }
}

