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
        Troca(String p, String r) { pergunta = p; resposta = r; }
    }

    private static File historico() { return Armazem.memoria("historico.jsonl"); }

    /** Últimas n trocas válidas do histórico, ignorando erros. */
    public static synchronized List<Troca> ultimasTrocas(int n) {
        List<Troca> validas = new ArrayList<>();
        String conteudo = Armazem.ler(historico());
        if (conteudo == null) return validas;
        String[] linhas = conteudo.split("\n");
        for (int i = linhas.length - 1; i >= 0 && validas.size() < n; i--) {
            try {
                JSONObject r = new JSONObject(linhas[i]);
                String pergunta = r.getString("pergunta"), resposta = r.getString("resposta");
                if (resposta.startsWith("Erro:") || resposta.startsWith("Erro ao ")) continue;
                if (resposta.length() > 200) resposta = resposta.substring(0, 200) + "...";
                validas.add(0, new Troca(pergunta, resposta));
            } catch (JSONException e) { /* linha inválida */ }
        }
        return validas;
    }

    public static synchronized void salvarTroca(String pergunta, String resposta, String modelo) {
        try {
            JSONObject r = new JSONObject();
            r.put("ts", OffsetDateTime.now(ZoneOffset.UTC).toString());
            r.put("pergunta", pergunta); r.put("resposta", resposta); r.put("modelo", modelo);
            Armazem.anexar(historico(), r.toString());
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
