package pt.uc.sd.googol.downloader;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloaderContentExtractionTest {

    @Test
    void extraiConteudoPrincipalSemNavegacaoOuCabecalhoGlobal() {
        Document document = Jsoup.parse("""
                <!doctype html>
                <html>
                  <head><title>Data Science</title></head>
                  <body>
                    <header><nav>pokemon data science</nav></header>
                    <main>
                      <article>
                        <h1>Conteudo editorial</h1>
                        <p>Analise de dados e modelos de aprendizagem.</p>
                        <nav>pokemon relacionados</nav>
                      </article>
                    </main>
                    <footer>pokemon data science</footer>
                  </body>
                </html>
                """);

        String text = Downloader.extractContentText(document).toLowerCase();

        assertTrue(text.contains("analise de dados"));
        assertFalse(text.contains("pokemon"));
        assertFalse(text.contains("data science"), "O cabeçalho global não deve contaminar o índice");
    }

    @Test
    void excertoMantemContextoAlemDosPrimeirosCentoECinquentaCaracteres() {
        String distinctiveContext = "conteudo ".repeat(30) + "detalhe relevante";

        String citation = Downloader.createCitation(distinctiveContext);

        assertTrue(citation.contains("detalhe relevante"));
    }
}
