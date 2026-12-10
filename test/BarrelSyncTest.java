import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.downloader.PageData;

import java.nio.file.Path;
import java.rmi.server.UnicastRemoteObject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.barrel.BarrelServer;

/**
 * Testes da sincronização automática de um novo Barrel.
 * <p>
 * Cobrem o ponto da checklist «Novo barrel sincroniza-se com os existentes»
 * e a recuperação de estado de um Barrel que arranca vazio depois de uma avaria.
 * O cenário usa o mesmo RMI Registry isolado dos restantes testes: o Barrel existente
 * recebe dados sintéticos e o novo Barrel troca páginas nos dois sentidos via
 * {@link BarrelServer#syncWithExistingBarrels(java.rmi.registry.Registry)}.
 */
class BarrelSyncTest extends GatewayTestSupport {

    private static final String TERM = "pesquisa";

    @Test
    @DisplayName("Um novo Barrel copia todo o índice da réplica já existente")
    void novoBarrelSincronizaIndiceComExistente() throws Exception {
        BarrelServer origem = startBarrel("1", 25, TERM);
        BarrelServer novo = startBarrel("2", 0, "irrelevante");

        assertTrue(novo.syncWithExistingBarrels(registry),
                "O novo Barrel deve sincronizar a partir da réplica 1");

        assertEquals(origem.getIndex().size(), novo.getIndex().size(),
                "As duas réplicas devem ter o mesmo número de páginas");
        assertEquals(25, novo.getIndex().size(), "Devem ser copiadas as 25 páginas sintéticas");
        assertEquals(origem.getIndex().search(new String[]{TERM}),
                novo.getIndex().search(new String[]{TERM}),
                "A pesquisa nas duas réplicas deve devolver exatamente os mesmos resultados");
        assertEquals(24, novo.getIndex().incomingLinks("https://exemplo.sd/pagina001").size(),
                "O grafo de in-links também deve ser copiado");
    }

    @Test
    @DisplayName("Um Barrel que reinicia após avaria recupera o estado da outra réplica")
    void barrelReiniciadoRecuperaEstado() throws Exception {
        startBarrel("1", 12, TERM);
        BarrelServer vitima = startBarrel("2", 12, TERM);

        // Simula uma avaria: o Barrel 2 desaparece do Registry e o objeto remoto é desexportado.
        stopBarrel(vitima);

        // O processo do Barrel 2 arranca de novo, com o índice vazio.
        BarrelServer reiniciado = startBarrel("2", 0, "irrelevante");
        assertEquals(0, reiniciado.getIndex().size(), "O Barrel reiniciado começa vazio");

        assertTrue(reiniciado.syncWithExistingBarrels(registry),
                "O Barrel reiniciado deve recuperar o estado da réplica 1");
        assertEquals(12, reiniciado.getIndex().size(),
                "O índice recuperado deve ter as 12 páginas da réplica sobrevivente");
        assertEquals(11, reiniciado.getIndex().incomingLinks("https://exemplo.sd/pagina001").size(),
                "As ligações de entrada também são recuperadas");
    }

    @Test
    @DisplayName("Sem outra réplica com conteúdo a sincronização não altera o Barrel")
    void semReplicaDeOrigemNaoSincroniza() throws Exception {
        BarrelServer unico = startBarrel("1", 0, "irrelevante");

        assertFalse(unico.syncWithExistingBarrels(registry),
                "Sem outra réplica não há nada para sincronizar");
        assertEquals(0, unico.getIndex().size(), "O índice continua vazio");
    }

