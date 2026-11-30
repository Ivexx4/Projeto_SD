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
    @DisplayName("Persistência: sincronização só ocorre se índice vazio ao arrancar")
    void testSyncOnlyWhenEmpty() throws Exception {
        // Barrel 1 com dados
        BarrelServer server1 = startBarrel("6", registry);
        Barrel barrel1 = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + "6");
        PageData p = new PageData("https://exemplo.pt/p1", "Página 1", "Citação",
                List.of("googol"), List.of());
        barrel1.deliver(p);
        // Não paramos o server1, deixamos ele no registry para o server2 sincronizar

        // Barrel 2 arranca, sincroniza do Barrel 1 (porque está vazio)
        BarrelServer server2 = new BarrelServer("7");
        server2.start(); // carrega vazio
        registry.rebind(BarrelServer.NAME_PREFIX + "7", server2);

        server2.syncFromExistingBarrel(registry);
        assertEquals(1, server2.getIndexSize(), "Barrel 2 deve sincronizar do Barrel 1");

        stopBarrel(server2, "7", registry);

        // Barrel 3 arranca COM dados persistidos (não deve sincronizar)
        // Primeiro, criar Barrel 8 com dados e parar
        BarrelServer server8a = startBarrel("8", registry);
        PageData p3 = new PageData("https://exemplo.pt/p3", "Página 3", "Citação 3",
                List.of("googol"), List.of());
        server8a.deliver(p3);
        stopBarrel(server8a, "8", registry);

        // Agora arrancar Barrel 8 novamente - tem dados persistidos, não deve sincronizar
        // (o Barrel 6 ainda está no registry com 1 página, Barrel 8 tem 1 página diferente)
        BarrelServer server8b = startBarrel("8", registry);

        // Tentar sincronizar - não deve fazer nada porque index.size() > 0
        server8b.syncFromExistingBarrel(registry);

        assertEquals(1, server8b.getIndexSize(), "Barrel 8 deve manter dados persistidos, não sincronizar");
        List<SearchResult> results = server8b.search(new String[]{"googol"});
        assertEquals(1, results.size());
        assertEquals("https://exemplo.pt/p3", results.get(0).getUrl(), "Deve ser a página 3, não a 1");

        stopBarrel(server8b, "8", registry);
        stopBarrel(server1, "6", registry);
    }
}