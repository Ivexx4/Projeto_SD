package pt.uc.sd.googol.gateway;

import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.client.SearchPage;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface remota que os clientes usam para comunicar com a Gateway (único ponto de entrada).
 * Oferece serviços de pesquisa paginada, consulta de ligações, submissão de URLs para indexação
 * e consulta/subscrição de estatísticas do sistema.
 */
public interface GatewayService extends Remote {

    /**
     * Efetua uma pesquisa por termos separados por espaços (conjunção: todos têm de ocorrer).
     * Devolve uma página de resultados indexada a partir de 0, com até 10 resultados.
     *
     * @param query String com as palavras a pesquisar
     * @param page Número da página pretendida (iniciando em 0)
     * @return Objeto {@link SearchPage} com os resultados e metadados de paginação
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    SearchPage search(String query, int page) throws RemoteException;

    /**
     * Devolve os URLs conhecidos pelo sistema que contêm ligações a apontar para o URL indicado.
     *
     * @param url URL da página alvo
     * @return Lista de URLs que apontam para o URL fornecido
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    List<String> getIncomingLinks(String url) throws RemoteException;

    /**
     * Pede a indexação de um novo URL.
     * O URL é validado sintaticamente e colocado na fila de espera para ser processado pelos Downloaders.
     * Esta operação é idempotente (segura para repetições em caso de falha).
     *
     * @param url URL a ser indexado (deve usar protocolo http ou https)
     * @return true se o URL for sintaticamente válido e aceite; false caso contrário
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    boolean indexUrl(String url) throws RemoteException;

    /**
     * Obtém um instantâneo (fotografia atual) das estatísticas globais do sistema.
     *
     * @return Objeto {@link SystemStats} contendo as estatísticas atuais
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    SystemStats getStats() throws RemoteException;

    /**
     * Subscreve atualizações de estatísticas em tempo real via callback RMI.
     * O listener é notificado imediatamente com o estado atual e posteriormente
     * sempre que ocorrerem alterações nas métricas.
     *
     * @param listener Callback {@link StatsListener} que receberá as notificações
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void registerStatsListener(StatsListener listener) throws RemoteException;

    /**
     * Remove a subscrição de atualizações de estatísticas em tempo real.
     *
     * @param listener Callback {@link StatsListener} a desregistar
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void unregisterStatsListener(StatsListener listener) throws RemoteException;

    /**
     * Regista remotamente uma réplica no Registry local da Gateway.
     * Necessário porque o Registry RMI padrão não aceita operações de escrita remotas.
     *
     * @param id identificador da réplica autorizado em {@code barrel.replicas}
     * @param barrel serviço remoto unificado
     * @param token segredo de registo partilhado entre os dois computadores
     * @throws RemoteException se a autenticação ou o registo falhar
     */
    void registerBarrel(String id, Barrel barrel, String token)
            throws RemoteException;

    /**
     * Remove uma réplica remota do Registry local da Gateway.
     *
     * @param id identificador da réplica
     * @param token segredo de registo partilhado entre os dois computadores
     * @throws RemoteException se a autenticação ou a remoção falhar
     */
    void unregisterBarrel(String id, String token) throws RemoteException;
}
