import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.SearchResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes para o Extra 3: Pesquisas avançadas com ranking composto (in-links, bónus no título)
 * e filtros de exclusão.
 */
class AdvancedSearchTest extends GatewayTestSupport {

    @Test
    @DisplayName("Extra 3: Páginas com o termo no título ganham prioridade no ranking composto")
    void rankingComBonusNoTitulo() throws Exception {
        BarrelServer barrel = startBarrel("1", 5, "googol");
        barrel.getIndex().clear();

        // Página sem o termo no título mas com mais in-links
        barrel.getIndex().addPage("https://exemplo.sd/alta-inlinks", "Outro Título",
                "resumo", Set.of("java"), List.of("https://exemplo.sd/a", "https://exemplo.sd/b"));

        // Página com o termo no título mas menos in-links
        barrel.getIndex().addPage("https://exemplo.sd/titulo-match", "Tutorial Java Avançado",
                "resumo", Set.of("java"), List.of());

        List<SearchResult> results = barrel.getIndex().search(new String[]{"java"});
        assertEquals(2, results.size());
        assertEquals("https://exemplo.sd/titulo-match", results.get(0).getUrl(),
                "A página com o termo no título deve ser priorizada devido ao ranking composto do Extra 3");
    }

    @Test
    @DisplayName("Extra 3: Operadores de exclusão (-termo) removem resultados indesejados")
    void exclusaoDeTermos() throws Exception {
        BarrelServer barrel = startBarrel("1", 5, "googol");
        barrel.getIndex().clear();

        barrel.getIndex().addPage("https://exemplo.sd/p1", "Java Básico",
                "curso", Set.of("java", "basico"), List.of());
        barrel.getIndex().addPage("https://exemplo.sd/p2", "Java Avançado",
                "curso", Set.of("java", "avancado"), List.of());

        List<SearchResult> results = barrel.getIndex().search(new String[]{"java", "-basico"});
        assertEquals(1, results.size(), "Deve retornar apenas a página sem o termo excluído");
        assertEquals("https://exemplo.sd/p2", results.get(0).getUrl());
    }
}