    @Test
    @DisplayName("A sincronização funde o índice local com o remoto (merge)")
    void fundeIndiceLocalComRemoto() throws Exception {
        BarrelServer origem = startBarrel("1", 10, TERM); // 10 páginas
        BarrelServer local = startBarrel("2", 0, "outro");
        for (int i = 1; i <= 3; i++) {
            local.deliver(new PageData(
                    String.format("https://local.exemplo.sd/pagina%03d", i),
                    "Página local " + i,
                    "Conteúdo local",
                    java.util.List.of("outro"),
                    java.util.List.of()));
        }

        assertTrue(local.syncWithExistingBarrels(registry),
                "O Barrel deve sincronizar em ambos os sentidos mesmo já tendo páginas");
        assertEquals(13, local.getIndexSize(),
                "O conteúdo local e remoto devem ser fundidos");
        assertEquals(13, origem.getIndexSize(),
                "As páginas locais também devem ser enviadas à réplica existente");
        assertEquals(local.getIndex().search(new String[]{"outro"}),
                origem.getIndex().search(new String[]{"outro"}),
                "A réplica existente deve receber as páginas locais");
    }

    @Test
    @DisplayName("Páginas entregues durante o arranque (antes do registo) não são perdidas")
    void deliverDuranteArranqueNaoSePerde(@TempDir Path tempDir) throws Exception {
        String originalDataDir = System.getProperty("barrel.data.dir");
        String originalPersistInterval = System.getProperty("barrel.persist.interval.ms");
        System.setProperty("barrel.data.dir", tempDir.toString());
        System.setProperty("barrel.persist.interval.ms", "0");

        BarrelServer barrel2 = new BarrelServer("2");
        try {
            // Barrel 1 já existe
            BarrelServer origem = startBarrel("1", 5, TERM);

            // Barrel 2 arranca, mas ainda não chamamos o sync/register
            barrel2.start();

            // Simulamos entrega RMI direta antes de ele estar no Registry
            pt.uc.sd.googol.downloader.PageData p = new pt.uc.sd.googol.downloader.PageData(
                    "https://new.com", "New", "Desc", java.util.List.of("new"), java.util.List.of());
            barrel2.deliver(p);

            // Agora sincroniza com o 1
            barrel2.syncWithExistingBarrels(registry);

            assertEquals(6, barrel2.getIndexSize(), "Deve ter as páginas sincronizadas + a recebida via deliver");
            assertEquals(6, origem.getIndexSize(),
                    "A página local também deve ser enviada à réplica existente");
            assertTrue(barrel2.getIndex().search(new String[]{"new"}).size() > 0);
        } finally {
            try {
                barrel2.stop();
            } finally {
                try {
                    UnicastRemoteObject.unexportObject(barrel2, true);
                } finally {
                    restoreSystemProperty("barrel.data.dir", originalDataDir);
                    restoreSystemProperty("barrel.persist.interval.ms", originalPersistInterval);
                }
            }
        }
    }

    @Test
    @DisplayName("A Gateway pesquisa no Barrel sincronizado sem distinguir réplicas")
    void gatewayPesquisaNoBarrelSincronizado() throws Exception {
        startBarrel("1", 25, TERM);
        BarrelServer novo = startBarrel("2", 0, "irrelevante");
        assertTrue(novo.syncWithExistingBarrels(registry), "A réplica 2 deve ficar sincronizada");

        startGateway();

        SearchPage page = gateway.search(TERM, 0);
        assertEquals(25, page.getTotalResults(),
                "A Gateway deve obter os 25 resultados a partir de qualquer uma das réplicas");
        assertEquals(10, page.getResults().size(),
                "A paginação de 10 em 10 mantém-se no Barrel sincronizado");
    }

    /** Garante que o método de sincronização também aceita um Registry nulo sem falhar. */
    @Test
    @DisplayName("Um Registry nulo é tratado como ausência de réplicas")
    void registryNuloNaoFalha() throws Exception {
        BarrelServer barrel = startBarrel("1", 2, TERM);
        assertFalse(barrel.syncWithExistingBarrels(null),
                "Sem Registry não há sincronização possível");
        assertEquals(2, barrel.getIndex().size(), "O índice local permanece intacto");
    }

    private static void restoreSystemProperty(String name, String value) {
        if (value == null) System.clearProperty(name);
        else System.setProperty(name, value);
    }
}


