package com.josias.jarvis.cerebro;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Teste fora do celular dos limites do Armazem: leitura grande demais e importação de zip (zip bomb, caminhos fora da lista). */
public class TesteArmazem {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static byte[] zip(Object... pares) {
        try { return zip0(pares); } catch (IOException e) { throw new RuntimeException(e); }
    }

    static byte[] zip0(Object... pares) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (int i = 0; i < pares.length; i += 2) { z.putNextEntry(new ZipEntry((String) pares[i])); z.write((byte[]) pares[i + 1]); z.closeEntry(); }
        }
        return b.toByteArray();
    }

    static boolean falha(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return e.getCause() instanceof IOException; } }

    static int importa(byte[] z, File raiz, long maxEntrada, long maxTotal, int maxEntradas) {
        try { return Armazem.importarZip(new ByteArrayInputStream(z), raiz, maxEntrada, maxTotal, maxEntradas); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    public static void main(String[] a) throws Exception {
        confere(Armazem.lerTudo(new ByteArrayInputStream(new byte[1000]), 1000).length == 1000, "leitura no limite passa");
        boolean estourou = false;
        try { Armazem.lerTudo(new ByteArrayInputStream(new byte[1001]), 1000); } catch (IOException e) { estourou = true; }
        confere(estourou, "leitura acima do limite falha em vez de estourar a memória");

        File raiz = java.nio.file.Files.createTempDirectory("armazem").toFile();
        byte[] pouco = "linha\n".getBytes();
        int n = importa(zip("memory/historico.jsonl", pouco, "memory/tarefas.json", pouco, "memory/coletas/a.txt", pouco,
                "memory/personalidade.md", pouco, "../fora.txt", pouco, "memory/coletas/sub/b.txt", pouco), raiz, 1000, 10000, 100);
        confere(n == 3, "só os 3 caminhos permitidos entram: " + n);
        confere(new File(raiz, "memory/historico.jsonl").exists() && !new File(raiz, "memory/personalidade.md").exists()
                && !new File(raiz.getParentFile(), "fora.txt").exists(), "arquivos fora da lista não são gravados");

        File r2 = java.nio.file.Files.createTempDirectory("armazem").toFile();
        confere(falha(() -> importa(zip("memory/historico.jsonl", new byte[5000]), r2, 1000, 100000, 100)), "entrada gigante (zip bomb) é recusada");
        confere(falha(() -> importa(zip("memory/historico.jsonl", new byte[600], "memory/tarefas.json", new byte[600]), r2, 1000, 1000, 100)),
                "soma de entradas acima do total é recusada");
        confere(falha(() -> importa(zip("a", pouco, "b", pouco, "c", pouco), r2, 1000, 1000, 2)), "entradas demais são recusadas");
        System.out.println(falhas == 0 ? "TesteArmazem: tudo certo" : "TesteArmazem: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
