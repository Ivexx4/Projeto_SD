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
     * Retira e devolve o próximo URL da fila de exploração.
     *
     * @return Próximo URL a visitar, ou null se a fila estiver vazia
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    String take() throws RemoteException;

    /**
     * Devolve o número atual de URLs aguardando processamento na fila.
     *
     * @return Tamanho atual da fila de URLs
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    int size() throws RemoteException;
}
