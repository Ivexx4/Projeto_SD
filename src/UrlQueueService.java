import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Fila de URLs (incorporada na Gateway). Os Downloaders usam-na para obter URLs a visitar
 * e para entregar os novos URLs encontrados nas páginas.
 */
public interface UrlQueueService extends Remote {
    void enqueue(String url) throws RemoteException;
    void enqueueAll(List<String> urls) throws RemoteException;
    /** Remove e devolve o próximo URL, ou null se a fila estiver vazia. */
    String take() throws RemoteException;
    int size() throws RemoteException;
}
