import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.barrel.BarrelServer;

import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.BarrelSnapshot;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.gateway.GatewayServer;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes de balanceamento de carga e recuperação da Gateway.
 * <p>
 * Cobrem os pontos da checklist «Balanceamento da carga nas pesquisas sobre os
 * barrels», «Serviço correto se funcionar pelo menos um barrel e a
 * gateway» e «A gateway recupera de quaisquer avarias internas». São usados Barrels
 * de teste que contam as pesquisas recebidas, o que torna o round-robin observável.
 * </p>
 */
class GatewayLoadBalancingTest extends GatewayTestSupport {

    @Test
    @DisplayName("O round-robin distribui as pesquisas igualmente pelos Barrels")
    void roundRobinDistribuiPesquisas() throws Exception {
        CountingBarrel barrel1 = registerCountingBarrel("1", 10);
        CountingBarrel barrel2 = registerCountingBarrel("2", 20);
        startGateway();

        for (int i = 0; i < 8; i++) {
            gateway.search("termo" + i, 0);
        }

        assertEquals(4, barrel1.searches.get(), "O Barrel 1 deve receber metade das 8 pesquisas");
        assertEquals(4, barrel2.searches.get(), "O Barrel 2 deve receber a outra metade");
        assertEquals(10, gateway.getStats().getBarrelIndexSizes()
                .get(BarrelServer.NAME_PREFIX + "1"), "O tamanho do índice é reportado");
        assertEquals(20, gateway.getStats().getBarrelIndexSizes()
                .get(BarrelServer.NAME_PREFIX + "2"), "O tamanho do índice é reportado");
    }

    @Test
    @DisplayName("Com um único Barrel e a Gateway o serviço continua correto")
    void continuaAServirComUmSoBarrel() throws Exception {
        CountingBarrel barrel1 = registerCountingBarrel("1", 5);
        startGateway();

        for (int i = 0; i < 5; i++) {
            assertEquals(0, gateway.search("so-um-" + i, 0).getTotalResults(),
                    "A pesquisa é servida sem exceções pelo único Barrel");
        }

        assertEquals(5, barrel1.searches.get(), "Todas as pesquisas foram para o único Barrel ativo");
        assertEquals(1, gateway.getStats().getBarrelIndexSizes().size(),
                "As estatísticas listam apenas o Barrel disponível");
    }

    @Test
    @DisplayName("A Gateway reinicia sobre o mesmo Registry e continua a servir os clientes")
    void gatewayReiniciaEServeNovosPedidos() throws Exception {
        CountingBarrel barrel1 = registerCountingBarrel("1", 3);
        CountingBarrel barrel2 = registerCountingBarrel("2", 3);
        startGateway();
        gateway.search("antes-do-reinicio", 0);

        restartGateway();

        // O cliente volta a obter o stub pelo nome, tal como o GoogolClient faz.
        GatewayService client = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);
        assertEquals(0, client.search("depois-do-reinicio", 0).getTotalResults(),
                "A nova instância da Gateway deve responder normalmente");
        assertTrue(barrel1.searches.get() + barrel2.searches.get() >= 2,
                "As pesquisas antes e depois do reinício chegaram aos Barrels");
    }

    @Test
    @DisplayName("Um listener inalcançável é removido sem afetar as pesquisas seguintes")
    void listenerInalcancavelNaoAfetaPesquisas() throws Exception {
        registerCountingBarrel("1", 1);
        registerCountingBarrel("2", 1);
        startGateway();

        FlakyListener listener = track(new FlakyListener());
        gateway.registerStatsListener(listener);

        // A primeira alteração provoca um callback que falha (cliente inalcançável simulado).
        gateway.search("falha-callback", 0);
        Thread.sleep(500);

        // A Gateway tem de continuar a responder normalmente depois de remover o listener.
        assertEquals(0, gateway.search("depois-da-falha", 0).getTotalResults(),
                "A falha de um callback não pode propagar-se ao cliente");
        assertTrue(listener.calls.get() >= 2, "O callback chegou a ser invocado");
        assertTrue(gateway.getStats().getTopQueries().containsKey("depois da falha"),
                "As estatísticas continuam disponíveis e atualizadas");
    }

    private CountingBarrel registerCountingBarrel(String id, int size) throws Exception {
        CountingBarrel barrel = track(new CountingBarrel(size));
        registry.rebind(BarrelServer.NAME_PREFIX + id, barrel);
        return barrel;
    }

    /** Barrel mínimo que conta as pesquisas recebidas. Implementa a interface Barrel unificada. */
    private static final class CountingBarrel extends UnicastRemoteObject implements Barrel {
        private final int size;
        private final AtomicInteger searches = new AtomicInteger();

        CountingBarrel(int size) throws RemoteException {
            super();
            this.size = size;
        }

        @Override
        public List<SearchResult> search(String[] terms) {
            searches.incrementAndGet();
            return List.of();
        }

        @Override
        public List<String> getIncomingLinks(String url) {
            return List.of();
        }

        @Override
        public int getIndexSize() {
            return size;
        }

        @Override
        public String getBarrelStats() {
            return "Barrel de teste com " + size + " páginas";
        }

        @Override
        public boolean ping() {
            return true;
        }

        @Override
        public BarrelSnapshot getSnapshot() {
            return new BarrelSnapshot();
        }

        @Override
        public void applySnapshot(BarrelSnapshot snapshot) {
            // Não usado nestes testes.
        }

        @Override
        public void deliver(PageData page) {
            // Não usado nestes testes.
        }

        @Override
        public List<PageData> snapshot() {
            return List.of();
        }
    }

    /** Listener que responde ao registo inicial e falha nas notificações seguintes. */
    private static final class FlakyListener extends UnicastRemoteObject implements StatsListener {
        private final AtomicInteger calls = new AtomicInteger();

        FlakyListener() throws RemoteException {
            super();
        }

        @Override
        public void onStatsChanged(SystemStats stats) throws RemoteException {
            if (calls.incrementAndGet() > 1) {
                throw new RemoteException("cliente inalcançável (simulado)");
            }
        }
    }
}

