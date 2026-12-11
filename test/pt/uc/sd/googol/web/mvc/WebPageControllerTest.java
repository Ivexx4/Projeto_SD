package pt.uc.sd.googol.web.mvc;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.WebApplication;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WebPageController.class)
@ContextConfiguration(classes = WebApplication.class)
class WebPageControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private GatewayClient gateway;

    @MockitoBean
    private StatsWebSocketHandler statsWebSocketHandler;

    @Test
    void homeRenderizaFormularioWeb() throws Exception {
        when(gateway.isConnected()).thenReturn(true);
        when(statsWebSocketHandler.getLatestStats())
                .thenReturn(new SystemStats(Map.of(), Map.of("1", 7), Map.of("1", 3.0)));

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Googol")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Pesquisar páginas")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Abrir integrações GitHub")));
    }

    @Test
    void erroDePesquisaComParametroInvalidoEApresentadoComoPagina() throws Exception {
        mockMvc.perform(get("/search").param("query", "").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("A pesquisa não pode estar vazia.")));
    }

    @Test
    void pesquisaExigeUrlDeDestinoNasLigacoes() throws Exception {
        mockMvc.perform(get("/links").param("url", ""))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Indica o URL de destino.")));
    }

    @Test
    void apresentaResultadosDePesquisaNaPaginaWeb() throws Exception {
        when(gateway.search("java", 0)).thenReturn(new SearchPage(
                List.of(new SearchResult("Java", "https://example.test", "Citação de teste", 3)),
                0,
                10,
                1));

        mockMvc.perform(get("/search").param("query", "java"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Java")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Citação de teste")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("https://example.test")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Resumo com IA")));

        verify(gateway).search(eq("java"), anyInt());
    }

    @Test
    void indexaUrlAtravesDoFormularioWeb() throws Exception {
        when(gateway.indexUrl("https://example.test")).thenReturn(true);

        mockMvc.perform(post("/index").param("url", "https://example.test"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute("message", "URL enviado para a fila de indexação."));
    }

    @Test
    void indexacaoRejeitaUrlVazio() throws Exception {
        mockMvc.perform(post("/index").param("url", "   "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute("error", "Indica um URL para indexar."));
    }

    @Test
    void indexacaoAvisaQuandoGatewayRejeitaUrl() throws Exception {
        when(gateway.indexUrl("nota")).thenReturn(false);

        mockMvc.perform(post("/index").param("url", "nota"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute("error", "O URL tem de ser válido e usar HTTP ou HTTPS."));
    }

    @Test
    void apresentaLigacoesRecebidasNaPaginaWeb() throws Exception {
        when(gateway.getIncomingLinks("https://example.test"))
                .thenReturn(List.of("https://source.test/page"));

        mockMvc.perform(get("/links").param("url", "https://example.test"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("https://source.test/page")));

        verify(gateway).getIncomingLinks(anyString());
    }
}
