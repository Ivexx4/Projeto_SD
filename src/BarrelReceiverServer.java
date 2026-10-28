import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implementação do recetor de um Barrel: aplica ao {@link BarrelIndex} cada página
 * entregue pelos Downloaders e guarda uma cópia, para que outro Barrel a possa
 * obter via {@link #snapshot()} ao recuperar de uma falha.
 */
public class BarrelReceiverServer extends UnicastRemoteObject implements BarrelReceiver {
    private final BarrelIndex index;
    private final Map<String, PageData> store = new ConcurrentHashMap<>(); // URL -> última versão recebida

    /**
     * Cria o recetor ligado ao índice do Barrel.
     *
     * @param index índice do Barrel onde as páginas recebidas são aplicadas
     * @throws RemoteException se ocorrer um erro ao exportar o objeto remoto RMI
     */
    public BarrelReceiverServer(BarrelIndex index) throws RemoteException {
        super();
        this.index = index;
    }

    /**
     * {@inheritDoc}
     * <p>
     * É synchronized para que o índice e a cópia guardada fiquem sempre iguais,
     * mesmo que duas versões do mesmo URL cheguem ao mesmo tempo.
     */
    @Override
    public synchronized void deliver(PageData page) throws RemoteException {
        index.addPage(page.url(), page.title(), page.citation(), page.words(), page.links());
        store.put(page.url(), page);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<PageData> snapshot() throws RemoteException {
        return new ArrayList<>(store.values());
    }
}
