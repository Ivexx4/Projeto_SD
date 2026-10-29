import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste de rastreabilidade entre a checklist oficial da Meta 1 e os testes
 * automatizados/documentação do projeto.
 * <p>
 * A fonte de verdade é {@code docs/checklist-cobertura.tsv}. O teste garante que:
 * </p>
 * <ul>
 *   <li>todos os pontos da checklist (RF, TF, R, X, M e D) estão presentes uma só vez;</li>
 *   <li>os estados usados são válidos ({@code AUTO}, {@code DOC}, {@code MANUAL},
 *       {@code SUITE} ou {@code NONE});</li>
 *   <li>cada referência {@code AUTO} aponta para um método {@code @Test} que existe
 *       realmente (por reflexão);</li>
 *   <li>cada referência {@code DOC} aponta para um ficheiro existente e não vazio;</li>
 *   <li>os pontos {@code MANUAL}/{@code NONE} têm justificação nas notas.</li>
 * </ul>
 * <p>
 * Assim, se um teste for renomeado ou apagado, ou se um capítulo do relatório
 * desaparecer, este teste falha e obriga a atualizar a rastreabilidade.
 * </p>
 */
class ChecklistTraceabilityTest {

    /** Identificadores exigidos pela checklist da Meta 1. */
    private static final Set<String> IDS = new LinkedHashSet<>(List.of(
            "RF1", "RF2", "RF3", "RF4", "RF5", "RF6", "RF7",
            "TF1", "TF2", "TF3", "TF4", "TF5", "TF6", "TF7",
            "R1", "R2", "R3", "R4", "R5",
            "X1", "X2", "X3", "X4", "X5",
            "M1", "M2", "M3", "M4", "M5",
            "D1", "D2", "D3", "D4", "D5"));

    /** Estados permitidos na coluna {@code estado}. */
    private static final Set<String> ESTADOS = Set.of("AUTO", "DOC", "MANUAL", "SUITE", "NONE");

    @Test
    @DisplayName("O manifesto cobre exatamente todos os pontos da checklist, sem duplicados")
    void manifestoContemTodosOsPontosDaChecklist() throws Exception {
        List<Row> rows = rows();
        Set<String> encontrados = new LinkedHashSet<>();
        for (Row row : rows) {
            assertTrue(IDS.contains(row.id()), "Identificador desconhecido na checklist: " + row.id());
            assertTrue(encontrados.add(row.id()), "Identificador duplicado na checklist: " + row.id());
            assertTrue(!row.descricao().isBlank(), "O ponto " + row.id() + " tem de ter descrição");
            assertTrue(ESTADOS.contains(row.estado()),
                    "Estado inválido para " + row.id() + ": " + row.estado());
        }
        assertEquals(IDS, encontrados,
                "O manifesto tem de cobrir exatamente os 34 pontos da checklist");
    }

    @Test
    @DisplayName("Cada referência AUTO aponta para um teste JUnit que existe")
    void referenciasAutomatizadasApontamParaTestesReais() throws Exception {
        for (Row row : rows()) {
            if (!"AUTO".equals(row.estado())) continue;
            assertFalse(row.referencia().isBlank(),
                    "O ponto AUTO " + row.id() + " tem de indicar Class#metodo");
            for (String ref : referencias(row)) {
                assertTrue(testeExiste(ref),
                        "O teste referenciado por " + row.id() + " não existe: " + ref);
            }
        }
    }

    @Test
    @DisplayName("Cada referência DOC aponta para um ficheiro do relatório existente")
    void itensDocumentadosApontamParaFicheirosExistentes() throws Exception {
        for (Row row : rows()) {
            if (!"DOC".equals(row.estado())) continue;
            assertFalse(row.referencia().isBlank(),
                    "O ponto DOC " + row.id() + " tem de indicar o ficheiro");
            for (String ref : referencias(row)) {
                File file = new File(baseDir(), ref.replace('/', File.separatorChar));
                assertTrue(file.isFile(), "Documento em falta para " + row.id() + ": " + ref);
                assertTrue(file.length() > 0, "Documento vazio para " + row.id() + ": " + ref);
            }
        }
    }

