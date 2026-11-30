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
        int[] hashes = computeHashes(element);
        for (int h : hashes) {
            bitSet.set(Math.abs(h % size));
        }
    }

    /**
     * Verifica se um elemento poderá estar presente no conjunto.
     *
     * @param element elemento a verificar
     * @return true se provavelmente estiver presente; false se tiver a certeza absoluta de ausência
     */
    public synchronized boolean contains(String element) {
        int[] hashes = computeHashes(element);
        for (int h : hashes) {
            if (!bitSet.get(Math.abs(h % size))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Alias para contains() — mais expressivo para uso como otimização.
     *
     * @param element elemento a verificar
     * @return true se provavelmente estiver presente
     */
    public synchronized boolean mightContain(String element) {
        return contains(element);
    }

    /**
     * Limpa o filtro.
     */
    public synchronized void clear() {
        bitSet.clear();
    }

    /**
     * Calcula k hashes independentes usando double hashing (hash1 + i * hash2).
     * Fornece funções de hash estatisticamente independentes a partir de duas
     * funções base (FNV-1a e DJB2), evitando correlação entre hashes.
     */
    private int[] computeHashes(String element) {
        int[] hashes = new int[numHashFunctions];
        int hash1 = fnv1aHash(element);
        int hash2 = djb2Hash(element);
        // Garantir que hash2 não é zero para evitar colisão total
        if (hash2 == 0) hash2 = 1;
        for (int i = 0; i < numHashFunctions; i++) {
            hashes[i] = hash1 + i * hash2;
        }
        return hashes;
    }

    /**
     * FNV-1a hash (32-bit).
     */
    private static int fnv1aHash(String s) {
        int hash = 0x811c9dc5; // FNV offset basis
        for (int i = 0; i < s.length(); i++) {
            hash ^= s.charAt(i);
            hash *= 0x01000193; // FNV prime
        }
        return hash;
    }

    /**
     * DJB2 hash (32-bit).
     */
    private static int djb2Hash(String s) {
        int hash = 5381;
        for (int i = 0; i < s.length(); i++) {
            hash = ((hash << 5) + hash) + s.charAt(i); // hash * 33 + c
        }
        return hash;
    }
}
