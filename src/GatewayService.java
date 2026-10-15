import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/** Interface remota que os clientes usam para falar com a Gateway (único ponto de entrada). */
public interface GatewayService extends Remote {
    /** Pesquisa (termos separados por espaços; todos têm de ocorrer). Devolve a página {@code page} (base 0), 10 resultados por página. */
    SearchPage search(String query, int page) throws RemoteException;

    /** URLs conhecidos que apontam para {@code url}. */
    List<String> getIncomingLinks(String url) throws RemoteException;

    /** Pede a indexação de um URL. Devolve false se o URL for inválido. Idempotente (seguro para retry). */
    boolean indexUrl(String url) throws RemoteException;

    /** Fotografia atual das estatísticas. */
    SystemStats getStats() throws RemoteException;

    /** Subscreve atualizações de estatísticas em tempo real (push por callback). */
    void registerStatsListener(StatsListener listener) throws RemoteException;

    void unregisterStatsListener(StatsListener listener) throws RemoteException;
}
