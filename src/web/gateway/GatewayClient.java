package pt.uc.sd.googol.web.gateway;

import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.SystemStats;

import java.rmi.RemoteException;
import java.util.List;

public interface GatewayClient {
    SearchPage search(String query, int page) throws RemoteException;

    List<String> getIncomingLinks(String url) throws RemoteException;

    boolean indexUrl(String url) throws RemoteException;

    SystemStats getStats() throws RemoteException;

    boolean isConnected();
}
