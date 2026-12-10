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
import pt.uc.sd.googol.web.api.WebApiController;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.openai.OpenAiSummaryService;
import pt.uc.sd.googol.web.openai.GitHubIndexService;
import pt.uc.sd.googol.web.WebApplication;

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

    @MockitoBean
    private GitHubIndexService githubIndexService;

    @Test
    void pesquisaDevolvePaginaDeResultados() throws Exception {
        when(gateway.search("java", 0)).thenReturn(pageWithResults());

        mockMvc.perform(get("/api/search").param("query", "java"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].title").value("Java"))
                .andExpect(jsonPath("$.results[0].url").value("https://example.test"))
                .andExpect(jsonPath("$.totalResults").value(1));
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
    void rejeitaPaginaNegativa() throws Exception {
        mockMvc.perform(get("/api/search").param("query", "java").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("A página não pode ser negativa."));
    }

    @Test
    void devolve503QuandoGatewayRmiFalha() throws Exception {
        when(gateway.getStats()).thenThrow(new RemoteException("indisponível"));

        mockMvc.perform(get("/api/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("A Gateway RMI está indisponível."));
    }

    @Test
    void resumoAiUsaResultadosDaGateway() throws Exception {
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
    void indexaFicheirosEncontradosNoGitHub() throws Exception {
        when(githubIndexService.indexMatchingFiles("java spring", null))
                .thenReturn(new GitHubIndexService.GitHubSearchResult(
                        "java spring",
                        1,
                        List.of("https://github.com/example/project/blob/main/App.java")));

        mockMvc.perform(post("/api/github/index")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":"java spring","repository":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("java spring"))
                .andExpect(jsonPath("$.totalMatches").value(1))
                .andExpect(jsonPath("$.indexedUrls[0]").value(
                        "https://github.com/example/project/blob/main/App.java"));

        verify(githubIndexService).indexMatchingFiles("java spring", null);
    }

    private static SearchPage pageWithResults() {
        return new SearchPage(
                List.of(new SearchResult("Java", "https://example.test", "Excerto de teste", 2)),
                0,
                10,
                1);
    }
}
