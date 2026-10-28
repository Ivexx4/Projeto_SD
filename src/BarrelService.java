import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface remota de um Index Storage Barrel (usada pela Gateway).
 * Define as operações de pesquisa, consulta de ligações e estado interno expostas via RMI.
 */
public interface BarrelService extends Remote {

    /**
     * Pesquisa páginas que contêm TODOS os termos indicados.
     * Os resultados são ordenados por relevância (número de ligações recebidas em ordem decrescente).
     *
     * @param terms Array com os termos a pesquisar
     * @return Lista de resultados correspondentes
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    List<SearchResult> search(String[] terms) throws RemoteException;

    /**
     * Devolve a lista de URLs que apontam para o URL fornecido.
     *
     * @param url URL da página alvo
     * @return Lista ordenada de URLs com ligações de entrada
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    List<String> getIncomingLinks(String url) throws RemoteException;

    /**
     * Devolve o número total de páginas atualmente indexadas neste Barrel.
     *
     * @return Total de páginas no índice
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    int getIndexSize() throws RemoteException;

    /**
     * Devolve uma representação textual sucinta do estado do Barrel.
     *
     * @return String informativa com id do Barrel e número de páginas indexadas
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    @SuppressWarnings("unused")
    String getBarrelStats() throws RemoteException;

    /**
     * Verificação de vida (heartbeat) usada pela Gateway para testar se o Barrel está ativo.
     *
     * @return true se o Barrel responder à chamada
     * @throws RemoteException se o Barrel estiver inacessível
     */
    boolean ping() throws RemoteException;

    /**
     * Obtém um snapshot completo do índice atual para sincronização de novos Barrels.
     *
     * @return Snapshot serializável com todo o conteúdo do índice
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    BarrelSnapshot getSnapshot() throws RemoteException;

    /**
     * Aplica um snapshot completo ao índice deste Barrel (sincronização).
     *
     * @param snapshot Snapshot a aplicar
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void applySnapshot(BarrelSnapshot snapshot) throws RemoteException;
}
