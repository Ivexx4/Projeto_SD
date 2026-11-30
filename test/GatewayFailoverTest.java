import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.rmi.RemoteException;
import pt.uc.sd.googol.barrel.BarrelServer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Testes de failover da Gateway: uma pesquisa continua a ser servida quando um
 * Barrel cai a meio do funcionamento, e sem nenhum Barrel é lançada uma
 * {@link RemoteException} clara para o cliente.
 */
class GatewayFailoverTest extends GatewayTestSupport {

    private static final String TERM = "resiliencia";

    private BarrelServer barrel1;
    private BarrelServer barrel2;

    @BeforeEach
    void startCluster() throws Exception {
        barrel1 = startBarrel("1", 12, TERM);
        barrel2 = startBarrel("2", 12, TERM);
        startGateway();
    }

    @Test
    @DisplayName("As pesquisas continuam a funcionar depois da queda do Barrel 1")
    void failoverTransparenteComBarrelCaido() throws Exception {
        assertEquals(12, gateway.search(TERM, 0).getTotalResults(),
                "A pesquisa inicial devolve 12 resultados");

        // Queda catastrófica do Barrel 1: deixa de estar registado e de responder.
        stopBarrel(barrel1);

        // Termos novos forçam chamadas reais; o round-robin acaba por tentar o Barrel
        // caído, removê-lo e reenviar o pedido ao Barrel 2.
        String[] novelTerms = {"computacao", "sistemas", "termo12", "termo11", "termo10"};
        boolean served = false;
        for (String term : novelTerms) {
            try {
                assertTrue(gateway.search(term, 0).getTotalResults() > 0,
                        "Pesquisa '" + term + "' devia ser servida após a queda");
            } catch (RemoteException e) {
                fail("O failover lançou exceção para '" + term + "'", e);
            }
            served = true;
            if (!gateway.getStats().getBarrelIndexSizes().containsKey(BarrelServer.NAME_PREFIX + "1")) {
                break;
            }
        }

        assertTrue(served, "Pelo menos uma pesquisa foi servida com o Barrel 1 caído");
        assertFalse(gateway.getStats().getBarrelIndexSizes().containsKey(BarrelServer.NAME_PREFIX + "1"),
                "O Barrel 1 caído deve ser removido das estatísticas");
        assertTrue(gateway.getStats().getBarrelIndexSizes().containsKey(BarrelServer.NAME_PREFIX + "2"),
                "O Barrel 2 deve manter-se ativo nas estatísticas");
    }

    @Test
    @DisplayName("Sem Barrels disponíveis é lançada uma RemoteException")
    void semBarrelsLancaRemoteException() throws Exception {
        stopBarrel(barrel1);
        stopBarrel(barrel2);

        assertThrows(RemoteException.class, () -> gateway.search("termo9", 0),
                "Sem Barrels, o cliente deve receber RemoteException");
    }
}

