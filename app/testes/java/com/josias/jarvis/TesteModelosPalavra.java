package com.josias.jarvis;

import android.content.Context;
import android.content.ContextWrapper;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;

/** Teste fora do celular da leitura do arquivo de gravações da palavra (jarvis_modelos.bin): um arquivo corrompido
 *  ou truncado não pode derrubar a escuta (antes dava OutOfMemoryError) e o arquivo bom precisa continuar valendo. */
public class TesteModelosPalavra {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    interface Escreve { void em(DataOutputStream o) throws Exception; }

    static int carrega(File pasta, Escreve e) throws Exception {
        File f = new File(pasta, "jarvis_modelos.bin");
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(f))) { e.em(o); }
        Context c = new ContextWrapper(null) { @Override public File getFilesDir() { return pasta; } };
        PalavraAtivacao p = new PalavraAtivacao(c, s -> { }) { @Override void registrar(String m) { System.out.println("      (registrou: " + m + ")"); } };
        p.carregarModelos();
        return p.numModelos();
    }

    public static void main(String[] a) throws Exception {
        File pasta = java.nio.file.Files.createTempDirectory("palavra").toFile();
        confere(carrega(pasta, o -> o.writeInt(0)) == 0, "arquivo sem gravações: 0 modelos");
        confere(carrega(pasta, o -> { o.writeInt(2); for (int k = 0; k < 2; k++) { o.writeInt(3); for (int i = 0; i < 3 * 96; i++) o.writeFloat(0.5f); } }) == 2,
                "arquivo bom: 2 modelos");
        confere(carrega(pasta, o -> { o.writeInt(1); o.writeInt(Integer.MAX_VALUE); }) == 0, "tamanho absurdo não estoura a memória");
        confere(carrega(pasta, o -> { o.writeInt(1); o.writeInt(-5); }) == 0, "tamanho negativo é recusado");
        confere(carrega(pasta, o -> o.writeInt(1_000_000)) == 0, "quantidade absurda é recusada");
        confere(carrega(pasta, o -> { o.writeInt(2); o.writeInt(3); for (int i = 0; i < 3 * 96; i++) o.writeFloat(1f); }) == 0,
                "arquivo truncado: descarta tudo em vez de ficar pela metade");
        confere(!new File(pasta, "jarvis_modelos.bin.tmp").exists(), "sem arquivo temporário sobrando");
        confere(PalavraAtivacao.esperaReligar(0) == 2000 && PalavraAtivacao.esperaReligar(1) == 4000 && PalavraAtivacao.esperaReligar(3) == 16000,
                "religar a escuta: 2 s, 4 s, 16 s...");
        confere(PalavraAtivacao.esperaReligar(4) == 30000 && PalavraAtivacao.esperaReligar(500) == 30000 && PalavraAtivacao.esperaReligar(-3) == 2000,
                "religar a escuta: teto de 30 s, sem estouro");
        System.out.println(falhas == 0 ? "TesteModelosPalavra: tudo certo" : "TesteModelosPalavra: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
