package pt.uc.sd.googol.downloader;

import java.io.Serial;
import java.io.Serializable;
import java.util.BitSet;

/**
 * Filtro de Bloom probabilístico (estrutura de dados avançada)
 * utilizado para testar de forma compacta e rápida a pertença de URLs
 * ao conjunto de páginas já visitadas, com zero falsos negativos e uma taxa
 * controlada de falsos positivos.
 */
public class BloomFilter implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final BitSet bitSet;
    private final int size;
    private final int numHashFunctions;

    /**
     * Cria um Filtro de Bloom.
     *
     * @param size           tamanho do array de bits (ex: 10000)
     * @param numHashFunctions número de funções de hash independentes
     */
    public BloomFilter(int size, int numHashFunctions) {
        this.size = size;
        this.numHashFunctions = numHashFunctions;
        this.bitSet = new BitSet(size);
    }

    /**
     * Adiciona um elemento (URL) ao filtro.
     *
     * @param element elemento a adicionar
     */
    public synchronized void add(String element) {
        for (int i = 0; i < numHashFunctions; i++) {
            int hash = getHash(element, i);
            bitSet.set(Math.abs(hash % size));
        }
    }

    /**
     * Verifica se um elemento poderá estar presente no conjunto.
     *
     * @param element elemento a verificar
     * @return true se provavelmente estiver presente; false se tiver a certeza absoluta de ausência
     */
    public synchronized boolean contains(String element) {
        for (int i = 0; i < numHashFunctions; i++) {
            int hash = getHash(element, i);
            if (!bitSet.get(Math.abs(hash % size))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Limpa o filtro.
     */
    public synchronized void clear() {
        bitSet.clear();
    }

    private int getHash(String element, int seed) {
        int hash = seed;
        for (int i = 0; i < element.length(); i++) {
            hash = 31 * hash + element.charAt(i);
        }
        return hash;
    }
}
