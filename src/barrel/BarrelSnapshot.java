package pt.uc.sd.googol.barrel;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Snapshot serializável do estado completo de um {@link BarrelIndex}.
 * <p>
 * Permite transferir, via RMI, todo o conteúdo de um Storage Barrel existente
 * para um novo Barrel em fase de arranque, garantindo a sincronização automática
 * da réplica antes de este passar a receber atualizações por multicast.
 * </p>
 */
public class BarrelSnapshot implements Serializable {
    private static final long serialVersionUID = 1L;

    /** URL -> {título, citação} */
    private final Map<String, String[]> pages = new HashMap<>();
    /** palavra -> conjunto de URLs */
    private final Map<String, Set<String>> invertedIndex = new HashMap<>();
    /** URL -> conjunto de palavras */
    private final Map<String, Set<String>> pageWords = new HashMap<>();
    /** URL origem -> URLs destino (out-links) */
    private final Map<String, Set<String>> outLinks = new HashMap<>();
    /** URL destino -> URLs origem (in-links) */
    private final Map<String, Set<String>> incoming = new HashMap<>();

    public Map<String, String[]> getPages() {
        return pages;
    }

    public Map<String, Set<String>> getInvertedIndex() {
        return invertedIndex;
    }

    public Map<String, Set<String>> getPageWords() {
        return pageWords;
    }

    public Map<String, Set<String>> getOutLinks() {
        return outLinks;
    }

    public Map<String, Set<String>> getIncoming() {
        return incoming;
    }

    /**
     * Cria um snapshot a partir das estruturas internas do índice.
     * São realizadas cópias profundas dos conjuntos para garantir isolamento
     * entre o Barrel origem e o Barrel destino após a transferência.
     */
    public static BarrelSnapshot fromIndex(BarrelIndex index) {
        if (index == null) return new BarrelSnapshot();
        BarrelSnapshot snap = new BarrelSnapshot();

        // Copiar páginas
        for (Map.Entry<String, String[]> e : index.exportPages().entrySet()) {
            String[] meta = e.getValue();
            snap.pages.put(e.getKey(), new String[]{meta[0], meta[1] != null ? meta[1] : ""});
        }

        // Copiar índice invertido
        for (Map.Entry<String, Set<String>> e : index.exportInvertedIndex().entrySet()) {
            snap.invertedIndex.put(e.getKey(), new HashSet<>(e.getValue()));
        }

        // Copiar palavras por página
        for (Map.Entry<String, Set<String>> e : index.exportPageWords().entrySet()) {
            snap.pageWords.put(e.getKey(), new HashSet<>(e.getValue()));
        }

        // Copiar out-links
        for (Map.Entry<String, Set<String>> e : index.exportOutLinks().entrySet()) {
            snap.outLinks.put(e.getKey(), new HashSet<>(e.getValue()));
        }

        // Copiar in-links
        for (Map.Entry<String, Set<String>> e : index.exportIncoming().entrySet()) {
            snap.incoming.put(e.getKey(), new HashSet<>(e.getValue()));
        }

        return snap;
    }

    /**
     * Aplica o snapshot ao índice fornecido, substituindo completamente o seu conteúdo.
     */
    public void applyTo(BarrelIndex index) {
        if (index == null) return;
        index.importSnapshot(this);
    }

    public int getPageCount() {
        return pages.size();
    }
}
