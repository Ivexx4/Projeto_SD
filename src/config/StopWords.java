package pt.uc.sd.googol.config;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Palavras vazias usadas pelo indexador e pela pesquisa.
 * Cobertura prática para português, inglês, espanhol e francês.
 */
public final class StopWords {
    private static final Set<String> WORDS = loadWords();

    private static Set<String> loadWords() {
        String words = """
                a ao aos as até com como da das de do dos e em entre era eram esse essa estes estas
                foi for foram há isso isto já mais mas na nas no nos não o os ou para pela pelas pelo
                pelos por que se sem ser seu seus sua suas sob sobre também tem têm ter um uma uns umas
                and are at be but by for from had has have he her his in is it of on or she that
                the their they this to was we were will with you your
                al con del desde el en es esta este la las los más pero sin su sus un una y
                aux avec ce ces dans des du elle est et eux il ils je le les leur mais ne nous on
                par pour qui ses sur toi vos vous
                """;
        Set<String> result = new HashSet<>();
        for (String word : words.split("\\s+")) {
            if (!word.isBlank()) result.add(word);
        }
        return result;
    }

    private StopWords() {
    }

    public static boolean isStopWord(String word) {
        if (word == null) return true;
        return WORDS.contains(word.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean shouldIndex(String word) {
        return word != null && !word.isBlank() && !isStopWord(word);
    }
}
