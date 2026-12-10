import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.List;

import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.downloader.PageData;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes para a persistência do BarrelIndex:
 * - Gravação e leitura de snapshot
 * - Reinício com estado persistido
 * - Ficheiro corrompido
 * - Não reescrever quando não há alterações
 */
class BarrelPersistenceTest {

    private Registry registry;
    private Path tempDir;
    private String originalDataDir;
    private String originalPersistInterval;

    @BeforeEach
    void setUp(@TempDir Path tempDir) throws Exception {
        this.tempDir = tempDir;
        // Guardar configuração original
        originalDataDir = System.getProperty("barrel.data.dir");
        originalPersistInterval = System.getProperty("barrel.persist.interval.ms");
        // Configurar diretório temporário e desativar persistência periódica
        System.setProperty("barrel.data.dir", tempDir.toString());
        System.setProperty("barrel.persist.interval.ms", "0");
        registry = LocateRegistry.createRegistry(0);
    }

    @AfterEach
    void tearDown() throws Exception {
        // Restaurar configuração
        if (originalDataDir != null) System.setProperty("barrel.data.dir", originalDataDir);
        else System.clearProperty("barrel.data.dir");
        if (originalPersistInterval != null) System.setProperty("barrel.persist.interval.ms", originalPersistInterval);
        else System.clearProperty("barrel.persist.interval.ms");
        if (registry != null) {
            try { java.rmi.server.UnicastRemoteObject.unexportObject(registry, true); } catch (Exception ignored) {}
        }
    }

    private BarrelServer startBarrel(String id, Registry registry) throws Exception {
        BarrelServer server = new BarrelServer(id);
        server.start();
        registry.rebind(BarrelServer.NAME_PREFIX + id, server);
        return server;
    }

    private void stopBarrel(BarrelServer server, String id, Registry registry) throws Exception {
        server.stop();
        try { registry.unbind(BarrelServer.NAME_PREFIX + id); } catch (Exception ignored) {}
        try { java.rmi.server.UnicastRemoteObject.unexportObject(server, true); } catch (Exception ignored) {}
    }

    @Test
    @DisplayName("Persistência: gravar snapshot e recarregar após reinício")
    void testPersistAndReload() throws Exception {
        // 1. Arrancar Barrel e indexar algumas páginas
        BarrelServer server1 = startBarrel("1", registry);
        Barrel barrel1 = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "1");

        // Adicionar páginas via deliver
        PageData p1 = new PageData("https://exemplo.pt/p1", "Página 1", "Citação 1",
                List.of("googol", "teste"), List.of("https://exemplo.pt/p2"));
        PageData p2 = new PageData("https://exemplo.pt/p2", "Página 2", "Citação 2",
                List.of("googol", "outro"), List.of());
        barrel1.deliver(p1);
        barrel1.deliver(p2);

        assertEquals(2, barrel1.getIndexSize());

        // Verificar pesquisa antes de parar
        List<SearchResult> before = barrel1.search(new String[]{"googol"});
        assertEquals(2, before.size());

        // Verificar in-links
        List<String> inlinks = barrel1.getIncomingLinks("https://exemplo.pt/p2");
        assertEquals(1, inlinks.size());
        assertEquals("https://exemplo.pt/p1", inlinks.get(0));

        // 2. Parar o Barrel (trigger stop -> grava snapshot)
        stopBarrel(server1, "1", registry);

        // Verificar que o ficheiro foi criado
        Path dataFile = tempDir.resolve("barrel_1.dat");
        assertTrue(Files.exists(dataFile), "Ficheiro de persistência deve existir após stop");

