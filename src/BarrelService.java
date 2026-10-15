import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/** Interface remota de um Index Storage Barrel (usada pela Gateway). */
public interface BarrelService extends Remote {
    /** Páginas que contêm TODOS os termos, ordenadas por nº de ligações recebidas (decrescente). */
    List<SearchResult> search(String[] terms) throws RemoteException;
    List<String> getIncomingLinks(String url) throws RemoteException;
    int getIndexSize() throws RemoteException;
    @SuppressWarnings("unused")
    String getBarrelStats() throws RemoteException;
    /** Verificação de vida usada pela Gateway. */
    boolean ping() throws RemoteException;
}
