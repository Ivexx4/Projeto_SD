import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface remota pela qual os Downloaders entregam páginas a um Barrel
 * (parte do protocolo de reliable multicast sobre RMI).
 * <p>
 * Cada Barrel regista o seu recetor no RMI Registry com o nome
 * {@code BarrelReceiver_<id>} (ver {@link BarrelNode}). O prefixo é diferente de
 * {@code BarrelService_} de propósito, para a Gateway não o confundir com um Barrel.
 */
public interface BarrelReceiver extends Remote {

    /**
     * Entrega uma página ao Barrel, que a aplica ao índice.
     * Idempotente: entregar a mesma página mais do que uma vez não altera o resultado,
     * o que permite ao Downloader reenviar sem medo até receber confirmação.
     * Se o método devolver sem exceção, a página está aplicada (é essa a confirmação).
     *
     * @param page página a indexar
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    void deliver(PageData page) throws RemoteException;

    /**
     * Devolve uma cópia de todas as páginas recebidas por este Barrel.
     * Usado por um Barrel que reinicia para recuperar o índice a partir do outro.
     *
     * @return lista com todas as páginas conhecidas por este recetor
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI
     */
    List<PageData> snapshot() throws RemoteException;
}
