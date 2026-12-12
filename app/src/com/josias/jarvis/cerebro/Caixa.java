package com.josias.jarvis.cerebro;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A caixa do Jarvis: tudo o que chega por notificação (WhatsApp, e-mail e o resto do celular), guardado só dentro do
 *  app em memory/coletas/<fonte>.jsonl, uma linha por mensagem. O leitor de notificações grava aqui ao vivo
 *  (ver ../JarvisNotificacoes.java); o resumo por voz lê daqui e conta só o que é novo desde o último resumo. */
public final class Caixa {
    private Caixa() { }

    /** Remetente das mensagens que o próprio Jorge mandou (MessagingStyle sem remetente). */
    public static final String VOCE = "você";
    static final int GUARDAR = 2000;
    static final int CONVERSAS_NO_RESUMO = 5;
    static final long PRIMEIRA_VEZ_MS = 24L * 3600 * 1000;
    static final String[] FONTES = {"whatsapp", "email", "outros"};

    private static final Map<String, List<String>> PACOTES = new LinkedHashMap<>();
    static {
        PACOTES.put("whatsapp", Arrays.asList("com.whatsapp", "com.whatsapp.w4b"));
        PACOTES.put("email", Arrays.asList("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider",
                "com.android.email", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android"));
    }

    private static final Map<String, Set<String>> IDS = new HashMap<>();
    private static final Map<String, Integer> LINHAS = new HashMap<>();
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** Só para os testes fora do celular. */
    static File dirTeste;

    public static String fonteDoPacote(String pacote) {
        for (Map.Entry<String, List<String>> e : PACOTES.entrySet()) if (e.getValue().contains(pacote)) return e.getKey();
        return "outros";
    }

    static List<String> pacotes(String fonte) { return PACOTES.get(fonte); }

    private static File dir() {
        if (dirTeste != null) { dirTeste.mkdirs(); return dirTeste; }
        return Armazem.pasta("memory/coletas");
    }

    static File arquivo(String fonte) { return new File(dir(), fonte + ".jsonl"); }

    // ------------------------------------------------------------------ gravar
    /** Guarda o item se ainda não estiver na caixa. true se era novo. */
    public static synchronized boolean registrar(JSONObject item) {
        String fonte = item.optString("fonte", "outros");
        if (!Arrays.asList(FONTES).contains(fonte)) fonte = "outros";
        String id = idDe(item);
        if (!ids(fonte).add(id)) return false;
        try {
            String conversa = item.optString("conversa"), remetente = item.optString("remetente");
            // titulo/content/when: os nomes antigos, que o resto do código (e backups) ainda leem
            item.put("fonte", fonte).put("id", id).put("coletado", LocalDateTime.now().format(ISO))
                    .put("titulo", item.optBoolean("grupo") && !remetente.isEmpty() ? conversa + " / " + remetente
                            : !remetente.isEmpty() && !remetente.equals(conversa) && fonte.equals("email") ? remetente : conversa)
                    .put("content", fonte.equals("email") && item.has("assunto") ? item.optString("assunto") : item.optString("texto"))
                    .put("when", item.optLong("quando"));
        } catch (JSONException e) { return false; }
        File arq = arquivo(fonte);
        Armazem.anexar(arq, item.toString());
        int n = LINHAS.getOrDefault(fonte, 0) + 1;
        LINHAS.put(fonte, n);
        if (n > GUARDAR + GUARDAR / 4) aparar(fonte);
        return true;
    }

    /** Mesma mensagem = mesmo id. Conversa: inclui a hora (duas mensagens iguais em horas diferentes contam);
     *  aviso comum e e-mail: sem a hora (a mesma notificação repostada não duplica). */
    static String idDe(JSONObject i) {
        String fonte = i.optString("fonte"), remetente = i.optString("remetente");
        boolean mensagem = !remetente.isEmpty() && !fonte.equals("email");
        String base = fonte + "|" + i.optString("app") + "|" + i.optString("conversa") + "|" + remetente + "|"
                + i.optString("texto") + (mensagem ? "|" + i.optLong("quando") : "");
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(base.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 8; k++) sb.append(String.format("%02x", h[k]));
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(base.hashCode()) + base.length(); }
    }

    private static Set<String> ids(String fonte) {
        Set<String> s = IDS.get(fonte);
        if (s != null) return s;
        s = new HashSet<>();
        List<JSONObject> todos = ler(fonte, Integer.MAX_VALUE);
        for (JSONObject o : todos) s.add(o.has("id") ? o.optString("id") : o.opt("key") + "|" + o.opt("when") + "|" + o.opt("content"));
        IDS.put(fonte, s);
        LINHAS.put(fonte, todos.size());
        return s;
    }

    private static void aparar(String fonte) {
        List<JSONObject> todos = ler(fonte, GUARDAR);
        StringBuilder sb = new StringBuilder();
        for (JSONObject o : todos) sb.append(o.toString()).append('\n');
        Armazem.gravar(arquivo(fonte), sb.toString());
        IDS.remove(fonte);
        ids(fonte);
    }

    /** As últimas {@code ultimas} linhas da fonte (as mais antigas primeiro). */
    public static List<JSONObject> ler(String fonte, int ultimas) {
        List<JSONObject> out = new ArrayList<>();
        File arq = arquivo(fonte);
        String t = arq.exists() ? Armazem.ler(arq) : null;
        if (t == null || t.isEmpty()) return out;
        String[] linhas = t.split("\n");
        for (int i = Math.max(0, linhas.length - ultimas); i < linhas.length; i++) {
            if (linhas[i].trim().isEmpty()) continue;
            try { out.add(new JSONObject(linhas[i])); } catch (JSONException e) { /* linha quebrada: ignora */ }
        }
        return out;
    }

    // ------------------------------------------------------------------ resumo falado
    /** Quando foi o último resumo de cada alvo (ms). */
    private static File arquivoVisto() { return new File(dir(), "visto.json"); }

    private static JSONObject visto() {
        File f = arquivoVisto();
        String t = f.exists() ? Armazem.ler(f) : null;
        try { return t == null ? new JSONObject() : new JSONObject(t); } catch (JSONException e) { return new JSONObject(); }
    }

    private static long quando(JSONObject i) {
        long q = i.optLong("quando", 0);
        return q > 0 ? q : i.optLong("when", 0);
    }

    private static String limpo(String s, int n) {
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() <= n ? s : s.substring(0, n).replaceAll("\\s+\\S*$", "") + "...";
    }

    /** alvo: "whatsapp", "grupos", "email" ou "celular". Fala o que é novo desde o último resumo desse alvo e marca como visto. */
    public static String resumo(String alvo, long agoraMs) {
        JSONObject visto;
        synchronized (Caixa.class) { visto = visto(); }
        long desde = visto.optLong(alvo, agoraMs - PRIMEIRA_VEZ_MS);
        String r;
        switch (alvo) {
            case "email": r = resumoEmail(novos("email", desde, false), true); break;
            case "grupos": r = resumoZap(novos("whatsapp", desde, true), "nos grupos do WhatsApp"); break;
            case "celular": r = resumoCelular(desde, visto); break;
            default: alvo = "whatsapp"; r = resumoZap(novos("whatsapp", desde, false), "no WhatsApp");
        }
        List<String> marcar = new ArrayList<>(Arrays.asList(alvo));
        if (alvo.equals("whatsapp")) marcar.add("grupos");
        if (alvo.equals("celular")) marcar.addAll(Arrays.asList("whatsapp", "grupos", "email"));
        synchronized (Caixa.class) {
            try {
                JSONObject atual = visto();  // relê: o resumo pela API demora, outro pode ter marcado antes
                for (String a : marcar) atual.put(a, Math.max(agoraMs, atual.optLong(a, 0)));
                Armazem.gravar(arquivoVisto(), atual.toString());
            } catch (JSONException e) { /* sem marca: o próximo resumo repete */ }
        }
        return r;
    }

    /** WhatsApp: o que importa, pela API (com áudios transcritos e fotos descritas); sem API, o resumo por regras. */
    static String resumoZap(List<JSONObject> itens, String onde) {
        String ia = itens.isEmpty() ? null : WhatsApp.relevante(itens, onde);
        return ia != null ? ia : resumoWhatsapp(itens, true, onde);
    }

    /** O texto da mensagem; num áudio ou foto já entendido, o que ele diz ("[áudio] ..."). */
    public static String textoDe(JSONObject i) {
        String a = MidiaWhatsApp.anotacao(i.optString("id", null));
        return a != null ? a : i.optString("texto", i.optString("content"));
    }

    private static List<JSONObject> novos(String fonte, long desde, boolean soGrupos) {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject i : ler(fonte, GUARDAR)) {
            if (quando(i) <= desde || VOCE.equals(i.optString("remetente"))) continue;
            if (soGrupos && !i.optBoolean("grupo")) continue;
            out.add(i);
        }
        return out;
    }

