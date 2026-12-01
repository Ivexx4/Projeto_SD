import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.client.SearchPage;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Testes da pesquisa avançada com exclusões ({@code -termo}) através da Gateway.
 * <p>
 * O {@code GatewayServer.normalize()} tem de preservar o prefixo {@code -} para que o
 * {@code BarrelIndex} o interprete como exclusão; um traço a meio de palavra
 * ({@code ex-aluno}) continua a ser apenas um separador; e uma pesquisa com exclusões
 * a devolver uma página vazia sem recorrer aos Barrels.
 * </p>
 * <p>
 * Para que as asserções sejam determinísticas, usa-se um único Barrel com um índice
 * sintético próprio (o fixture de 25 páginas de {@link GatewaySearchTest} usa round-robin
 * sobre dois Barrels, o que tornaria os resultados de exclusão indeterminados).
 * </p>
 */
class GatewayExclusionSearchTest extends GatewayTestSupport {

    @BeforeEach
    void startCluster() throws Exception {
        BarrelIndex index = startBarrel("1", 0, "googol").getIndex();
        index.addPage("https://exemplo.sd/p1", "Java Básico", "curso",
                Set.of("java", "basico", "sistemas"), List.of());
        index.addPage("https://exemplo.sd/p2", "Java com Python", "curso",
                Set.of("java", "python"), List.of());
        index.addPage("https://exemplo.sd/p3", "Java, Python e Básico", "curso",
                Set.of("java", "python", "basico"), List.of());
        index.addPage("https://exemplo.sd/p4", "Exemplo de Aluno", "página de exemplo",
                Set.of("ex", "aluno", "java"), List.of());
        index.addPage("https://exemplo.sd/p5", "Página do Aluno", "página de aluno",
                Set.of("aluno"), List.of());
        startGateway();
    }

    @Test
    @DisplayName("'java -python' exclui as páginas que contêm 'python'")
    void javaSemPythonExcluiPaginasComPython() throws Exception {
        assertEquals(4, gateway.search("java", 0).getTotalResults(),
                "Quatro páginas contêm 'java'");

        SearchPage page = gateway.search("java -python", 0);
        assertEquals(2, page.getTotalResults(), "Apenas p1 e p4 contêm 'java' sem 'python'");
        assertEquals("https://exemplo.sd/p1", page.getResults().get(0).getUrl(),
                "p1 tem o score mais alto (bónus de título + 'java' no corpo)");
        assertEquals("https://exemplo.sd/p4", page.getResults().get(1).getUrl());

        // As chaves da cache e do top-pesquisas distinguem as duas pesquisas:
        Map<String, Integer> top = gateway.getStats().getTopQueries();
        assertEquals(Integer.valueOf(1), top.get("java"));
        assertEquals(Integer.valueOf(1), top.get("java -python"),
                "A exclusão tem de fazer parte da chave da pesquisa");
    }

    @Test
    @DisplayName("'ex-aluno' continua a pesquisar 'ex' e 'aluno'")
    void tracoNoMeioDaPalavraESeparador() throws Exception {
        SearchPage page = gateway.search("ex-aluno", 0);

        assertEquals(1, page.getTotalResults(),
                "Apenas p4 contém simultaneamente 'ex' e 'aluno'");
        assertEquals("https://exemplo.sd/p4", page.getResults().get(0).getUrl());
    }

    @Test
    @DisplayName("Uma pesquisa com apenas exclusões devolve 0 resultados")
    void apenasExclusoesDevolvePaginaVazia() throws Exception {
        SearchPage page = gateway.search("-python", 0);

        assertEquals(Collections.emptyList(), page.getResults());
        assertEquals(0, page.getTotalResults());
        // O retorno antecipado acontece antes de contar a pesquisa ou de chamar
        // qualquer Barrel: o top de pesquisas continua vazio.
        assertEquals(Collections.emptyMap(), gateway.getStats().getTopQueries(),
                "'-python' não deve ser contado nem consultado nos Barrels");
    }
}
