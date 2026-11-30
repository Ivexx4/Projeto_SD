import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.client.SearchPage;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes de pesquisa da Gateway: paginação, ordenação por in-links, conjunção de
 * termos, normalização de pontuação e consulta de in-links.
 * <p>
 * Os dois Barrels são criados em memória com 25 páginas sintéticas cada, ligados
 * por um RMI Registry isolado, sem necessidade de Downloaders ou de rede.
 * </p>
 */
class GatewaySearchTest extends GatewayTestSupport {

    private static final String TERM = "resiliencia";
    private static final int PAGES = 25;

    @BeforeEach
    void startCluster() throws Exception {
        startBarrel("1", PAGES, TERM);
        startBarrel("2", PAGES, TERM);
        startGateway();
    }

    @Test
    @DisplayName("Página 0 devolve 10 dos 25 resultados")
    void primeiraPagina() throws Exception {
        SearchPage page = gateway.search(TERM, 0);

        assertEquals(10, page.getResults().size(), "Página 0 deve devolver 10 resultados");
        assertEquals(25, page.getTotalResults(), "O total de resultados deve ser 25");
        assertEquals(3, page.getTotalPages(), "25 resultados com páginas de 10 dão 3 páginas");
        assertEquals(10, page.getPageSize(), "O tamanho de página configurado é 10");
        assertTrue(page.hasNext() && !page.hasPrevious(), "A página 0 tem seguinte e não tem anterior");
    }

    @Test
    @DisplayName("Páginas 1 e 2 completam os 25 resultados")
    void paginasSeguintes() throws Exception {
        SearchPage page1 = gateway.search(TERM, 1);
        SearchPage page2 = gateway.search(TERM, 2);

        assertEquals(10, page1.getResults().size(), "Página 1 deve devolver 10 resultados");
        assertEquals(5, page2.getResults().size(), "Página 2 deve devolver os 5 restantes");
        assertFalse(page2.hasNext(), "A página 2 é a última");
        assertTrue(page2.hasPrevious(), "A página 2 tem página anterior");
    }

    @Test
    @DisplayName("A ordenação por in-links coloca pagina001 em primeiro")
    void ordenacaoPorInLinks() throws Exception {
        List<SearchResult> results = gateway.search(TERM, 0).getResults();

        assertTrue(results.get(0).getUrl().endsWith("pagina001"),
                "A página com mais in-links (pagina001) deve surgir primeiro");
    }

    @Test
    @DisplayName("A consulta de in-links devolve as 24 páginas que apontam para pagina001")
    void consultaDeInLinks() throws Exception {
        assertEquals(24, gateway.getIncomingLinks("https://exemplo.sd/pagina001").size(),
                "pagina001 recebe in-links das outras 24 páginas");
    }

    @Test
    @DisplayName("A conjunção de termos exige que todos estejam presentes")
    void conjuncaoDeTermos() throws Exception {
        assertEquals(25, gateway.search(TERM + " sistemas", 0).getTotalResults(),
                "Ambos os termos são comuns às 25 páginas");
        assertEquals(1, gateway.search("termo1 sistemas", 0).getTotalResults(),
                "Apenas a pagina001 contém 'termo1'");
    }

    @Test
    @DisplayName("A normalização ignora maiúsculas e pontuação")
    void normalizacaoDePontuacao() throws Exception {
        assertEquals(25, gateway.search("Sistemas,", 0).getTotalResults(),
                "'Sistemas,' deve ser normalizado para o termo 'sistemas'");
    }
}
