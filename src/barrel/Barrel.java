package pt.uc.sd.googol.barrel;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.BarrelSnapshot;

/**
 * Interface remota unificada para os Barrels.
 * Combina as operações de pesquisa (Service) e receção de dados (Receiver).
 */
public interface Barrel extends Remote {

    // --- Search / Service Operations ---

    List<SearchResult> search(String[] terms) throws RemoteException;

    List<String> getIncomingLinks(String url) throws RemoteException;

    int getIndexSize() throws RemoteException;

    @SuppressWarnings("unused")
    String getBarrelStats() throws RemoteException;

    boolean ping() throws RemoteException;

    BarrelSnapshot getSnapshot() throws RemoteException;

    void applySnapshot(BarrelSnapshot snapshot) throws RemoteException;

    // --- Receiver / Ingestion Operations ---

    void deliver(PageData page) throws RemoteException;

    List<PageData> snapshot() throws RemoteException;
}
