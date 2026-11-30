package pt.uc.sd.googol.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Leitura centralizada da configuração do Googol a partir de um ficheiro
 * {@code .properties}, evitando recompilações para alterar parâmetros.
 * <p>
 * Por omissão é lido {@code googol.properties} na diretoria de trabalho. Pode
 * indicar-se outro ficheiro com {@code -Dgoogol.config=caminho/para/googol.properties}.
 * Se o ficheiro não existir, são usados os valores por omissão indicados em cada
 * chamada, mantendo o sistema executável sem configuração adicional.
 * </p>
 */
public final class GoogolConfig {
    private static final String DEFAULT_FILE = "googol.properties";
    private static final Properties PROPS = load();

    private GoogolConfig() {
    }

    private static Properties load() {
        Properties p = new Properties();
        String path = System.getProperty("googol.config", DEFAULT_FILE);
        File file = new File(path);
        if (!file.isFile()) return p;
        try (InputStream in = new FileInputStream(file)) {
            p.load(in);
            System.out.println("Configuração carregada de " + file.getAbsolutePath());
        } catch (IOException e) {
            System.err.println("Aviso: não foi possível ler a configuração " + path + ": " + e.getMessage());
        }
        return p;
    }

    /**
     * Devolve uma propriedade textual ou o valor por omissão.
     * Verifica primeiro nas System Properties (para testes e overrides), depois no ficheiro.
     *
     * @param key chave da propriedade
     * @param def valor por omissão
     * @return valor configurado, sem espaços nas extremidades
     */
    public static String get(String key, String def) {
        String v = System.getProperty(key);
        if (v != null && !v.isBlank()) return v.trim();
        v = PROPS.getProperty(key);
        return (v == null || v.isBlank()) ? def : v.trim();
    }

    /**
     * Devolve uma propriedade inteira ou o valor por omissão em caso de ausência/erro.
     * Verifica primeiro nas System Properties (para testes e overrides), depois no ficheiro.
     *
     * @param key chave da propriedade
     * @param def valor por omissão
     * @return valor inteiro configurado
     */
    public static int getInt(String key, int def) {
        String v = System.getProperty(key);
        if (v != null && !v.isBlank()) {
            try {
                return Integer.parseInt(v.trim());
            } catch (NumberFormatException ignored) {}
        }
        v = PROPS.getProperty(key);
        if (v == null || v.isBlank()) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            System.err.println("Aviso: valor inválido para " + key + " ('" + v + "'); usa-se " + def + ".");
            return def;
        }
    }

    /**
     * Devolve uma propriedade longa ou o valor por omissão em caso de ausência/erro.
     * Verifica primeiro nas System Properties (para testes e overrides), depois no ficheiro.
     *
     * @param key chave da propriedade
     * @param def valor por omissão
     * @return valor longo configurado
     */
    public static long getLong(String key, long def) {
        String v = System.getProperty(key);
        if (v != null && !v.isBlank()) {
            try {
                return Long.parseLong(v.trim());
            } catch (NumberFormatException ignored) {}
        }
        v = PROPS.getProperty(key);
        if (v == null || v.isBlank()) return def;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            System.err.println("Aviso: valor inválido para " + key + " ('" + v + "'); usa-se " + def + ".");
            return def;
        }
    }
}
