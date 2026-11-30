import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import pt.uc.sd.googol.barrel.BarrelServer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste do ponto obrigatório «apagar os dados de teste, deixando o sistema num
 * estado limpo» antes da defesa.
 * <p>
 * O estado do Googol vive em dois sítios: o índice em memória dos Barrels e a
 * fila de URLs persistida pela Gateway. O teste limpa ambos, confirma que não
 * sobrou qualquer resultado pesquisável e que o estado limpo sobrevive a um
 * reinício da Gateway.
 * </p>
 */
class CleanStateTest extends GatewayTestSupport {

    private static final String TERM = "limpeza";

    @Test
    @DisplayName("Limpar o índice dos Barrels e a fila da Gateway devolve o sistema ao estado limpo")
    void limparIndiceEDadosDeTeste() throws Exception {
        BarrelServer barrel = startBarrel("1", 15, TERM);
        startGateway();
        gateway.indexUrl("https://exemplo.sd/novo");
        gateway.indexUrl("https://exemplo.sd/outro");

        assertEquals(15, barrel.getIndex().size(), "O Barrel começa com os dados de teste");
        assertEquals(2, gateway.size(), "A fila começa com dois URLs de teste");
        assertEquals(15, gateway.search(TERM, 0).getTotalResults(),
                "Antes da limpeza os dados de teste são pesquisáveis");

        // Apagar os dados de teste: índice dos Barrels + fila de URLs.
        barrel.getIndex().clear();
        esvaziarFila();

        assertEquals(0, barrel.getIndex().size(), "O índice fica vazio");
        assertTrue(barrel.getIndex().search(new String[]{TERM}).isEmpty(),
                "Já não há resultados para o termo de teste");
        assertTrue(barrel.getIndex().incomingLinks("https://exemplo.sd/pagina001").isEmpty(),
                "O grafo de in-links também é limpo");
        assertEquals(0, gateway.size(), "A fila de URLs fica vazia");

        // O reinício descarta a cache de pesquisas da Gateway e recarrega a fila
        // persistida, provando que o estado limpo ficou gravado e não só em memória.
        restartGateway();
        assertEquals(0, gateway.size(), "A fila persistida continua vazia após reinício");
        assertEquals(0, gateway.search(TERM, 0).getTotalResults(),
                "Após reinício continuam a não existir resultados de teste");
    }

    @Test
    @DisplayName("Depois da limpeza o Barrel aceita e indexa novos dados normalmente")
    void barrelLimpoAceitaNovosDados() throws Exception {
        BarrelServer barrel = startBarrel("1", 10, TERM);
        barrel.getIndex().clear();

        barrel.getIndex().addPage("https://exemplo.sd/defesa", "Página da defesa",
                "conteudo novo", Set.of("defesa", "novo"), List.of());

        assertEquals(1, barrel.getIndex().size(), "O novo URL é indexado após a limpeza");
        assertEquals("https://exemplo.sd/defesa",
                barrel.getIndex().search(new String[]{"defesa"}).get(0).getUrl(),
                "A pesquisa encontra apenas a página nova");
        assertTrue(barrel.getIndex().search(new String[]{TERM}).isEmpty(),
                "Os dados de teste antigos não voltam a aparecer");
    }

    /** Retira e confirma todos os URLs pendentes, como faria um Downloader. */
    private void esvaziarFila() throws Exception {
        String url;
        while ((url = gateway.take()) != null) {
            gateway.ack(url);
        }
    }
}
