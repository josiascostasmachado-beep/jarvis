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
        Troca(String p, String r) { this(p, r, 0, ""); }
        Troca(String p, String r, long quando, String modelo) {
            pergunta = p; resposta = r; this.quando = quando; this.modelo = modelo == null ? "" : modelo;
        }
        /** Foi um comando executado no celular (e não conversa)? */
        boolean acao() { return modelo.startsWith("acao:") || modelo.startsWith("rotina:"); }
    }

    /** Só para os testes: o histórico fora do celular. */
    static File arquivoTeste;

    /** null fora do celular sem arquivo de teste (os testes de outras partes não deixam histórico solto na pasta). */
    private static File historico() {
        if (arquivoTeste != null) return arquivoTeste;
        return Armazem.contexto() == null ? null : Armazem.memoria("historico.jsonl");
    }

    /** As últimas {@code n} trocas válidas inteiras (sem cortar a resposta), com a hora e quem respondeu. */
    public static synchronized List<Troca> trocas(int n) {
        List<Troca> validas = new ArrayList<>();
        File f = historico();
        String conteudo = f == null ? null : Armazem.ler(f);
        if (conteudo == null) return validas;
        String[] linhas = conteudo.split("\n");
        for (int i = linhas.length - 1; i >= 0 && validas.size() < n; i--) {
            try {
                JSONObject r = new JSONObject(linhas[i]);
                String pergunta = r.getString("pergunta"), resposta = r.getString("resposta");
                if (resposta.startsWith("Erro:") || resposta.startsWith("Erro ao ")) continue;
                validas.add(0, new Troca(pergunta, resposta, instante(r.optString("ts")), r.optString("modelo")));
            } catch (JSONException e) { /* linha inválida */ }
        }
        return validas;
    }

    static long instante(String ts) {
        if (ts == null || ts.isEmpty()) return 0;
        try { return OffsetDateTime.parse(ts).toInstant().toEpochMilli(); }
        catch (RuntimeException e) { return 0; }
    }

    public static void salvarTroca(String pergunta, String resposta, String modelo) {
        salvarTroca(pergunta, resposta, modelo, System.currentTimeMillis());
    }

    static synchronized void salvarTroca(String pergunta, String resposta, String modelo, long quando) {
        try {
            JSONObject r = new JSONObject();
            r.put("ts", java.time.Instant.ofEpochMilli(quando).atOffset(ZoneOffset.UTC).toString());
            r.put("pergunta", pergunta); r.put("resposta", resposta); r.put("modelo", modelo);
            File f = historico();
            if (f != null) Armazem.anexar(f, r.toString());
        } catch (JSONException e) { /* nunca acontece com strings */ }
    }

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
