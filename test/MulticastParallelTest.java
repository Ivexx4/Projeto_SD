import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.BarrelSnapshot;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.downloader.ReliableMulticast;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes de concorrência e paralelismo do ReliableMulticast.
 * Garante que réplicas lentas não bloqueiam o Downloader nem outras réplicas.
 */
class MulticastParallelTest extends GatewayTestSupport {

    @Test
    @DisplayName("Uma réplica lenta não atrasa a entrega a uma réplica rápida")
    void replicaLentaNaoAtrasaRapida() throws Exception {
        BarrelIndex fastIdx = new BarrelIndex();
        BarrelIndex slowIdx = new BarrelIndex();

        // Réplica rápida: responde imediatamente
        bindReceiver("fast", new MockBarrel(fastIdx, 0));
        // Réplica lenta: demora 2 segundos (timeout é 3s por omissão)
        bindReceiver("slow", new MockBarrel(slowIdx, 2000));

        try (ReliableMulticast multicast = new ReliableMulticast("localhost", registryPort, List.of("fast", "slow"), 1000)) {
            long start = System.currentTimeMillis();
            multicast.send(page(1));
            long duration = System.currentTimeMillis() - start;

            // Se fosse sequencial, demoraria pelo menos 2000ms + tempo da rápida.
            // Em paralelo, deve demorar aproximadamente o tempo da mais lenta (2000ms).
            // No entanto, o send() espera por todas. O que queremos validar é que
            // a rápida RECEBEU a página mesmo enquanto a lenta estava a processar.

            assertEquals(1, fastIdx.size(), "Réplica rápida deve ter recebido a página");
            assertEquals(1, slowIdx.size(), "Réplica lenta deve ter recebido a página");
            assertTrue(duration < 2500, "O envio total não deve ser muito superior ao tempo da réplica mais lenta (atual: " + duration + "ms)");
        }
    }

    @Test
    @DisplayName("O envio não bloqueia além do timeout se uma réplica for MUITO lenta")
    void sendNaoBloqueiaAlemDoTimeout() throws Exception {
        BarrelIndex fastIdx = new BarrelIndex();
        BarrelIndex slowIdx = new BarrelIndex();

        // Réplica rápida: responde imediatamente
        bindReceiver("fast", new MockBarrel(fastIdx, 0));
        // Réplica bloqueada: demora 10 segundos (superior ao timeout de 3s)
        bindReceiver("slow", new MockBarrel(slowIdx, 10000));

        // Forçamos um timeout curto para o teste ser rápido
        System.setProperty("multicast.deliver.timeout.ms", "1000");

        try (ReliableMulticast multicast = new ReliableMulticast("localhost", registryPort, List.of("fast", "slow"), 500)) {
            long start = System.currentTimeMillis();
            multicast.send(page(1));
            long duration = System.currentTimeMillis() - start;

            assertTrue(duration >= 1000 && duration < 2000,
                "O send() deve ter terminado por timeout por volta de 1000ms (atual: " + duration + "ms)");

            assertEquals(1, fastIdx.size(), "Réplica rápida deve ter recebido a página");
            assertEquals(0, slowIdx.size(), "Réplica lenta ainda não deve ter processado");
            assertEquals(1, multicast.pendingCount(), "A página deve estar pendente para a réplica lenta");
        } finally {
            System.clearProperty("multicast.deliver.timeout.ms");
        }
    }

    @Test
    @DisplayName("Réplica que falha (exceção) não impede entrega às outras")
    void falhaNumaNaoImpedeOutras() throws Exception {
        BarrelIndex fastIdx = new BarrelIndex();

        bindReceiver("fast", new MockBarrel(fastIdx, 0));
        // Réplica que lança exceção
        bindReceiver("broken", new BrokenBarrel());

        try (ReliableMulticast multicast = new ReliableMulticast("localhost", registryPort, List.of("fast", "broken"), 1000)) {
            multicast.send(page(1));

            assertEquals(1, fastIdx.size(), "Réplica rápida deve ter recebido a página");
            assertEquals(1, multicast.pendingCount(), "A página para a réplica broken deve estar pendente");
        }
    }

    private void bindReceiver(String id, Barrel barrel) throws Exception {
        track(barrel);
        registry.rebind(BarrelServer.NAME_PREFIX + id, barrel);
    }

    private static PageData page(int number) {
        return new PageData("https://test.com/" + number, "Title " + number, "Citation", List.of("word"), List.of());
    }

    /** Barrel que pode simular atrasos. */
    private static class MockBarrel extends UnicastRemoteObject implements Barrel {
        private final BarrelIndex index;
        private final long delayMs;

        MockBarrel(BarrelIndex index, long delayMs) throws RemoteException {
            this.index = index;
            this.delayMs = delayMs;
        }

        @Override
        public void deliver(PageData page) throws RemoteException {
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            index.addPage(page.url(), page.title(), page.citation(), page.words(), page.links());
        }

        @Override public List<PageData> snapshot() { return index.getAllPages(); }
        @Override public List<SearchResult> search(String[] terms) { return index.search(terms); }
        @Override public List<String> getIncomingLinks(String url) { return index.incomingLinks(url); }
        @Override public int getIndexSize() { return index.size(); }
        @Override public String getBarrelStats() { return "Mock"; }
        @Override public boolean ping() { return true; }
        @Override public BarrelSnapshot getSnapshot() { return BarrelSnapshot.fromIndex(index); }
        @Override public void applySnapshot(BarrelSnapshot snapshot) { index.importSnapshot(snapshot); }
    }

    /** Barrel que sempre falha. */
    private static class BrokenBarrel extends UnicastRemoteObject implements Barrel {
        BrokenBarrel() throws RemoteException {}
        @Override
        public void deliver(PageData page) throws RemoteException {
            throw new RemoteException("Simulated failure");
        }
        @Override public List<PageData> snapshot() { return List.of(); }
        @Override public List<SearchResult> search(String[] terms) { return List.of(); }
        @Override public List<String> getIncomingLinks(String url) { return List.of(); }
        @Override public int getIndexSize() { return 0; }
        @Override public String getBarrelStats() { return "Broken"; }
        @Override public boolean ping() { return false; }
        @Override public BarrelSnapshot getSnapshot() { return null; }
        @Override public void applySnapshot(BarrelSnapshot snapshot) {}
    }
}