    private static String plural(int n, String um, String varios) { return n + " " + (n == 1 ? um : varios); }

    /** Conversas ordenadas pela mensagem mais recente. */
    private static List<Map.Entry<String, List<JSONObject>>> porConversa(List<JSONObject> itens) {
        Map<String, List<JSONObject>> m = new LinkedHashMap<>();
        for (JSONObject i : itens) {
            String c = i.optString("conversa");
            if (c.isEmpty()) c = i.optString("titulo", "sem nome");
            m.computeIfAbsent(c, k -> new ArrayList<>()).add(i);
        }
        List<Map.Entry<String, List<JSONObject>>> l = new ArrayList<>(m.entrySet());
        l.sort(Comparator.comparingLong((Map.Entry<String, List<JSONObject>> e) -> quando(e.getValue().get(e.getValue().size() - 1))).reversed());
        return l;
    }

    static String resumoWhatsapp(List<JSONObject> itens, boolean detalhar, String onde) {
        if (itens.isEmpty()) return "Nada novo " + onde + " desde a última vez.";
        List<Map.Entry<String, List<JSONObject>>> conversas = porConversa(itens);
        StringBuilder sb = new StringBuilder(Character.toUpperCase(onde.charAt(0)) + onde.substring(1) + ": "
                + plural(itens.size(), "mensagem nova", "mensagens novas")
                + (conversas.size() > 1 ? " em " + conversas.size() + " conversas" : "") + ".");
        if (!detalhar) return sb.toString();
        int n = 0;
        for (Map.Entry<String, List<JSONObject>> e : conversas) {
            if (n++ == CONVERSAS_NO_RESUMO) break;
            List<JSONObject> ms = e.getValue();
            JSONObject ultima = ms.get(ms.size() - 1);
            boolean grupo = ultima.optBoolean("grupo");
            sb.append(' ').append(e.getKey());
            if (grupo) {
                Set<String> quem = new LinkedHashSet<>();
                for (int k = ms.size() - 1; k >= 0 && quem.size() < 3; k--) quem.add(ms.get(k).optString("remetente"));
                quem.remove("");
                sb.append(", ").append(plural(ms.size(), "mensagem", "mensagens"));
                if (!quem.isEmpty()) sb.append(" de ").append(String.join(", ", quem));
                sb.append("; a última: ").append(limpo(textoDe(ultima), 90)).append('.');
            } else {
                sb.append(ms.size() > 1 ? ", " + ms.size() + ": " : ": ").append(limpo(textoDe(ultima), 90)).append('.');
            }
        }
        if (conversas.size() > CONVERSAS_NO_RESUMO)
            sb.append(" E mais ").append(plural(conversas.size() - CONVERSAS_NO_RESUMO, "conversa", "conversas")).append('.');
        return sb.toString();
    }

