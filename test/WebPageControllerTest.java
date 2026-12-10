import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.WebApplication;
import pt.uc.sd.googol.web.mvc.WebPageController;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;
import pt.uc.sd.googol.web.openai.GitHubIndexService;
import pt.uc.sd.googol.web.openai.GitHubIndexException;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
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

    @MockitoBean
    private GitHubIndexService githubIndexService;

    @Test
    void homeRenderizaFormularioWeb() throws Exception {
        when(gateway.isConnected()).thenReturn(true);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Googol")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Pesquisar páginas")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Abrir integrações GitHub")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("action=\"/github/index\""))));
    }

    @Test
    void erroDePesquisaComParametroInvalidoEApresentadoComoPagina() throws Exception {
        mockMvc.perform(get("/search").param("query", "").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("A pesquisa não pode estar vazia.")));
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
    void apresentaLigacoesRecebidasNaPaginaWeb() throws Exception {
        when(gateway.getIncomingLinks("https://example.test"))
                .thenReturn(List.of("https://source.test/page"));

        mockMvc.perform(get("/links").param("url", "https://example.test"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("https://source.test/page")));

        verify(gateway).getIncomingLinks(anyString());
    }

    @Test
    void enviaFicheirosDoGitHubParaFilaAtravesDaPaginaWeb() throws Exception {
        when(githubIndexService.indexMatchingFiles("java", "example/project"))
                .thenReturn(new GitHubIndexService.GitHubSearchResult(
                        "java",
                        1,
                        List.of("https://raw.githubusercontent.com/example/project/main/App.java")));

        mockMvc.perform(post("/github/index")
                        .param("query", "java")
                        .param("repository", "example/project"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute(
                        "message",
                        "1 ficheiro(s) enviado(s) para a fila de indexação."));

        verify(githubIndexService).indexMatchingFiles("java", "example/project");
    }

    @Test
    void apresentaErroDeConfiguracaoGitHubEmVezDeWhitelabel() throws Exception {
        when(githubIndexService.indexMatchingFiles("java", null))
                .thenThrow(new GitHubIndexException(
                        "Configure a variável de ambiente GITHUB_TOKEN no servidor.", null));

        mockMvc.perform(post("/github/index").param("query", "java"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "Configure a variável de ambiente GITHUB_TOKEN no servidor.")));
    }
}
