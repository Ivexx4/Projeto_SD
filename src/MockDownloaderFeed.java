    /**
     * Validação E: Failover Transparente entre Storage Barrels.
     * Garante que se o primeiro Barrel falhar durante uma pesquisa, a Gateway remove-o e
     * executa a pesquisa no Barrel seguinte de forma transparente para o cliente.
     */
    public static boolean validateFailoverAndResilience() throws Exception {
        System.out.println("[TESTE E] Validação do Failover Transparente entre Storage Barrels...");

        int testPort = findFreePort();
        Registry localReg = LocateRegistry.createRegistry(testPort);
        Registry remoteReg = LocateRegistry.getRegistry("localhost", testPort);
        File tempQueueFile = File.createTempFile("test_failover_", ".dat");
        tempQueueFile.deleteOnExit();

        GatewayServer gateway = null;
        StorageBarrelServer barrel1 = null;
        StorageBarrelServer barrel2 = null;

        try {
            barrel1 = new StorageBarrelServer("1");
            barrel2 = new StorageBarrelServer("2");

            // Povoa ambos com os mesmos dados (contêm o termo 'resiliencia' e termos comuns 'computacao' e 'sistemas')
            barrel1.getIndex().populateSampleData(12, "resiliencia");
            barrel2.getIndex().populateSampleData(12, "resiliencia");

            localReg.rebind(StorageBarrelServer.NAME_PREFIX + "1", barrel1);
            localReg.rebind(StorageBarrelServer.NAME_PREFIX + "2", barrel2);

            gateway = new GatewayServer(remoteReg, tempQueueFile);

            // Primeira pesquisa com ambos os Barrels ativos
            SearchPage p1 = gateway.search("resiliencia", 0);
            assertCondition(p1.getTotalResults() == 12, "Pesquisa inicial deve retornar 12 resultados");

            // Simula queda catastrófica do Barrel 1 (unexport abrupto e remoção do registry)
            UnicastRemoteObject.unexportObject(barrel1, true);
            try { localReg.unbind(StorageBarrelServer.NAME_PREFIX + "1"); } catch (Exception ignored) {}

            // Executa pesquisas com termos ainda não pesquisados ('computacao' e 'sistemas'),
            // presentes em todas as 12 páginas em populateSampleData, garantindo consulta fora da cache LRU.
            // A Gateway passa pelo round-robin, apanha a RemoteException do Barrel 1, remove-o e serve via Barrel 2.
            SearchPage p2 = gateway.search("computacao", 0);
            assertCondition(p2.getTotalResults() == 12,
                    "Pesquisa com termo novo deve ter sucesso transparente mesmo com Barrel 1 caído");

            // Se o round-robin começou no Barrel 2 na primeira pesquisa, fazemos uma chamada com outro termo
            // para garantir que o Barrel 1 é tentado, falha e é expulso do conjunto de Barrels ativos
            if (gateway.getStats().getBarrelIndexSizes().containsKey(StorageBarrelServer.NAME_PREFIX + "1")) {
                SearchPage p3 = gateway.search("sistemas", 0);
                assertCondition(p3.getTotalResults() == 12, "Pesquisa com segundo termo deve retornar 12 resultados");
            }

            SystemStats stats = gateway.getStats();
            assertCondition(!stats.getBarrelIndexSizes().containsKey(StorageBarrelServer.NAME_PREFIX + "1"),
                    "Barrel 1 caído não deve constar na lista de Barrels ativos das estatísticas");
            assertCondition(stats.getBarrelIndexSizes().containsKey(StorageBarrelServer.NAME_PREFIX + "2"),
                    "Barrel 2 deve manter-se ativo nas estatísticas");

            System.out.println("  [PASS] Failover transparente entre Barrels validado com sucesso!");
            return true;
        } finally {
            if (gateway != null) {
                try { gateway.close(); } catch (Exception ignored) {}
                try { UnicastRemoteObject.unexportObject(gateway, true); } catch (Exception ignored) {}
            }
            if (barrel1 != null) {
                try { UnicastRemoteObject.unexportObject(barrel1, true); } catch (Exception ignored) {}
            }
            if (barrel2 != null) {
                try { UnicastRemoteObject.unexportObject(barrel2, true); } catch (Exception ignored) {}
            }
            try { UnicastRemoteObject.unexportObject(localReg, true); } catch (Exception ignored) {}
            //noinspection ResultOfMethodCallIgnored
            tempQueueFile.delete();
        }
    }
