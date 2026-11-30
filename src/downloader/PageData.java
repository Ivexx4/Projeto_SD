package pt.uc.sd.googol.downloader;

import java.io.Serializable;
import java.util.List;

/**
 * Página já analisada por um Downloader, pronta a ser entregue aos Barrels.
 * É o "pacote" que viaja por RMI na difusão (multicast) do Downloader para os Barrels.
 * Imutável: as listas são copiadas ao construir, por isso podem ser partilhadas
 * entre threads e reenviadas várias vezes sem risco.
 *
 * @param url      URL canónico da página
 * @param title    título da página
 * @param citation citação curta com texto da página
 * @param words    palavras encontradas no texto da página
 * @param links    URLs de destino das hiperligações encontradas na página
 */
public record PageData(String url, String title, String citation,
                       List<String> words, List<String> links) implements Serializable {

    /** Faz cópias imutáveis das listas recebidas. */
    public PageData {
        words = List.copyOf(words);
        links = List.copyOf(links);
    }
}
