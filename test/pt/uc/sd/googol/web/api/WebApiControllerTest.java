package pt.uc.sd.googol.web.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.WebApplication;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.openai.OpenAiSummaryService;

import java.rmi.RemoteException;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WebApiController.class)
@ContextConfiguration(classes = WebApplication.class)
class WebApiControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private GatewayClient gateway;

    @MockitoBean
    private OpenAiSummaryService openAiSummaryService;

    @Test
    void pesquisaDevolvePaginaDeResultados() throws Exception {
        when(gateway.search("java", 0)).thenReturn(pageWithResults());

        mockMvc.perform(get("/api/search").param("query", "java").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].title").value("Java"))
                .andExpect(jsonPath("$.results[0].url").value("https://example.test"))
                .andExpect(jsonPath("$.totalResults").value(1));
    }

    @Test
    void pesquisaRejeitaQueryVazia() throws Exception {
        mockMvc.perform(get("/api/search").param("query", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("A pesquisa não pode estar vazia."));
    }

    @Test
    void pesquisaRejeitaPaginaNegativa() throws Exception {
        mockMvc.perform(get("/api/search").param("query", "java").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("A página não pode ser negativa."));
    }

    @Test
    void indexacaoDevolveAcceptedQuandoUrlEValido() throws Exception {
        when(gateway.indexUrl("https://example.test")).thenReturn(true);

        mockMvc.perform(post("/api/index")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"url":"https://example.test"}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(true));

        verify(gateway).indexUrl("https://example.test");
    }

    @Test
    void indexacaoRejeitaUrlVazio() throws Exception {
        mockMvc.perform(post("/api/index")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"url":"  "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Indica um URL para indexar."));
    }

    @Test
    void linksDevolveListaDeUrlsRecebidos() throws Exception {
        when(gateway.getIncomingLinks("https://example.test")).thenReturn(List.of("https://source.test/page"));

        mockMvc.perform(get("/api/links").param("url", "https://example.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("https://source.test/page"));

        verify(gateway).getIncomingLinks("https://example.test");
    }

    @Test
    void statsDevolveInstantaneoDaGateway() throws Exception {
        SystemStats stats = new SystemStats(Map.of(), Map.of("1", 5), Map.of("1", 12.3));
        when(gateway.getStats()).thenReturn(stats);

        mockMvc.perform(get("/api/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.barrelIndexSizes[\"1\"]").value(5));

        verify(gateway).getStats();
    }

    @Test
    void resumoAiCombinaPesquisaEResumoDaGateway() throws Exception {
        when(gateway.search("java", 0)).thenReturn(pageWithResults());
        when(openAiSummaryService.summarize(eq("java"), any())).thenReturn("Resumo de teste.");

        mockMvc.perform(post("/api/ai/summary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":"java","page":0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("java"))
                .andExpect(jsonPath("$.summary").value("Resumo de teste."));

        verify(openAiSummaryService).summarize(eq("java"), any());
    }

    @Test
    void gatewayIndisponivelDevolve503() throws Exception {
        when(gateway.getStats()).thenThrow(new RemoteException("indisponível"));

        mockMvc.perform(get("/api/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("A Gateway RMI está indisponível."));
    }

    private static SearchPage pageWithResults() {
        return new SearchPage(
                List.of(new SearchResult("Java", "https://example.test", "Excerto de teste", 2)),
                0,
                10,
                1);
    }
}
