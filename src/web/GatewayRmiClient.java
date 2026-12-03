package pt.uc.sd.googol.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;

@Component
public class GatewayRmiClient {
    private final String host;
    private final int port;

    public GatewayRmiClient(
            @Value("${googol.gateway.host:localhost}") String host,
            @Value("${googol.gateway.port:1099}") int port) {
        this.host = host;
        this.port = port;
    }

    public GatewayService lookup() throws RemoteException {
        try {
            return (GatewayService) LocateRegistry.getRegistry(host, port)
                    .lookup(GatewayServer.GATEWAY_NAME);
        } catch (NotBoundException e) {
            throw new RemoteException("A Gateway RMI não está registada no Registry.", e);
        }
    }
}