    static String resumoEmail(List<JSONObject> itens, boolean detalhar) {
        if (itens.isEmpty()) return "Nenhum e-mail novo desde a última vez.";
        StringBuilder sb = new StringBuilder("No e-mail: " + plural(itens.size(), "novo", "novos") + ".");
        if (!detalhar) return sb.toString();
        int n = 0;
        for (int k = itens.size() - 1; k >= 0; k--) {
            if (n++ == CONVERSAS_NO_RESUMO) { sb.append(" E mais ").append(itens.size() - CONVERSAS_NO_RESUMO).append('.'); break; }
            JSONObject i = itens.get(k);
            String de = i.optString("remetente"), assunto = i.optString("assunto", i.optString("texto"));
            sb.append(' ').append(de.isEmpty() ? "" : de + ": ").append(limpo(assunto, 80)).append('.');
        }
        return sb.toString();
    }

    /** O resumo do celular não repete o que um resumo do WhatsApp ou do e-mail já contou. */
    private static String resumoCelular(long desde, JSONObject visto) {
        List<String> partes = new ArrayList<>();
        List<JSONObject> zap = novos("whatsapp", Math.max(desde, visto.optLong("whatsapp", 0)), false);
        long grupos = visto.optLong("grupos", 0);
        zap.removeIf(i -> i.optBoolean("grupo") && quando(i) <= grupos);
        if (!zap.isEmpty()) {
            List<String> nomes = new ArrayList<>();
            for (Map.Entry<String, List<JSONObject>> e : porConversa(zap)) { if (nomes.size() == 3) break; nomes.add(e.getKey()); }
            partes.add(resumoWhatsapp(zap, false, "no WhatsApp").replaceAll("\\.$", "") + (nomes.size() == 1 ? ", de " : ", mais recentes: ") + String.join(", ", nomes) + ".");
        }
        List<JSONObject> email = novos("email", Math.max(desde, visto.optLong("email", 0)), false);
        if (!email.isEmpty()) partes.add(resumoEmail(email, true));
        List<JSONObject> outros = novos("outros", desde, false);
        if (!outros.isEmpty()) {
            Map<String, List<JSONObject>> porApp = new LinkedHashMap<>();
            for (int k = outros.size() - 1; k >= 0; k--) {
                JSONObject i = outros.get(k);
                String app = i.optString("app_nome", i.optString("app"));
                porApp.computeIfAbsent(app, x -> new ArrayList<>()).add(i);
            }
            List<String> ls = new ArrayList<>();
            for (Map.Entry<String, List<JSONObject>> e : porApp.entrySet()) {
                if (ls.size() == CONVERSAS_NO_RESUMO) break;
                JSONObject ultimo = e.getValue().get(0);
                String t = ultimo.optString("conversa");
                String x = ultimo.optString("texto");
                ls.add(e.getKey() + (e.getValue().size() > 1 ? " (" + e.getValue().size() + ")" : "") + ": "
                        + limpo(t.isEmpty() || t.equals(e.getKey()) ? x : t + ", " + x, 80));
            }
            partes.add("Outros avisos: " + String.join("; ", ls) + (porApp.size() > ls.size() ? "; e mais " + (porApp.size() - ls.size()) + " apps" : "") + ".");
        }
        return partes.isEmpty() ? "Nada novo no celular desde a última vez." : String.join(" ", partes);
    }

    /** Últimas mensagens em texto curto, para dar contexto à conversa com o cérebro. */
    public static String contexto(int limite) {
        List<JSONObject> todos = new ArrayList<>();
        for (String f : new String[]{"whatsapp", "email"}) todos.addAll(ler(f, 6));
        todos.sort(Comparator.comparingLong(Caixa::quando));
        List<String> ls = new ArrayList<>();
        for (int k = Math.max(0, todos.size() - 6); k < todos.size(); k++) {
            JSONObject i = todos.get(k);
            String hora = LocalDateTime.ofInstant(Instant.ofEpochMilli(quando(i)), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM HH:mm"));
            ls.add(hora + " " + (i.optString("fonte").equals("email") ? "e-mail" : "WhatsApp") + ", " + i.optString("titulo") + ": "
                    + limpo(i.optString("fonte").equals("email") ? i.optString("content", i.optString("texto")) : textoDe(i), 80));
        }
        String s = String.join(" | ", ls);
        return s.length() <= limite ? s : s.substring(s.length() - limite);
    }
}
