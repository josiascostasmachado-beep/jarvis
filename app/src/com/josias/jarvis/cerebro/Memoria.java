package com.josias.jarvis.cerebro;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Histórico de conversa e perfil (porta de core/memoria.py). */
public final class Memoria {
    private Memoria() { }

    public static final class Troca {
        public final String pergunta, resposta;
        /** Quando foi (epoch ms; 0 nas linhas antigas sem hora) e quem respondeu ("api:…", "1_5b", "acao:agente", "rotina:…"). */
        public final long quando;
        public final String modelo;
        /** Por onde ele pediu: "texto" (chat do app) ou "" (voz, ou linha antiga). */
        public final String via;
        Troca(String p, String r) { this(p, r, 0, ""); }
        Troca(String p, String r, long quando, String modelo) { this(p, r, quando, modelo, ""); }
        Troca(String p, String r, long quando, String modelo, String via) {
            pergunta = p; resposta = r; this.quando = quando; this.modelo = modelo == null ? "" : modelo;
            this.via = via == null ? "" : via;
        }
        /** Foi um comando executado no celular (e não conversa)? */
        boolean acao() { return modelo.startsWith("acao:") || rotina(); }
        /** Feita sozinha (recorrência das tarefas ou o teste da autoanálise da madrugada), sem ele pedir. */
        public boolean rotina() { return modelo.startsWith("rotina:") || modelo.startsWith(Autoanalise.ORIGEM + ":"); }
    }

    /** Só para os testes: o histórico fora do celular. */
    static File arquivoTeste;

    /** null fora do celular sem arquivo de teste (os testes de outras partes não deixam histórico solto na pasta). */
    private static File historico() {
        if (arquivoTeste != null) return arquivoTeste;
        return Armazem.contexto() == null ? null : Armazem.memoria("historico.jsonl");
    }

    /** Primeiro pedaço lido do fim do histórico; cresce ×4 até achar as trocas pedidas ou chegar ao começo. */
    static final int JANELA_INICIAL = 64 * 1024;

    /** As últimas {@code n} trocas válidas inteiras (sem cortar a resposta), com a hora e quem respondeu.
     *  Lê só o fim do arquivo: o histórico cresce para sempre e isto roda a cada pergunta. */
    public static synchronized List<Troca> trocas(int n) {
        List<Troca> validas = new ArrayList<>();
        File f = historico();
        if (f == null || n <= 0 || !f.isFile()) return validas;
        long tam = f.length();
        long janela = Math.min(tam, JANELA_INICIAL);
        if (tam > Integer.MAX_VALUE - 8L) tam = Integer.MAX_VALUE - 8L;  // nunca: 2 GB de conversa
        while (true) {
            validas.clear();
            String trecho = lerFim(f, tam, janela);
            if (trecho == null) return validas;
            if (janela < tam) {  // começou no meio de uma linha: ela fica de fora
                int nl = trecho.indexOf('\n');
                trecho = nl < 0 ? "" : trecho.substring(nl + 1);
            }
            String[] linhas = trecho.split("\n");
            for (int i = linhas.length - 1; i >= 0 && validas.size() < n; i--) {
                try {
                    JSONObject r = new JSONObject(linhas[i]);
                    String pergunta = r.getString("pergunta"), resposta = r.getString("resposta");
                    if (resposta.startsWith("Erro:") || resposta.startsWith("Erro ao ")) continue;
                    validas.add(0, new Troca(pergunta, resposta, instante(r.optString("ts")), r.optString("modelo"), r.optString("via")));
                } catch (JSONException e) { /* linha inválida */ }
            }
            if (validas.size() >= n || janela >= tam) return validas;
            janela = Math.min(Math.min(tam, Integer.MAX_VALUE - 8L), janela * 4);
        }
    }

    /** Os últimos {@code janela} bytes (de um arquivo com {@code tam} bytes), em texto; null se não deu para ler. */
    private static String lerFim(File f, long tam, long janela) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) janela];
            r.seek(tam - janela);
            r.readFully(b);
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | RuntimeException e) { return null; }
    }

    static long instante(String ts) {
        if (ts == null || ts.isEmpty()) return 0;
        try { return OffsetDateTime.parse(ts).toInstant().toEpochMilli(); }
        catch (RuntimeException e) { return 0; }
    }

    public static void salvarTroca(String pergunta, String resposta, String modelo) {
        salvarTroca(pergunta, resposta, modelo, System.currentTimeMillis(), "");
    }

    static void salvarTroca(String pergunta, String resposta, String modelo, long quando) {
        salvarTroca(pergunta, resposta, modelo, quando, "");
    }

    /** {@code via}: "texto" quando veio do chat do app; vazio (não grava o campo) na voz. */
    static synchronized void salvarTroca(String pergunta, String resposta, String modelo, long quando, String via) {
        try {
            JSONObject r = new JSONObject();
            r.put("ts", java.time.Instant.ofEpochMilli(quando).atOffset(ZoneOffset.UTC).toString());
            r.put("pergunta", pergunta); r.put("resposta", resposta); r.put("modelo", modelo);
            if (via != null && !via.isEmpty()) r.put("via", via);
            File f = historico();
            if (f != null) Armazem.anexar(f, r.toString());
        } catch (JSONException e) { /* nunca acontece com strings */ }
    }

    /** O arquivo do histórico (o chat do app olha a data dele para saber se chegou troca nova); null fora do celular. */
    public static File arquivo() { return historico(); }

    /** O perfil sem o título e os comentários; vazio enquanto não houver nada anotado. */
    public static String perfil() {
        String t = Armazem.ler(Armazem.memoria("perfil_usuario.md"));
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String l : t.split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("<!--")) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(l);
        }
        return Texto.cortar(sb.toString(), 600);
    }
}
