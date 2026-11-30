import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.concurrent.atomic.AtomicInteger;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.gateway.GatewayServer;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes das estatísticas globais e dos callbacks RMI ({@link StatsListener}):
 * conteúdo do snapshot, envio inicial no registo, notificação apenas quando o
 * estado muda e ausência de notificações periódicas sem alterações.
 */
class GatewayStatsTest extends GatewayTestSupport {

    private static final String TERM = "resiliencia";

    /**
     * Listener remoto que apenas conta as notificações recebidas.
     */
    private static final class CountingListener extends UnicastRemoteObject implements StatsListener {
        private final AtomicInteger calls = new AtomicInteger();

        CountingListener() throws RemoteException {
            super();
        }

        @Override
        public void onStatsChanged(SystemStats stats) {
            calls.incrementAndGet();
        }

        int calls() {
            return calls.get();
        }
    }

    @BeforeEach
    void startCluster() throws Exception {
        startBarrel("1", 12, TERM);
        startBarrel("2", 12, TERM);
        startGateway();
    }

    @Test
    @DisplayName("O snapshot lista os Barrels ativos e o tamanho dos seus índices")
    void estatisticasListamBarrels() throws Exception {
        SystemStats stats = gateway.getStats();

        assertEquals(2, stats.getBarrelIndexSizes().size(), "Devem ser listados os 2 Barrels");
        assertEquals(12, stats.getBarrelIndexSizes().get(BarrelServer.NAME_PREFIX + "1"),
                "O índice do Barrel 1 tem 12 páginas");
    }

    @Test
    @DisplayName("O registo de um listener envia imediatamente o estado atual")
    void registoEnviaEstadoInicial() throws Exception {
        CountingListener listener = track(new CountingListener());

        gateway.registerStatsListener(listener);

        assertTrue(listener.calls() >= 1, "O listener deve receber o snapshot inicial");
    }

    @Test
    @DisplayName("Uma pesquisa gera notificação de alteração das estatísticas")
    void pesquisaNotificaAlteracao() throws Exception {
        CountingListener listener = track(new CountingListener());
        gateway.registerStatsListener(listener);
        int before = listener.calls();

        gateway.search("computacao", 0);

        assertTrue(await(() -> listener.calls() > before, 3_000),
                "O callback deve ser invocado após a pesquisa");
    }

    @Test
    @DisplayName("Sem alterações, o monitor não envia notificações periódicas")
    void semAlteracoesNaoHaNotificacoesPeriodicas() throws Exception {
        CountingListener listener = track(new CountingListener());
        gateway.registerStatsListener(listener);

        Thread.sleep(500); // deixa chegar notificações coalescidas pendentes
        int settled = listener.calls();

        gateway.getStats();
        gateway.getStats();
        Thread.sleep(2_500); // cobre pelo menos um ciclo do monitor (2 s)

        assertEquals(settled, listener.calls(),
                "Consultar estatísticas não deve gerar callbacks sem alterações reais");
    }

    @Test
    @DisplayName("O snapshot contém o top de pesquisas e o tempo médio por Barrel")
    void topPesquisasETemposMedios() throws Exception {
        gateway.search("computacao", 0);

        SystemStats stats = gateway.getStats();

        assertTrue(stats.getTopQueries().containsKey("computacao"),
                "O top de pesquisas deve conter o termo pesquisado");
        assertEquals(2, stats.getAvgResponseDeciseconds().size(),
                "O tempo médio é discriminado pelos 2 Barrels");
    }
}

