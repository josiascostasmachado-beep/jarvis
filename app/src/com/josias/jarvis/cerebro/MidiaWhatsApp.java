package com.josias.jarvis.cerebro;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Áudios e fotos do WhatsApp: a notificação só diz "🎤 Mensagem de voz (0:12)" ou "📷 Foto". Aqui o Jarvis acha o
 * arquivo que o WhatsApp baixou (Android/media/com.whatsapp/WhatsApp/Media), transcreve o áudio ou descreve a foto
 * pela API e guarda o resultado em memory/coletas/midia.json, ligado ao id da mensagem na caixa.
 *
 * O arquivo é achado pela hora (o WhatsApp baixa logo depois da notificação) e, no áudio, também pela duração que a
 * notificação mostra. Precisa do "Acesso a todos os arquivos" liberado para o Jarvis (ver {@link #podeLer()}).
 * Conversa particular: entende assim que chega, em segundo plano. Grupo: só quando o Jorge pede o resumo ou a conversa
 * (para não gastar a API com todo áudio de grupo).
 */
public final class MidiaWhatsApp {
    private MidiaWhatsApp() { }

    /** Quem entende os arquivos. No celular, {@link ApiMidia}; nos testes, um falso. */
    public interface Ia {
        String transcrever(File audio) throws Exception;
        String descrever(File imagem, String legenda) throws Exception;
    }

    static volatile Ia ia;
    /** Só para os testes: pasta no lugar do armazenamento do celular. */
    static File raizTeste;

    static final long ANTES_MS = 2 * 60_000L, DEPOIS_MS = 20 * 60_000L;
    static final int MAX_POR_VEZ = 6;
    static final int MAX_TENTATIVAS = 3;
    static final String TAG = "MidiaWhatsApp";

    private static final Pattern EMOJI_AUDIO = Pattern.compile("^(?:\\x{1F3A4}|\\x{1F399})\\x{FE0F}?\\s*");
    private static final Pattern EMOJI_FOTO = Pattern.compile("^(?:\\x{1F4F7}|\\x{1F5BC})\\x{FE0F}?\\s*");
    private static final Pattern SO_AUDIO = Pattern.compile("^(?:mensagem de voz|voice message|audio)(?:\\s*\\(\\d{1,2}:\\d{2}\\))?$");
    private static final Pattern SO_FOTO = Pattern.compile("^(?:foto|photo|imagem|image)$");
    private static final Pattern DURACAO = Pattern.compile("\\((\\d{1,2}):(\\d{2})\\)");

    // ------------------------------------------------------------------ o que é mídia
    /** "audio", "foto" ou null (texto comum, vídeo, documento...). Só WhatsApp, só mensagem recebida. */
    public static String tipo(JSONObject item) {
        if (!"whatsapp".equals(item.optString("fonte")) || Caixa.VOCE.equals(item.optString("remetente"))) return null;
        String t = item.optString("texto").trim();
        if (EMOJI_AUDIO.matcher(t).find() || SO_AUDIO.matcher(Texto.normalizar(t)).find()) return "audio";
        if (EMOJI_FOTO.matcher(t).find() || SO_FOTO.matcher(Texto.normalizar(t)).find()) return "foto";
        return null;
    }

    /** Duração mostrada na notificação, em segundos ("(0:12)" = 12), ou -1. */
    static int duracaoDita(String texto) {
        Matcher m = DURACAO.matcher(texto);
        return m.find() ? Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) : -1;
    }

    /** O texto que veio junto da foto ("📷 olha o orçamento" = "olha o orçamento"). */
    static String legenda(String texto) {
        String s = EMOJI_FOTO.matcher(texto.trim()).replaceFirst("").trim();
        return SO_FOTO.matcher(Texto.normalizar(s)).find() ? "" : s;
    }

    // ------------------------------------------------------------------ permissão e pastas
    /** O Jarvis consegue ler a pasta de mídia do WhatsApp? (Android 11+: "Acesso a todos os arquivos"). */
    public static boolean podeLer() {
        if (raizTeste != null) return true;
        if (android.os.Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
        return true;
    }

    public static final String SEM_API = "Para eu ouvir os áudios e ver as fotos, escolha uma API na tela do Jarvis.";

    /** Dá para entender agora? (tem API e permissão). Checa a API antes: sem ela, nem pergunta ao Android. */
    static boolean pronto() { return motivo() == null; }

    /** Por que não dá para entender as mídias agora, ou null se dá. */
    public static String motivo() {
        if (ia == null && ApiMidia.config() == null) return SEM_API;
        return podeLer() ? null : SEM_PERMISSAO;
    }

    public static final String SEM_PERMISSAO = "Para eu ouvir os áudios e ver as fotos, libere o acesso a todos os arquivos para o Jarvis, na tela do app.";

    private static File armazenamento() {
        return raizTeste != null ? raizTeste : android.os.Environment.getExternalStorageDirectory();
    }

    /** Pastas onde o WhatsApp guarda esse tipo de arquivo (o novo, em Android/media, e o antigo, na raiz). */
    static List<File> pastas(String pacote, String tipo) {
        String nome = "com.whatsapp.w4b".equals(pacote) ? "WhatsApp Business" : "WhatsApp";
        String sub = nome + (tipo.equals("audio") ? " Voice Notes" : " Images");
        File ext = armazenamento();
        List<File> out = new ArrayList<>();
        for (File base : new File[]{new File(ext, "Android/media/" + (pacote.isEmpty() ? "com.whatsapp" : pacote) + "/" + nome + "/Media"),
                new File(ext, nome + "/Media")}) {
            File d = new File(base, sub);
            if (d.isDirectory()) out.add(d);
        }
        return out;
    }

    private static boolean extensaoCerta(String nome, String tipo) {
        String n = nome.toLowerCase();
        if (tipo.equals("audio")) return n.endsWith(".opus") || n.endsWith(".ogg") || n.endsWith(".m4a") || n.endsWith(".aac");
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp");
    }

    /** Arquivos do tipo, sem as pastas Sent/Private (o que o próprio Jorge mandou). Áudios ficam em subpastas por semana. */
    private static void listar(File d, String tipo, int prof, List<File> out) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                String n = f.getName();
                if (prof == 0 && !n.equalsIgnoreCase("Sent") && !n.equalsIgnoreCase("Private")) listar(f, tipo, prof + 1, out);
            } else if (extensaoCerta(f.getName(), tipo)) out.add(f);
        }
    }

    /** O arquivo dessa mensagem: o mais perto da hora da notificação, ainda não usado e, no áudio, com a duração certa. */
    static File acharArquivo(JSONObject item, String tipo, Set<String> usados) {
        long quando = item.optLong("quando", item.optLong("when", 0));
        if (quando <= 0) return null;
        int dur = tipo.equals("audio") ? duracaoDita(item.optString("texto")) : -1;
        File melhor = null; long melhorDist = Long.MAX_VALUE;
        for (File d : pastas(item.optString("app", "com.whatsapp"), tipo)) {
            List<File> fs = new ArrayList<>();
            listar(d, tipo, 0, fs);
            for (File f : fs) {
                if (usados.contains(f.getAbsolutePath())) continue;
                long m = f.lastModified();
                if (m < quando - ANTES_MS || m > quando + DEPOIS_MS) continue;
                if (dur >= 0) {
                    double real = duracaoOgg(f);
                    if (real >= 0 && Math.abs(real - dur) > 1.6) continue;
                }
                long dist = Math.abs(m - quando);
                if (dist < melhorDist) { melhor = f; melhorDist = dist; }
            }
        }
        return melhor;
    }

    /** Duração de um Ogg/Opus pela última página (granule / 48000). -1 se não der para ler. */
    static double duracaoOgg(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long tam = r.length();
            int n = (int) Math.min(tam, 65536);
            byte[] b = new byte[n];
            r.seek(tam - n);
            r.readFully(b);
            for (int i = n - 27; i >= 0; i--) {
                if (b[i] == 'O' && b[i + 1] == 'g' && b[i + 2] == 'g' && b[i + 3] == 'S') {
                    long g = 0;
                    for (int k = 7; k >= 0; k--) g = (g << 8) | (b[i + 6 + k] & 0xFF);
                    return g <= 0 ? -1 : g / 48000.0;
                }
            }
        } catch (Exception e) { /* não é Ogg */ }
        return -1;
    }

    // ------------------------------------------------------------------ anotações (o que cada mídia diz)
    private static File arquivoAnotacoes() {
        if (Caixa.dirTeste != null) { Caixa.dirTeste.mkdirs(); return new File(Caixa.dirTeste, "midia.json"); }
        return new File(Armazem.pasta("memory/coletas"), "midia.json");
    }

    private static JSONObject anotacoes;

    private static synchronized JSONObject anotacoes() {
        if (anotacoes != null) return anotacoes;
        File f = arquivoAnotacoes();
        String t = f.exists() ? Armazem.ler(f) : null;
        try { anotacoes = t == null || t.isEmpty() ? new JSONObject() : new JSONObject(t); }
        catch (JSONException e) { anotacoes = new JSONObject(); }
        return anotacoes;
    }

    private static synchronized void guardar(String id, JSONObject a) {
        try {
            JSONObject todas = anotacoes();
            todas.put(id, a);
            if (todas.length() > 600) {  // guarda só as mais recentes
                List<String> ids = new ArrayList<>();
                for (java.util.Iterator<String> it = todas.keys(); it.hasNext(); ) ids.add(it.next());
                ids.sort((x, y) -> Long.compare(todas.optJSONObject(x).optLong("em"), todas.optJSONObject(y).optLong("em")));
                for (int k = 0; k < ids.size() - 500; k++) todas.remove(ids.get(k));
            }
            Armazem.gravar(arquivoAnotacoes(), todas.toString());
        } catch (JSONException e) { Log.w(TAG, "guardar: " + e); }
    }

    /** Só para os testes: esquece o que está na memória do processo. */
    static synchronized void reiniciar() { anotacoes = null; }

    /** O que a mídia diz ("[áudio] ..." / "[foto] ..."), ou null se ainda não foi entendida. */
    public static synchronized String anotacao(String id) {
        JSONObject a = id == null ? null : anotacoes().optJSONObject(id);
        if (a == null || a.optString("texto").isEmpty()) return null;
        return ("audio".equals(a.optString("tipo")) ? "[áudio] " : "[foto] ") + a.optString("texto");
    }

    private static synchronized Set<String> usados() {
        Set<String> s = new HashSet<>();
        JSONObject todas = anotacoes();
        for (java.util.Iterator<String> it = todas.keys(); it.hasNext(); ) {
            String arq = todas.optJSONObject(it.next()).optString("arquivo");
            if (!arq.isEmpty()) s.add(arq);
        }
        return s;
    }

    private static synchronized int tentativas(String id) {
        JSONObject a = anotacoes().optJSONObject(id);
        return a == null ? 0 : a.optInt("tentativas");
    }

    // ------------------------------------------------------------------ entender
    private static final Object UM_POR_VEZ = new Object();

    private static Ia quemEntende() { return ia != null ? ia : new ApiMidia(); }

    /** Entende uma mídia (acha o arquivo e manda para a API). Devolve a anotação, ou null se não deu agora. */
    public static String entender(JSONObject item) {
        String tipo = tipo(item), id = item.optString("id");
        if (tipo == null || id.isEmpty()) return null;
        synchronized (UM_POR_VEZ) {
            String ja = anotacao(id);
            if (ja != null) return ja;
            if (!pronto() || tentativas(id) >= MAX_TENTATIVAS) return null;
            File f = acharArquivo(item, tipo, usados());
            if (f == null) {  // ainda baixando conta só depois da janela; depois disso é tentativa perdida
                long quando = item.optLong("quando", item.optLong("when", 0));
                if (System.currentTimeMillis() > quando + DEPOIS_MS) contarTentativa(id, tipo, "arquivo não achado");
                return null;
            }
            String texto;
            try {
                texto = tipo.equals("audio") ? quemEntende().transcrever(f) : quemEntende().descrever(f, legenda(item.optString("texto")));
            } catch (Exception e) {
                Log.w(TAG, "entender " + f.getName() + ": " + e);
                contarTentativa(id, tipo, String.valueOf(e.getMessage()));
                return null;
            }
            if (texto == null || texto.trim().isEmpty()) {
                if (tipo.equals("audio")) texto = "(sem fala que eu consiga entender)";
                else { contarTentativa(id, tipo, "resposta vazia"); return null; }
            }
            String leg = tipo.equals("foto") ? legenda(item.optString("texto")) : "";
            try {
                guardar(id, new JSONObject().put("tipo", tipo).put("arquivo", f.getAbsolutePath())
                        .put("texto", texto.replaceAll("\\s+", " ").trim() + (leg.isEmpty() ? "" : " Legenda: " + leg))
                        .put("em", System.currentTimeMillis()));
            } catch (JSONException e) { return null; }
            return anotacao(id);
        }
    }

    private static void contarTentativa(String id, String tipo, String erro) {
        try {
            JSONObject a = anotacoes().optJSONObject(id);
            if (a == null) a = new JSONObject().put("tipo", tipo);
            guardar(id, a.put("tentativas", a.optInt("tentativas") + 1).put("erro", erro).put("em", System.currentTimeMillis()));
        } catch (JSONException e) { /* sem registro: tenta de novo depois */ }
    }

    /** Entende as mídias ainda pendentes da lista (as mais novas primeiro), até {@code prazoMs} ou {@link #MAX_POR_VEZ}.
     *  Devolve quantas ficaram sem entender. */
    public static int entenderPendentes(List<JSONObject> itens, long prazoMs) {
        long fim = System.currentTimeMillis() + prazoMs;
        int feitas = 0, faltam = 0;
        boolean pronto = pronto();
        for (int k = itens.size() - 1; k >= 0; k--) {
            JSONObject i = itens.get(k);
            if (tipo(i) == null || anotacao(i.optString("id")) != null) continue;
            if (!pronto || feitas >= MAX_POR_VEZ || System.currentTimeMillis() > fim) { faltam++; continue; }
            feitas++;
            if (entender(i) == null) faltam++;
        }
        return faltam;
    }

    // ------------------------------------------------------------------ em segundo plano
    private static ScheduledExecutorService agenda;

    private static synchronized ScheduledExecutorService agenda() {
        if (agenda == null) agenda = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "jarvis-midia"); t.setDaemon(true); return t;
        });
        return agenda;
    }

    /** Chamado quando uma mensagem nova entra na caixa: áudio ou foto de conversa particular é entendido logo
     *  (dá tempo do WhatsApp baixar o arquivo). Grupo fica para quando o Jorge pedir. */
    public static void chegou(JSONObject item) {
        if (tipo(item) == null || item.optBoolean("grupo") || !pronto()) return;
        final JSONObject copia;
        try { copia = new JSONObject(item.toString()); } catch (JSONException e) { return; }
        for (long s : new long[]{15, 75, 240}) {
            agenda().schedule(() -> {
                try { if (anotacao(copia.optString("id")) == null) entender(copia); }
                catch (Throwable t) { Log.w(TAG, "segundo plano: " + t); }
            }, s, TimeUnit.SECONDS);
        }
    }
}