    @Test
    @DisplayName("Os pontos MANUAL/NONE têm justificação e a SUITE é global")
    void itensManuaisENaoImplementadosTemJustificacao() throws Exception {
        for (Row row : rows()) {
            if ("MANUAL".equals(row.estado()) || "NONE".equals(row.estado())) {
                assertFalse(row.notas().isBlank(),
                        "O ponto " + row.id() + " (" + row.estado() + ") precisa de uma justificação");
            }
            if ("SUITE".equals(row.estado())) {
                assertTrue(row.referencia().isBlank(),
                        "Um ponto SUITE representa toda a bateria e não deve indicar um teste isolado");
                assertFalse(row.notas().isBlank(), "O ponto SUITE " + row.id() + " precisa de descrição");
            }
        }
    }

    @Test
    @DisplayName("Cada categoria da checklist tem pelo menos uma cobertura automática ou documentada")
    void cadaCategoriaTemCobertura() throws Exception {
        List<Row> rows = rows();
        for (String prefixo : List.of("RF", "TF", "R", "X", "M", "D")) {
            boolean coberto = rows.stream().anyMatch(r -> r.id().replaceAll("[0-9]+$", "").equals(prefixo)
                    && ("AUTO".equals(r.estado()) || "DOC".equals(r.estado())
                    || "SUITE".equals(r.estado())));
            assertTrue(coberto, "A categoria " + prefixo + " não tem qualquer cobertura");
        }
    }

    /** Lê e valida a estrutura do manifesto TSV. */
    private static List<Row> rows() throws Exception {
        File file = new File(baseDir(), "docs/checklist-cobertura.tsv");
        assertTrue(file.isFile(), "Manifesto em falta: " + file);
        List<String> linhas = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        List<Row> rows = new ArrayList<>();
        boolean cabecalho = true;
        for (String linha : linhas) {
            if (linha.isBlank()) continue;
            if (cabecalho) {
                assertTrue(linha.startsWith("id\t"), "A primeira linha do TSV tem de ser o cabeçalho");
                cabecalho = false;
                continue;
            }
            String[] campos = linha.split("\t", -1);
            assertEquals(6, campos.length,
                    "Cada linha do TSV tem de ter 6 colunas separadas por tab: " + linha);
            rows.add(new Row(campos[0].trim(), campos[1].trim(), campos[2].trim(),
                    campos[3].trim(), campos[4].trim(), campos[5].trim()));
        }
        assertFalse(rows.isEmpty(), "O manifesto não pode estar vazio");
        return rows;
    }

    /** Divide referências múltiplas separadas por ponto e vírgula. */
    private static List<String> referencias(Row row) {
        List<String> refs = new ArrayList<>();
        for (String ref : row.referencia().split(";")) {
            if (!ref.isBlank()) refs.add(ref.trim());
        }
        return refs;
    }

    /** Verifica por reflexão que {@code Classe#metodo} existe e está anotado com {@code @Test}. */
    private static boolean testeExiste(String referencia) {
        String[] partes = referencia.split("#", -1);
        if (partes.length != 2 || partes[0].isBlank() || partes[1].isBlank()) return false;
        try {
            Class<?> classe = Class.forName(partes[0]);
            Method metodo = classe.getDeclaredMethod(partes[1]);
            return metodo.isAnnotationPresent(Test.class);
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    /** Diretoria raiz do projeto, independente da diretoria de trabalho. */
    private static File baseDir() {
        File docs = new File("docs/checklist-cobertura.tsv");
        if (docs.isFile()) return new File(".");
        return new File(System.getProperty("basedir", "."));
    }

    /** Uma linha do manifesto de rastreabilidade. */
    private record Row(String id, String categoria, String descricao,
                       String estado, String referencia, String notas) {
    }
}
