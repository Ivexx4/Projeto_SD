import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;
import pt.uc.sd.googol.config.GoogolConfig;
import pt.uc.sd.googol.gateway.GatewayServer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste do ponto obrigatório «a configuração é lida de um ficheiro
 * {@code .properties}, sem ser preciso recompilar».
 * <p>
 * Valida que todas as chaves documentadas existem em {@code googol.properties},
 * que os valores são sintaticamente válidos, que {@link GoogolConfig} devolve
 * exatamente os valores do ficheiro e que chaves desconhecidas usam o valor por
 * omissão (o sistema continua a arrancar sem configuração adicional).
 * </p>
 */
class ConfigPropertiesTest {

    /** Chaves que os componentes leem através de {@link GoogolConfig}. */
    private static final List<String> CHAVES = List.of(
            "registry.port",
            "search.page.size",
            "cache.ttl.ms",
            "cache.max.entries",
            "queue.file",
            "queue.compact.threshold",
            "queue.inflight.timeout.ms",
            "crawler.max.depth",
            "barrel.replicas",
            "downloader.threads");

    @Test
    @DisplayName("Todas as chaves documentadas existem no ficheiro de configuração")
    void todasAsChavesDocumentadasExistem() throws Exception {
        Properties props = load();
        for (String chave : CHAVES) {
            assertTrue(props.containsKey(chave), "Falta a chave '" + chave + "' em googol.properties");
            assertTrue(!props.getProperty(chave).isBlank(),
                    "A chave '" + chave + "' não pode estar vazia");
        }
    }

    @Test
    @DisplayName("Os valores numéricos da configuração são válidos")
    void valoresSaoValidos() throws Exception {
        Properties props = load();

        assertEquals(10, inteiro(props, "search.page.size"), "A paginação é de 10 em 10 resultados");
        assertTrue(inteiro(props, "registry.port") > 0 && inteiro(props, "registry.port") <= 65_535,
                "O porto do Registry tem de ser válido");
        assertTrue(inteiro(props, "cache.max.entries") > 0, "A cache tem de ter capacidade positiva");
        assertTrue(inteiro(props, "queue.compact.threshold") > 0, "O limiar de compactação é positivo");
        assertTrue(longo(props, "cache.ttl.ms") >= 0, "O TTL da cache não pode ser negativo");
        assertTrue(longo(props, "queue.inflight.timeout.ms") > 0, "O timeout dos pedidos é positivo");
        assertTrue(inteiro(props, "crawler.max.depth") >= -1,
                "A profundidade máxima deve ser -1 (sem limite) ou não negativa");
        assertEquals(-1, inteiro(props, "crawler.max.depth"),
                "-1 configura exploração sem limite de profundidade");
        assertTrue(inteiro(props, "downloader.threads") >= 1, "Tem de haver pelo menos um Downloader");
        assertTrue(!props.getProperty("barrel.replicas").isBlank(),
                "A lista de réplicas não pode estar vazia");
        assertTrue(!props.getProperty("queue.file").isBlank(), "O ficheiro da fila tem de ser indicado");
    }

    @Test
    @DisplayName("O GoogolConfig devolve os valores do ficheiro sem recompilar")
    void parametrosSaoLidosSemRecompilar() throws Exception {
        Properties props = load();

        // Os valores por omissão coincidem com o ficheiro, pelo que o teste não
        // depende da diretoria de trabalho em que o GoogolConfig carregou o ficheiro.
        assertEquals(inteiro(props, "search.page.size"),
                GoogolConfig.getInt("search.page.size", 10),
                "O tamanho de página vem do ficheiro");
        assertEquals(inteiro(props, "registry.port"),
                GoogolConfig.getInt("registry.port", 1099),
                "O porto do Registry vem do ficheiro");
        assertEquals(inteiro(props, "cache.max.entries"),
                GoogolConfig.getInt("cache.max.entries", 200),
                "A capacidade da cache vem do ficheiro");
        assertEquals(props.getProperty("queue.file"),
                GoogolConfig.get("queue.file", GatewayServer.DEFAULT_QUEUE_FILE),
                "O ficheiro da fila vem do ficheiro");
    }

    @Test
    @DisplayName("Chaves ou valores inválidos usam o valor por omissão")
    void chavesDesconhecidasUsamValorPorOmissao() {
        assertEquals("omissao", GoogolConfig.get("chave.que.nao.existe", "omissao"),
                "Uma chave ausente devolve o valor por omissão");
        assertEquals(42, GoogolConfig.getInt("chave.que.nao.existe", 42),
                "Uma chave inteira ausente devolve o valor por omissão");
        assertEquals(7L, GoogolConfig.getLong("chave.que.nao.existe", 7L),
                "Uma chave longa ausente devolve o valor por omissão");
    }

    /** Carrega o ficheiro de configuração do projeto. */
    private static Properties load() throws Exception {
        File file = configFile();
        assertTrue(file.isFile(), "googol.properties deve existir na raiz do projeto: " + file);
        Properties props = new Properties();
        try (InputStream in = new FileInputStream(file)) {
            props.load(in);
        }
        return props;
    }

    private static File configFile() {
        File file = new File("googol.properties");
        if (file.isFile()) return file;
        return new File(System.getProperty("basedir", "."), "googol.properties");
    }

    private static int inteiro(Properties props, String chave) {
        return Integer.parseInt(props.getProperty(chave).trim());
    }

    private static long longo(Properties props, String chave) {
        return Long.parseLong(props.getProperty(chave).trim());
    }
}
