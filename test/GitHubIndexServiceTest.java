package pt.uc.sd.googol;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.openai.GitHubIndexService;
import pt.uc.sd.googol.web.openai.GitHubIndexException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.GET;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GitHubIndexServiceTest {
    @Test
    void pesquisaFicheirosERemovePalavrasVaziasDaConsulta() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GatewayClient gateway = mock(GatewayClient.class);
        String fileUrl = "https://raw.githubusercontent.com/example/project/main/App.java";
        when(gateway.indexUrl(fileUrl)).thenReturn(true);

        GitHubIndexService service = new GitHubIndexService(
                builder, gateway, "https://api.github.test", "test-token");

        server.expect(requestTo("https://api.github.test/search/code?q=java%20spring&per_page=10"))
                .andExpect(method(GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {
                          "total_count": 1,
                          "items": [{
                            "html_url":"https://github.com/example/project/blob/main/App.java",
                            "download_url":"https://raw.githubusercontent.com/example/project/main/App.java"
                          }]
                        }
                        """, MediaType.APPLICATION_JSON));

        GitHubIndexService.GitHubSearchResult result =
                service.indexMatchingFiles("the java and spring", null);

        assertEquals("the java and spring", result.query());
        assertEquals(1, result.totalMatches());
        assertEquals(java.util.List.of(fileUrl), result.indexedUrls());
        server.verify();
    }

    @Test
    void exigeTokenDoGitHub() {
        GatewayClient gateway = mock(GatewayClient.class);
        GitHubIndexService service = new GitHubIndexService(
                RestClient.builder(), gateway, "https://api.github.test", "");

        assertThrows(
                GitHubIndexException.class,
                () -> service.indexMatchingFiles("java", null));
    }
}
