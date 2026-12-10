import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.client.SearchPage;

import java.util.List;
import java.rmi.registry.Registry;
import java.rmi.ServerException;
import java.rmi.RemoteException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Teste do registo remoto de Barrels via Gateway.registerBarrel.
 * Simula o cenário em que o Barrel está numa máquina diferente da Gateway,
 * chamando registerBarrel/unregisterBarrel no mesmo JVM mas pelo caminho remoto.
 */
class BarrelRemoteRegistrationTest extends GatewayTestSupport {

    private static final String TERM = "remotereg";
    private static final int PAGES = 10;

    @BeforeEach
    void setup() throws Exception {
        System.setProperty("googol.config", "googol.properties");
        System.setProperty("barrel.registration.token", "test-only-secret");
    }

    @AfterEach
    void clearTestToken() {
        System.clearProperty("barrel.registration.token");
    }

    @Test
    @DisplayName("Registo remoto de Barrel via Gateway.registerBarrel funciona")
    void registoRemotoViaGateway() throws Exception {
        // 1. Iniciar a Gateway (sem Barrels iniciais)
        startGateway();

        // 2. Criar BarrelServer (simula Barrel em outra máquina)
        BarrelServer barrel = new BarrelServer("3");
        // Povoar com dados de teste
        barrel.getIndex().populateSampleData(PAGES, TERM);

        // 3. Obter stub da Gateway do registry
        GatewayService gateway = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);

        // 4. Registar o Barrel remotamente via Gateway.registerBarrel
        String token = "test-only-secret";
        gateway.registerBarrel("3", barrel, token);

        // 5. Verificar que a Gateway descobriu o Barrel
        await(() -> {
            try {
                return gateway.getStats().getBarrelIndexSizes().containsKey("Barrel_3");
            } catch (Exception e) {
                return false;
            }
        }, 3000L);

        // 6. Fazer uma pesquisa chegar ao Barrel recém-registado
        SearchPage page = gateway.search(TERM, 0);

        // O Barrel 3 tem 10 páginas, os outros (1,2) não existem neste teste
        assertEquals(PAGES, page.getTotalResults(),
                "A pesquisa deve encontrar as " + PAGES + " páginas do Barrel registado remotamente");

        // 7. Desregistar o Barrel via Gateway.unregisterBarrel
        gateway.unregisterBarrel("3", token);

        // 8. Verificar que o Barrel foi removido do estado interno da Gateway
        await(() -> {
            try {
                return !gateway.getStats().getBarrelIndexSizes().containsKey("Barrel_3");
            } catch (Exception e) {
                return false;
            }
        }, 3000L);

        // 9. O Barrel foi removido do Registry e da lista ativa da Gateway.
        // A cache LRU pode ainda conter resultados antigos do termo, mas o Barrel
        // já não participa em novas pesquisas (com novos termos ou após expiração da cache).
    }

    @Test
    @DisplayName("Registo remoto falha com token inválido")
    void registoRemotoTokenInvalido() throws Exception {
        startGateway();

        BarrelServer barrel = new BarrelServer("4");
        GatewayService gateway = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);

        try {
            gateway.registerBarrel("4", barrel, "token-errado");
            fail("Deveria ter lançado AccessException com token inválido");
        } catch (ServerException e) {
            // RMI envolve AccessException em ServerException
            assertTrue(e.getCause() instanceof java.rmi.AccessException);
            java.rmi.AccessException ae = (java.rmi.AccessException) e.getCause();
            assertTrue(ae.getMessage().contains("token inválido") || ae.getMessage().contains("recusado"));
        } catch (java.rmi.AccessException e) {
            // Esperado (caso não seja envolvido)
            assertTrue(e.getMessage().contains("token inválido") || e.getMessage().contains("recusado"));
        }
    }

    @Test
    @DisplayName("Registo remoto falha com ID não autorizado (fora de barrel.replicas)")
    void registoRemotoIdNaoAutorizado() throws Exception {
        startGateway();

        BarrelServer barrel = new BarrelServer("99");
        GatewayService gateway = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);
        String token = "test-only-secret";

        try {
            gateway.registerBarrel("99", barrel, token);
            fail("Deveria ter lançado AccessException com ID não autorizado");
        } catch (ServerException e) {
            // RMI envolve AccessException em ServerException
            assertTrue(e.getCause() instanceof java.rmi.AccessException);
            java.rmi.AccessException ae = (java.rmi.AccessException) e.getCause();
            assertTrue(ae.getMessage().contains("não está listado") || ae.getMessage().contains("inválido"));
        } catch (java.rmi.AccessException e) {
            // Esperado (caso não seja envolvido)
            assertTrue(e.getMessage().contains("não está listado") || e.getMessage().contains("inválido"));
        }
    }
}