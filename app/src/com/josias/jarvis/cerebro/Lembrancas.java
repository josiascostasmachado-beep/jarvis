package com.josias.jarvis.cerebro;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** O que a Safira sabe do Josias: fatos que ele contou (gostos, pessoas, rotina, planos, o que sentiu), com data.
 *  <ul>
 *  <li><b>Aprender</b> ({@link #aprender}): depois de cada conversa, os fatos novos saem da fala dele. Com a API (Luna ou
 *      outro provedor) um pedido curto ao modelo separa os fatos; com os modelos do celular, regras simples ("eu gosto
 *      de…", "minha irmã se chama…", "amanhã eu vou…"). Fato repetido não entra de novo.</li>
 *  <li><b>Usar</b> ({@link #paraPrompt}): só as lembranças ligadas ao assunto vão junto da personalidade, num limite de
 *      tamanho que cresce com a intimidade; com intimidade alta ela também lembra de coisas da vida dele fora do assunto.</li>
 *  <li><b>Intimidade</b>: só fato novo de verdade faz a intimidade subir ({@link Personalidade#conhecer}). Fato que
 *      contradiz uma lembrança vira dúvida: ela pergunta com jeito, não acusa; mudança de vida só atualiza a lembrança.</li>
 *  </ul>
 *  Fica cifrado (AES-GCM, chave no Android Keystore) num arquivo da pasta privada do app. */
public final class Lembrancas {
    private Lembrancas() { }

    static final String ARQUIVO = "lembrancas.bin";

    /** Log do Android (fora do celular, nos testes, vai para a saída de erro). */
    private static void aviso(String m) {
        try { android.util.Log.w("Lembrancas", m); } catch (Throwable t) { System.err.println("Lembrancas: " + m); }
    }
    static final String[] TIPOS = {"gosto", "pessoa", "rotina", "plano", "sentimento", "vida"};
    /** Lembranças guardadas no máximo (as menos usadas e mais velhas saem primeiro). */
    static final int MAXIMO = 300;
    static final int TAMANHO_FATO = 160;
    static final double PARECIDO = 0.6;
    /** Dúvidas ficam no prompt por alguns dias e então somem. */
    static final int DIAS_DUVIDA = 3;
    static final int MAX_DUVIDAS = 3;

    // ------------------------------------------------------------------ dados
    public static final class Lembranca {
        public long id;
        public String tipo = "vida", texto = "";
        /** Dia (época, fuso do celular) em que ele contou; e o último dia em que ela usou. */
        public long dia, usado;
        Lembranca() { }
        Lembranca(long id, String tipo, String texto, long dia) { this.id = id; this.tipo = tipo; this.texto = texto; this.dia = dia; this.usado = dia; }
    }

    /** Ele disse algo que não fecha com uma lembrança (pode ser mentira, pode ser engano). */
    static final class Duvida {
        String antes, agora; long dia;
        Duvida(String antes, String agora, long dia) { this.antes = antes; this.agora = agora; this.dia = dia; }
    }

    static final class Caderno {
        final List<Lembranca> itens = new ArrayList<>();
        final List<Duvida> duvidas = new ArrayList<>();
        long proximo = 1;

        Lembranca achar(long id) { for (Lembranca l : itens) if (l.id == id) return l; return null; }

        String json() {
            try {
                JSONArray a = new JSONArray();
                for (Lembranca l : itens) a.put(new JSONObject().put("id", l.id).put("tipo", l.tipo).put("texto", l.texto)
                        .put("dia", l.dia).put("usado", l.usado));
                JSONArray d = new JSONArray();
                for (Duvida u : duvidas) d.put(new JSONObject().put("antes", u.antes).put("agora", u.agora).put("dia", u.dia));
                return new JSONObject().put("v", 1).put("proximo", proximo).put("itens", a).put("duvidas", d).toString();
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }

        static Caderno de(String json) {
            Caderno c = new Caderno();
            if (json == null || json.trim().isEmpty()) return c;
            try {
                JSONObject o = new JSONObject(json);
                c.proximo = o.optLong("proximo", 1);
                JSONArray a = o.optJSONArray("itens");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject j = a.getJSONObject(i);
                    Lembranca l = new Lembranca(j.getLong("id"), j.optString("tipo", "vida"), j.optString("texto"), j.optLong("dia"));
                    l.usado = j.optLong("usado", l.dia);
                    if (!l.texto.isEmpty()) { c.itens.add(l); c.proximo = Math.max(c.proximo, l.id + 1); }
                }
                JSONArray d = o.optJSONArray("duvidas");
                for (int i = 0; d != null && i < d.length(); i++) {
                    JSONObject j = d.getJSONObject(i);
                    c.duvidas.add(new Duvida(j.optString("antes"), j.optString("agora"), j.optLong("dia")));
                }
            } catch (JSONException e) { aviso("caderno ilegível: " + e); }
            return c;
        }
    }

    // ------------------------------------------------------------------ cofre
    /** Cifra o caderno. No app: chave AES no Android Keystore (não sai do aparelho). Nos testes: chave em memória. */
    public interface Cofre {
        byte[] fechar(byte[] claro) throws Exception;
        byte[] abrir(byte[] cifrado) throws Exception;
    }

    static final class CofreKeystore implements Cofre {
        private static final String ALIAS = "jarvis_lembrancas";

        private static SecretKey chave() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            return g.generateKey();
        }

        @Override public byte[] fechar(byte[] claro) throws Exception { return Lembrancas.fechar(chave(), claro); }

        @Override public byte[] abrir(byte[] cifrado) throws Exception { return Lembrancas.abrir(chave(), cifrado); }
    }

    /** "J1" + IV (12 bytes) + texto cifrado com AES-GCM. */
    static byte[] fechar(SecretKey k, byte[] claro) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, k);
        byte[] iv = c.getIV(), ct = c.doFinal(claro);
        byte[] out = new byte[2 + iv.length + ct.length];
        out[0] = 'J'; out[1] = '1';
        System.arraycopy(iv, 0, out, 2, iv.length);
        System.arraycopy(ct, 0, out, 2 + iv.length, ct.length);
        return out;
    }

    static byte[] abrir(SecretKey k, byte[] dados) throws Exception {
        if (dados.length < 2 + 12 + 16 || dados[0] != 'J' || dados[1] != '1') throw new IllegalArgumentException("formato desconhecido");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, dados, 2, 12));
        return c.doFinal(dados, 14, dados.length - 14);
    }

    static Cofre cofre = new CofreKeystore();
    /** Nos testes: onde fica o arquivo (no app, a pasta memory). */
    static File arquivoTeste;
    /** Quem separa os fatos quando a conversa foi pela API (nos testes, uma resposta pronta). */
    static Function<List<JSONObject>, String> modelo = msgs -> Conversa.completar(msgs, 220);

    private static File arquivo() { return arquivoTeste != null ? arquivoTeste : Armazem.memoria(ARQUIVO); }

    private static boolean temOnde() { return arquivoTeste != null || Armazem.contexto() != null; }

    static synchronized Caderno carregar() {
        if (!temOnde()) return new Caderno();
        File f = arquivo();
        if (!f.exists()) return new Caderno();
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            return Caderno.de(new String(cofre.abrir(Armazem.lerTudo(in)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            aviso("não consegui abrir as lembranças: " + e);
            // guarda o arquivo ilegível: a próxima gravação sobrescreveria o caderno cifrado sem volta
            try {
                File ruim = new File(f.getPath() + ".ilegivel");
                if (ruim.exists()) ruim.delete();
                f.renameTo(ruim);
            } catch (Exception ignorada) { }
            return new Caderno();
        }
    }

    static synchronized boolean guardar(Caderno c) {
        if (!temOnde()) return false;
        try { return Armazem.gravar(arquivo(), cofre.fechar(c.json().getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { aviso("não consegui guardar as lembranças: " + e); return false; }
    }

    // ------------------------------------------------------------------ tela (ver, editar, apagar)
    /** Todas, das mais novas para as mais velhas. */
    public static List<Lembranca> todas() {
        List<Lembranca> l = new ArrayList<>(carregar().itens);
        Collections.sort(l, (a, b) -> a.dia != b.dia ? Long.compare(b.dia, a.dia) : Long.compare(b.id, a.id));
        return l;
    }

    public static synchronized boolean editar(long id, String texto) {
        String t = limparFato(texto);
        if (t.isEmpty()) return apagar(id);
        Caderno c = carregar();
        Lembranca l = c.achar(id);
        if (l == null) return false;
        l.texto = t;
        return guardar(c);
    }

    public static synchronized boolean apagar(long id) {
        Caderno c = carregar();
        boolean saiu = c.itens.removeIf(l -> l.id == id);
        return saiu && guardar(c);
    }

    /** Anotada à mão na tela: vale como dita por ele, mas não mexe na intimidade. */
    public static synchronized boolean anotar(String texto) {
        Caderno c = carregar();
        return juntar(c, "vida", texto, Personalidade.hoje()) != null && guardar(c);
    }

    public static synchronized void esquecerTudo() {
        if (!temOnde()) return;
        File f = arquivo();
        if (f.exists() && !f.delete()) guardar(new Caderno());
    }

    /** Para a tela: "contou há 3 dias". */
    public static String quando(long dia) { return quando(dia, Personalidade.hoje()); }

    static String quando(long dia, long hoje) {
        long d = hoje - dia;
        if (d <= 0) return "hoje";
        if (d == 1) return "ontem";
        if (d < 30) return "há " + d + " dias";
        if (d < 60) return "há 1 mês";
        if (d < 365) return "há " + (d / 30) + " meses";
        return d < 730 ? "há 1 ano" : "há " + (d / 365) + " anos";
    }

    // ------------------------------------------------------------------ guardar sem duplicar
    /** Junta um fato ao caderno. Devolve a lembrança nova, ou null se era vazia ou já sabida (a sabida é refrescada). */
    static Lembranca juntar(Caderno c, String tipo, String texto, long hoje) {
        String t = limparFato(texto);
        if (t.length() < 6) return null;
        Set<String> r = radicais(t);
        if (r.isEmpty()) return null;
        for (Lembranca l : c.itens) {
            if (parecido(r, radicais(l.texto))) { l.usado = Math.max(l.usado, hoje); return null; }
        }
        Lembranca l = new Lembranca(c.proximo++, tipoValido(tipo), t, hoje);
        c.itens.add(l);
        podar(c);
        return l;
    }

    /** Passou do máximo: saem as menos usadas (e, empatadas, as mais velhas). */
    static void podar(Caderno c) {
        while (c.itens.size() > MAXIMO) {
            Lembranca pior = c.itens.get(0);
            for (Lembranca l : c.itens) if (l.usado < pior.usado || (l.usado == pior.usado && l.dia < pior.dia)) pior = l;
            c.itens.remove(pior);
        }
    }

    static String tipoValido(String t) {
        String n = Texto.semAcento(t == null ? "" : t.trim());
        for (String tipo : TIPOS) if (tipo.equals(n)) return tipo;
        if (n.startsWith("gost")) return "gosto";
        if (n.startsWith("pesso") || n.startsWith("famil")) return "pessoa";
        if (n.startsWith("plan")) return "plano";
        if (n.startsWith("sent")) return "sentimento";
        if (n.startsWith("rotin") || n.startsWith("trab") || n.startsWith("estud")) return "rotina";
        return "vida";
    }

    static String limparFato(String t) {
        if (t == null) return "";
        t = t.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        t = t.replaceAll("^[-*•\\d.)\\s]+", "").replaceAll("[\\s;,]+$", "");
        if (t.length() > TAMANHO_FATO) t = t.substring(0, TAMANHO_FATO).replaceAll("\\s+\\S*$", "") + "…";
        if (!t.isEmpty() && !t.endsWith(".") && !t.endsWith("…") && !t.endsWith("!") && !t.endsWith("?")) t += ".";
        return t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    // ------------------------------------------------------------------ palavras
    private static final Set<String> VAZIAS = new HashSet<>(Arrays.asList(
            "que", "com", "para", "pra", "pro", "por", "uma", "uns", "umas", "dos", "das", "nos", "nas", "num", "numa",
            "ele", "ela", "eles", "elas", "seu", "sua", "seus", "suas", "meu", "minha", "meus", "minhas", "esse", "essa",
            "isso", "este", "esta", "isto", "aquele", "aquela", "aquilo", "mas", "mais", "muito", "muita", "bem", "ser",
            "ter", "tem", "tinha", "foi", "era", "sou", "esta", "estou", "estava", "voce", "vc", "como", "quando", "onde",
            "qual", "quem", "porque", "pois", "nao", "sim", "tambem", "ainda", "agora", "hoje", "ja", "so", "tudo", "nada",
            "josias", "safira", "jarvis", "sobre", "dele", "dela", "aqui", "ali", "la", "entao", "vai", "vou", "fazer", "faz",
            "gosta", "gosto", "gostar", "acha", "acho", "disse", "contou", "falou", "fala", "sabe", "sei", "quer", "quero"));

    /** Radicais (5 primeiras letras) das palavras que dizem algo, sem acento. */
    static Set<String> radicais(String t) {
        Set<String> s = new HashSet<>();
        for (String p : Texto.normalizar(t == null ? "" : t).split(" ")) {
            if (p.length() < 3 || VAZIAS.contains(p)) continue;
            s.add(p.length() > 5 ? p.substring(0, 5) : p);
        }
        return s;
    }

    private static boolean parecido(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        int comum = 0;
        for (String p : a) if (b.contains(p)) comum++;
        if (comum == Math.min(a.size(), b.size()) && Math.min(a.size(), b.size()) >= 3) return true;  // um contém o outro
        return comum / (double) (a.size() + b.size() - comum) >= PARECIDO;
    }

    // ------------------------------------------------------------------ usar na conversa
    /** Quanto de lembrança cabe no prompt: cresce com a intimidade; menor nos modelos do celular (contexto curto). */
    static int orcamento(int intimidade, boolean local) {
        int c = Math.max(120, Math.min(800, 250 + intimidade / 2));
        return local ? Math.min(c / 2, 300) : c;
    }

    static int maxItens(int intimidade) { return Math.max(2, Math.min(14, 3 + intimidade / 90)); }

    /** O trecho do prompt com o que ela sabe dele que interessa agora ("" se nada). Marca as usadas. */
    public static synchronized String paraPrompt(String assunto, int intimidade, boolean local) {
        if (!temOnde()) return "";
        Caderno c = carregar();
        long hoje = Personalidade.hoje();
        List<Lembranca> escolhidas = escolher(c, assunto, intimidade, local, hoje);
        List<Duvida> duvidas = duvidasVivas(c, hoje);
        if (escolhidas.isEmpty() && duvidas.isEmpty()) return "";
        boolean mudou = false;
        for (Lembranca l : escolhidas) if (l.usado != hoje) { l.usado = hoje; mudou = true; }
        if (mudou) guardar(c);
        return texto(escolhidas, duvidas, hoje);
    }

    static String texto(List<Lembranca> escolhidas, List<Duvida> duvidas, long hoje) {
        StringBuilder sb = new StringBuilder();
        if (!escolhidas.isEmpty()) {
            sb.append("O que você sabe do Josias, porque ele te contou (lembre como quem conhece ele, sem recitar nem listar; "
                    + "use só se vier ao caso; o que é antigo pode ter mudado):");
            for (Lembranca l : escolhidas) sb.append("\n- ").append(l.texto).append(" (contou ").append(quando(l.dia, hoje)).append(")");
        }
        if (!duvidas.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("Uma coisa não fechou: ");
            for (int i = 0; i < duvidas.size(); i++) {
                Duvida d = duvidas.get(i);
                if (i > 0) sb.append(" E também: ");
                sb.append("antes ele te disse \"").append(d.antes).append("\", mas depois disse \"").append(d.agora).append("\".");
            }
            sb.append(" Se vier ao caso, pergunte com jeito, sem acusar: pode ser engano ou a vida que mudou.");
        }
        return sb.toString();
    }

    /** As lembranças ligadas ao assunto, mais as da vida dele que ela lembraria de cabeça (planos recentes e, com
     *  intimidade, o que é mais importante e mais usado), até o orçamento. */
    static List<Lembranca> escolher(Caderno c, String assunto, int intimidade, boolean local, long hoje) {
        int limite = orcamento(intimidade, local), max = maxItens(intimidade);
        Set<String> q = radicais(assunto);
        List<Object[]> pontos = new ArrayList<>();
        for (Lembranca l : c.itens) {
            int comum = 0;
            for (String p : radicais(l.texto)) if (q.contains(p)) comum++;
            double s;
            if (comum > 0) s = 100 + comum * 20;
            else if ("plano".equals(l.tipo) && hoje - l.dia <= 3) s = 60;        // "amanhã tenho prova": no dia seguinte ela lembra
            else if (intimidade >= 150 && ("pessoa".equals(l.tipo) || "gosto".equals(l.tipo))) s = 20;
            else if (intimidade >= 400) s = 10;
            else continue;
            s -= Math.min(30, (hoje - l.dia) / 10.0);                              // o recente pesa mais
            s += Math.min(10, Math.max(0, 10 - (hoje - l.usado)));                 // e o que ela usou há pouco
            pontos.add(new Object[]{s, l});
        }
        Collections.sort(pontos, (a, b) -> Double.compare((Double) b[0], (Double) a[0]));
        List<Lembranca> out = new ArrayList<>();
        int usado = 0;
        for (Object[] p : pontos) {
            Lembranca l = (Lembranca) p[1];
            int t = l.texto.length() + 16;
            if (usado + t > limite) continue;
            out.add(l);
            usado += t;
            if (out.size() >= max) break;
        }
        return out;
    }

    static List<Duvida> duvidasVivas(Caderno c, long hoje) {
        List<Duvida> v = new ArrayList<>();
        for (Duvida d : c.duvidas) if (hoje - d.dia <= DIAS_DUVIDA) v.add(d);
        return v;
    }

    // ------------------------------------------------------------------ aprender
    /** Depois de responder, num fio separado: separa os fatos novos, guarda e, se aprendeu algo, a intimidade sobe. */
    public static void aprenderDepois(String pergunta, String resposta, String quemRespondeu) {
        if (Armazem.contexto() == null || pergunta == null || !Identidade.safira()) return;  // o Jarvis original não guarda fatos
        Thread t = new Thread(() -> {
            try {
                int novos = aprender(pergunta, resposta, quemRespondeu != null && quemRespondeu.startsWith("api:"), Personalidade.hoje());
                if (novos > 0) Personalidade.conhecer();
            } catch (Throwable e) { aviso("aprender: " + e); }
        }, "jarvis-lembrancas");
        t.setDaemon(true);
        t.start();
    }

    /** Separa e guarda os fatos novos desta fala. Devolve quantos entraram. O pedido ao modelo fica fora da trava,
     *  para a tela não esperar a rede. */
    static int aprender(String pergunta, String resposta, boolean api, long hoje) {
        String fala = pergunta.trim();
        if (fala.length() < 12) return 0;
        String r = null;
        List<Lembranca> relacionadas = Collections.emptyList();
        if (api) {
            relacionadas = escolher(carregar(), fala, 1000, false, hoje);
            r = modelo.apply(pedidoExtracao(fala, resposta, relacionadas, hoje));
        }
        synchronized (Lembrancas.class) {
            Caderno c = carregar();
            List<String[]> fatos = r == null ? null : lerExtracao(r, c, relacionadas, hoje);
            if (fatos == null) fatos = extrairSimples(fala);
            int novos = 0;
            for (String[] f : fatos) if (juntar(c, f[0], f[1], hoje) != null) novos++;
            c.duvidas.removeIf(d -> hoje - d.dia > DIAS_DUVIDA);
            while (c.duvidas.size() > MAX_DUVIDAS) c.duvidas.remove(0);
            guardar(c);
            return novos;
        }
    }

    static final String SISTEMA_EXTRACAO = "Você anota fatos sobre o Josias a partir do que ele disse numa conversa com a Safira. "
            + "Anote só o que ele contou sobre ele mesmo nesta fala e é verdade para ele: gostos, pessoas da vida dele (com nome e "
            + "relação), rotina, trabalho, estudo, planos com data, o que ele sentiu. Não invente nem deduza; ignore pedidos e "
            + "comandos ao celular, perguntas, piadas, hipóteses, o que a Safira disse e o que já está nas lembranças. "
            + "Uma linha por fato, curta, em terceira pessoa, no formato tipo: fato, com tipo entre gosto, pessoa, rotina, plano, "
            + "sentimento, vida. Plano e sentimento levam a data dita (\"amanhã\", \"sábado\"). "
            + "Se o que ele disse contradiz uma lembrança numerada: se a vida dele mudou (mudou de emprego, terminou, mudou de "
            + "gosto), escreva muda N: fato novo; se as duas coisas não podem ser verdade ao mesmo tempo, escreva duvida N: o que "
            + "ele disse agora. Se não houver nada para anotar, escreva só NADA.";

    private static final String[] SEMANA = {"quinta", "sexta", "sábado", "domingo", "segunda", "terça", "quarta"};

    /** "15/12/2026, segunda" (dia da época no fuso do celular). */
    static String data(long dia) {
        java.time.LocalDate d = java.time.LocalDate.ofEpochDay(dia);
        return String.format(Locale.ROOT, "%02d/%02d/%d, %s", d.getDayOfMonth(), d.getMonthValue(), d.getYear(), SEMANA[(int) Math.floorMod(dia, 7L)]);
    }

    static List<JSONObject> pedidoExtracao(String fala, String resposta, List<Lembranca> relacionadas, long hoje) {
        StringBuilder u = new StringBuilder("Hoje é ").append(data(hoje)).append(". Escreva datas de planos como dia/mês.\n\n");
        if (!relacionadas.isEmpty()) {
            u.append("Lembranças:\n");
            for (int i = 0; i < relacionadas.size(); i++) u.append(i + 1).append(". ").append(relacionadas.get(i).texto).append('\n');
            u.append('\n');
        }
        u.append("Josias disse: ").append(Texto.cortar(fala, 1200));
        if (resposta != null && !resposta.isEmpty()) u.append("\nSafira respondeu: ").append(Texto.cortar(resposta, 300));
        List<JSONObject> m = new ArrayList<>();
        m.add(Conversa.msg("system", SISTEMA_EXTRACAO));
        m.add(Conversa.msg("user", u.toString()));
        return m;
    }

    private static final Pattern LINHA = Pattern.compile("^\\s*(?:[-*•]|\\d+[.)])?\\s*([\\p{L}]+)(?:\\s+(\\d+))?\\s*:\\s*(.+)$");

    /** Lê a resposta do modelo: fatos novos ({tipo, texto}); "muda N" troca a lembrança; "duvida N" guarda a dúvida.
     *  null se a resposta não está no formato (aí vale a extração simples). */
    static List<String[]> lerExtracao(String r, Caderno c, List<Lembranca> relacionadas, long hoje) {
        List<String[]> out = new ArrayList<>();
        String limpo = r.replaceAll("(?s)<think>.*?</think>", "").trim();
        if (Texto.normalizar(limpo).equals("nada") || Texto.normalizar(limpo).startsWith("nada ")) return out;
        boolean entendeu = false;
        for (String linha : limpo.split("\n")) {
            Matcher m = LINHA.matcher(linha.replace("**", ""));
            if (!m.find()) continue;
            String chave = Texto.semAcento(m.group(1)), fato = m.group(3).trim();
            int n = m.group(2) == null ? -1 : Integer.parseInt(m.group(2)) - 1;
            Lembranca alvo = n >= 0 && n < relacionadas.size() ? relacionadas.get(n) : null;
            if (chave.equals("muda")) {
                entendeu = true;
                Lembranca atual = alvo == null ? null : c.achar(alvo.id);
                String t = limparFato(fato);
                if (atual != null && !t.isEmpty()) { atual.texto = t; atual.dia = hoje; atual.usado = hoje; }
                else if (alvo == null) out.add(new String[]{"vida", fato});
            } else if (chave.equals("duvida")) {
                entendeu = true;
                if (alvo != null) c.duvidas.add(new Duvida(semPonto(alvo.texto), semPonto(limparFato(fato)), hoje));
            } else if (Arrays.asList(TIPOS).contains(chave) || chave.equals("fato")) {
                entendeu = true;
                out.add(new String[]{chave, fato});
            }
        }
        return entendeu ? out : null;
    }

    private static String semPonto(String t) { return t.replaceAll("[.…]+$", ""); }

    // ------------------------------------------------------------------ extração simples (modelos do celular)
    private static final String FIM = "([^.!?;,\\n]{2,60}?)(?=\\s+(?:e|mas|porque|pq|só que|so que)\\s|[.!?;,\\n]|$)";
    private static final Pattern GOSTO = Pattern.compile(
            "\\b(?:eu\\s+)?(n[ãa]o\\s+)?(?<!(?<!\\p{L})(?:te|me|o)\\s)(gosto|adoro|amo|curto|odeio|detesto)\\s+(?:muito\\s+|demais\\s+|mesmo\\s+)?(?:de\\s+|do\\s+|da\\s+|dos\\s+|das\\s+)?" + FIM,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PESSOA = Pattern.compile(
            "\\b(?i:(meu|minha)\\s+(pai|m[ãa]e|irm[ãa]o|irm[ãa]|namorad[ao]|noiv[ao]|espos[ao]|marido|mulher|filh[ao]|amig[ao]|melhor amig[ao]|"
                    + "chefe|patr[ãa]o|cachorr[ao]|gat[ao]|cachorrinh[ao]|v[óô]|av[óô]|tio|tia|prim[ao]|sobrinh[ao]|colega|professor[a]?)"
                    + "\\s+(?:se\\s+chama|chama|[ée]\\s+o|[ée]\\s+a)\\s+)([\\p{Lu}][\\p{L}]+(?:\\s+[\\p{Lu}][\\p{L}]+)?)",
            Pattern.UNICODE_CASE);
    private static final Pattern VIDA = Pattern.compile(
            "\\beu\\s+(moro|trabalho|estudo|fa[çc]o faculdade de|fa[çc]o curso de|treino|jogo|toco)\\s+(?:em\\s+|na\\s+|no\\s+|como\\s+|de\\s+)?" + FIM,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PLANO = Pattern.compile(
            "\\b(amanh[ãa]|depois de amanh[ãa]|hoje [àa] noite|semana que vem|m[êe]s que vem|no fim de semana|s[áa]bado|domingo|"
                    + "segunda|ter[çc]a|quarta|quinta|sexta)\\s+(?:eu\\s+)?(vou|tenho|preciso)\\s+" + FIM,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SENTIMENTO = Pattern.compile(
            "\\b(?:eu\\s+)?(?:t[ôo]|to|estou|fiquei|me sinto|me senti|ando)\\s+(?:muito\\s+|meio\\s+|t[ãa]o\\s+|bem\\s+)?"
                    + "(triste|feliz|cansad[oa]|estressad[oa]|ansios[oa]|preocupad[oa]|animad[oa]|chatead[oa]|sozinh[oa]|"
                    + "doente|nervos[oa]|com saudade[^.!?,]{0,30}|com raiva[^.!?,]{0,30}|apaixonad[oa][^.!?,]{0,30})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ANIVERSARIO = Pattern.compile(
            "\\bmeu anivers[áa]rio [ée] (?:dia |no dia |em )?([0-9]{1,2}(?: de [\\p{L}]+|/[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static String terceira(String verbo) {
        switch (Texto.semAcento(verbo.toLowerCase(Locale.ROOT))) {
            case "gosto": return "gosta de";
            case "adoro": return "adora";
            case "amo": return "ama";
            case "curto": return "curte";
            case "odeio": return "odeia";
            case "detesto": return "detesta";
            case "moro": return "mora em";
            case "trabalho": return "trabalha";
            case "estudo": return "estuda";
            case "treino": return "treina";
            case "jogo": return "joga";
            case "toco": return "toca";
            case "vou": return "vai";
            case "tenho": return "tem";
            case "preciso": return "precisa";
            default:
                String v = Texto.semAcento(verbo.toLowerCase(Locale.ROOT));
                if (v.startsWith("faco faculdade")) return "faz faculdade de";
                if (v.startsWith("faco curso")) return "faz curso de";
                return verbo;
        }
    }

    /** Extração por regras, sem modelo: só frases claras em primeira pessoa. Pergunta não conta. */
    static List<String[]> extrairSimples(String fala) {
        List<String[]> out = new ArrayList<>();
        for (String frase : fala.split("(?<=[.!?\\n])")) {
            String f = frase.trim();
            if (f.isEmpty() || f.endsWith("?")) continue;
            if (Pattern.compile("\\b(se eu|e se|imagina|finge|fingir|hipotese|hipótese)\\b", Pattern.CASE_INSENSITIVE).matcher(f).find()) continue;
            Matcher m = GOSTO.matcher(f);
            while (m.find()) {
                String alvo = m.group(3).trim();
                String n = Texto.normalizar(alvo);
                if (n.matches("(voce|vc|te|tu|isso|disso|quando.*|que .*)") || n.contains("safira") || n.contains("voce")) continue;  // é sobre ela  // fala sobre ela, não sobre ele
                String verbo = terceira(m.group(2));
                if (m.group(1) != null) verbo = "não " + (verbo.startsWith("gosta") ? "gosta de" : verbo);
                out.add(new String[]{"gosto", "Josias " + verbo + " " + alvo});
            }
            m = PESSOA.matcher(f);
            while (m.find()) out.add(new String[]{"pessoa", (m.group(1).equalsIgnoreCase("meu") ? "O " : "A ") + m.group(2).toLowerCase(Locale.ROOT) + " do Josias se chama " + m.group(3)});
            m = VIDA.matcher(f);
            while (m.find()) out.add(new String[]{"rotina", "Josias " + terceira(m.group(1)) + " " + m.group(2).trim()});
            m = PLANO.matcher(f);
            while (m.find()) out.add(new String[]{"plano", "Josias " + terceira(m.group(2)) + " " + m.group(3).trim() + " " + m.group(1).toLowerCase(Locale.ROOT)});
            m = SENTIMENTO.matcher(f);
            while (m.find()) out.add(new String[]{"sentimento", "Josias estava " + m.group(1).trim()});
            m = ANIVERSARIO.matcher(f);
            while (m.find()) out.add(new String[]{"vida", "O aniversário do Josias é dia " + m.group(1)});
        }
        return out;
    }
}
