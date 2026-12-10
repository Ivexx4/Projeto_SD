import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.web.openai.NoSearchResultsException;
import pt.uc.sd.googol.web.openai.OpenAiNotConfiguredException;
import pt.uc.sd.googol.web.openai.OpenAiServiceException;
import pt.uc.sd.googol.web.openai.OpenAiSummaryService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

class OpenAiSummaryServiceTest {

    @Test
    void resumeResultadosUsandoChatCompletionsComBaseUrlDeOutroFornecedor() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpenAiSummaryService service = new OpenAiSummaryService(
                builder, "https://provider.test/openai/v1/", "test-secret", "test-model");

        server.expect(requestTo("https://provider.test/openai/v1/chat/completions"))
                .andExpect(method(POST))
                .andExpect(header("Authorization", "Bearer test-secret"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("síntese específica")))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.messages[1].content")
                        .value(org.hamcrest.Matchers.containsString("Tema da pesquisa: teste")))
                .andExpect(jsonPath("$.messages[1].content")
                        .value(org.hamcrest.Matchers.containsString("conteúdo de teste")))
                .andRespond(withSuccess("""
                        {
                          "choices": [
                            {"message":{"role":"assistant","content":"Resumo do fornecedor."}}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        String summary = service.summarize("teste", pageWithResults());

        assertEquals("Resumo do fornecedor.", summary);
        server.verify();
    }

    @Test
    void naoChamaOpenAiSemChaveConfigurada() {
        OpenAiSummaryService service = new OpenAiSummaryService(
                RestClient.builder(), "https://api.openai.test", "", "test-model");

        assertThrows(OpenAiNotConfiguredException.class, () -> service.summarize("teste", pageWithResults()));
    }

    @Test
    void naoChamaOpenAiQuandoNaoHaResultados() {
        OpenAiSummaryService service = new OpenAiSummaryService(
                RestClient.builder(), "https://api.openai.test", "test-secret", "test-model");

        assertThrows(
                NoSearchResultsException.class,
                () -> service.summarize("teste", new SearchPage(List.of(), 0, 10, 0)));
    }

    @Test
    void transformaErrosHttpDaOpenAiEmErroControlado() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpenAiSummaryService service = new OpenAiSummaryService(
                builder, "https://api.openai.test", "test-secret", "test-model");
        server.expect(requestTo("https://api.openai.test/v1/chat/completions"))
                .andRespond(withServerError());

        OpenAiServiceException error = assertThrows(
                OpenAiServiceException.class,
                () -> service.summarize("teste", pageWithResults()));

        assertEquals("A API de IA respondeu com HTTP 500.", error.getMessage());
        server.verify();
    }

    private static SearchPage pageWithResults() {
        return new SearchPage(
                List.of(new SearchResult("Teste", "https://example.test", "conteúdo de teste", 2)),
                0,
                10,
                1);
    }
}
