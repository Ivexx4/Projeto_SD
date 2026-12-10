package pt.uc.sd.googol.gateway;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Fila de URLs distribuída (incorporada na Gateway).
 * Os Downloaders utilizam esta interface remota para retirar URLs pendentes de visita
 * e para submeter novos URLs descobertos durante a análise das páginas descarregadas.
 */
@SuppressWarnings("unused")
public interface UrlQueueService extends Remote {

    /**
     * Adiciona um URL à fila de exploração, evitando duplicações pendentes.
     *
     * @param url URL a enfileirar
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void enqueue(String url) throws RemoteException;

    /**
     * Adiciona uma lista de URLs à fila de exploração.
     *
     * @param urls Lista de URLs a enfileirar
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void enqueueAll(List<String> urls) throws RemoteException;

    /**
     * Adiciona URLs descobertos numa página, calculando a profundidade a partir do URL de origem.
     *
     * @param parentUrl URL da página onde os links foram encontrados
     * @param urls URLs descobertos nessa página
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void enqueueChildren(String parentUrl, List<String> urls) throws RemoteException;

    /**
     * Retira e devolve o próximo URL da fila de exploração.
     *
     * @return Próximo URL a visitar, ou null se a fila estiver vazia
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    String take() throws RemoteException;

    /**
     * Confirma que o URL retirado por {@link #take()} foi processado com sucesso.
     * Só depois desta confirmação o URL é removido definitivamente do estado durável.
     * Se o Downloader falhar antes do {@code ack}, o URL volta a ficar pendente
     * (no arranque seguinte ou após o timeout de in-flight), garantindo semântica
     * <em>at-least-once</em>.
     *
     * @param url URL já processado
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void ack(String url) throws RemoteException;

    /**
     * Devolve o número atual de URLs aguardando processamento na fila.
     *
     * @return Tamanho atual da fila de URLs
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    int size() throws RemoteException;
}
