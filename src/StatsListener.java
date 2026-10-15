import java.rmi.Remote;
import java.rmi.RemoteException;

/** Callback RMI: a Gateway chama-o sempre (e só quando) as estatísticas mudam. */
public interface StatsListener extends Remote {
    void onStatsChanged(SystemStats stats) throws RemoteException;
}
