package pt.uc.sd.googol.gateway;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Interface remota de callback RMI para receção de estatísticas.
 * A Gateway invoca este listener sempre (e só quando) as estatísticas do sistema sofrerem alterações.
 */
public interface StatsListener extends Remote {

    /**
     * Método invocado pela Gateway quando ocorre uma alteração nas estatísticas globais do sistema.
     *
     * @param stats Novo instantâneo de estatísticas do sistema
     * @throws RemoteException se ocorrer um erro na comunicação remota RMI durante o callback
     */
    void onStatsChanged(SystemStats stats) throws RemoteException;
}
