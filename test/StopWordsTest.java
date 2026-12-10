package pt.uc.sd.googol;

import org.junit.jupiter.api.Test;
import pt.uc.sd.googol.config.StopWords;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StopWordsTest {
    @Test
    void reconhecePalavrasVaziasEmVariasLinguas() {
        assertTrue(StopWords.isStopWord("o"));
        assertTrue(StopWords.isStopWord("the"));
        assertTrue(StopWords.isStopWord("los"));
        assertTrue(StopWords.isStopWord("avec"));
        assertFalse(StopWords.isStopWord("distribuidos"));
    }
}