        // 3. Arrancar novo Barrel com o mesmo ID (deve carregar o snapshot)
        BarrelServer server2 = startBarrel("1", registry);
        Barrel barrel2 = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "1");

        // 4. Verificar que o estado foi restaurado
        assertEquals(2, barrel2.getIndexSize(), "Índice deve ter 2 páginas após reload");

        List<SearchResult> after = barrel2.search(new String[]{"googol"});
        assertEquals(2, after.size(), "Pesquisa deve devolver 2 resultados após reload");

        List<String> inlinksAfter = barrel2.getIncomingLinks("https://exemplo.pt/p2");
        assertEquals(1, inlinksAfter.size(), "In-links devem ser preservados");
        assertEquals("https://exemplo.pt/p1", inlinksAfter.get(0));

        stopBarrel(server2, "1", registry);
    }

    @Test
    @DisplayName("Persistência: ficheiro corrompido não impede arranque")
    void testCorruptedFile() throws Exception {
        // Criar ficheiro corrompido
        Path dataFile = tempDir.resolve("barrel_2.dat");
        Files.writeString(dataFile, "isto não é um objeto serializado válido");

        // Arrancar Barrel - deve avisar mas iniciar vazio
        BarrelServer server = startBarrel("2", registry);
        Barrel barrel = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "2");

        // Deve iniciar vazio (sem falhar)
        assertEquals(0, barrel.getIndexSize(), "Barrel deve iniciar vazio com ficheiro corrompido");

        stopBarrel(server, "2", registry);
    }

    @Test
    @DisplayName("Persistência: ficheiro vazio não impede arranque")
    void testEmptyFile() throws Exception {
        // Criar ficheiro vazio
        Path dataFile = tempDir.resolve("barrel_3.dat");
        Files.createFile(dataFile);

        BarrelServer server = startBarrel("3", registry);
        Barrel barrel = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "3");

        assertEquals(0, barrel.getIndexSize(), "Barrel deve iniciar vazio com ficheiro vazio");

        stopBarrel(server, "3", registry);
    }

    @Test
    @DisplayName("Persistência: não reescrever ficheiro se índice inalterado")
    void testNoRewriteWhenUnchanged() throws Exception {
        BarrelServer server = startBarrel("4", registry);
        Barrel barrel = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "4");

        // Adicionar uma página
        PageData p = new PageData("https://exemplo.pt/p1", "Página 1", "Citação",
                List.of("googol"), List.of());
        barrel.deliver(p);
        assertEquals(1, barrel.getIndexSize());

        // Parar para gravar snapshot inicial
        stopBarrel(server, "4", registry);

        Path dataFile = tempDir.resolve("barrel_4.dat");
        assertTrue(Files.exists(dataFile));
        long mtime1 = Files.getLastModifiedTime(dataFile).toMillis();

        // Esperar um pouco
        Thread.sleep(150);

        // Arrancar novamente, não adicionar nada, parar
        BarrelServer server2 = startBarrel("4", registry);
        assertEquals(1, server2.getIndexSize());
        stopBarrel(server2, "4", registry);

        // Verificar que o mtime não mudou significativamente
        long mtime2 = Files.getLastModifiedTime(dataFile).toMillis();
        long diff = Math.abs(mtime2 - mtime1);
        assertTrue(diff < 100, "Ficheiro não deve ser reescrito se índice inalterado (diff=" + diff + "ms)");
    }

    @Test
    @DisplayName("Persistência: snapshot periódico só grava se houver alterações")
    void testPeriodicPersistOnlyOnChange() throws Exception {
        // Configurar intervalo curto para teste
        System.setProperty("barrel.persist.interval.ms", "200");

        BarrelServer server = startBarrel("5", registry);
        Barrel barrel = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "5");

        // Adicionar página
        PageData p = new PageData("https://exemplo.pt/p1", "Página 1", "Citação",
                List.of("googol"), List.of());
        barrel.deliver(p);
        assertEquals(1, barrel.getIndexSize());

        // Esperar 2 intervalos - deve gravar uma vez
        Thread.sleep(500);

        Path dataFile = tempDir.resolve("barrel_5.dat");
        assertTrue(Files.exists(dataFile), "Ficheiro deve ser gravado periodicamente");
        long mtime1 = Files.getLastModifiedTime(dataFile).toMillis();

        // Esperar mais 2 intervalos SEM alterações - não deve reescrever
        Thread.sleep(500);

        long mtime2 = Files.getLastModifiedTime(dataFile).toMillis();
        long diff = Math.abs(mtime2 - mtime1);
        assertTrue(diff < 150, "Persistência periódica não deve reescrever sem alterações (diff=" + diff + "ms)");

        // Adicionar nova página - deve gravar no próximo tick
        PageData p2 = new PageData("https://exemplo.pt/p2", "Página 2", "Citação",
                List.of("googol"), List.of());
        barrel.deliver(p2);
        Thread.sleep(500);

        long mtime3 = Files.getLastModifiedTime(dataFile).toMillis();
        assertTrue(mtime3 > mtime2 + 100, "Persistência periódica deve gravar após alteração");

        stopBarrel(server, "5", registry);
    }

    @Test
    @DisplayName("Persistência: sincronização troca dados nos dois sentidos")
    void testSyncMergesWithLocalData() throws Exception {
        // Barrel 1 com dados
        BarrelServer server1 = startBarrel("6", registry);
        PageData p1 = new PageData("https://exemplo.pt/p1", "Página 1", "Citação",
                List.of("googol"), List.of());
        server1.deliver(p1);

        // Barrel 2 arranca COM dados locais diferentes
        BarrelServer server2 = new BarrelServer("7");
        server2.start();
        PageData p2 = new PageData("https://exemplo.pt/p2", "Página 2", "Citação",
                List.of("googol"), List.of());
        server2.deliver(p2);

        // Sincroniza dos dois sentidos com o Barrel 1
        assertTrue(server2.syncWithExistingBarrels(registry));
        assertEquals(2, server2.getIndexSize(), "Barrel 2 deve ter a sua página + a sincronizada");
        assertEquals(2, server1.getIndexSize(), "Barrel 1 também deve receber a página local do Barrel 2");

        stopBarrel(server2, "7", registry);
        stopBarrel(server1, "6", registry);
    }

    @Test
    @DisplayName("Persistência: reindexar uma página provoca nova gravação (modCount)")
    void testReindexCausesSave() throws Exception {
        BarrelServer server = startBarrel("10", registry);
        Path dataFile = tempDir.resolve("barrel_10.dat");

        // 1. Adicionar página
        PageData p = new PageData("https://exemplo.pt/p1", "Título 1", "Citação",
                List.of("palavra"), List.of());
        server.deliver(p);
        server.stop(); // força gravação
        assertTrue(Files.exists(dataFile));
        long mtime1 = Files.getLastModifiedTime(dataFile).toMillis();

        Thread.sleep(150);

        // 2. Reiniciar e atualizar a mesma página (mesmo URL, conteúdo diferente)
        BarrelServer server2 = startBarrel("10", registry);
        assertEquals(1, server2.getIndexSize());
        PageData p_updated = new PageData("https://exemplo.pt/p1", "Título Alterado", "Citação",
                List.of("palavra"), List.of());
        server2.deliver(p_updated);
        assertEquals(1, server2.getIndexSize(), "Número de páginas mantém-se");

        server2.stop(); // Deve gravar porque modCount aumentou
        long mtime2 = Files.getLastModifiedTime(dataFile).toMillis();
        assertTrue(mtime2 > mtime1 + 100, "Deve ter gravado o ficheiro após atualização da página (mtime1=" + mtime1 + ", mtime2=" + mtime2 + ")");

        stopBarrel(server2, "10", registry);
    }
}