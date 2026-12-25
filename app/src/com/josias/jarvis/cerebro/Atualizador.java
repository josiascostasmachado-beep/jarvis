package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** O Jarvis se atualiza pela Release "apk-mais-recente" do repositório (o GitHub Actions publica lá o APK da main).
 *
 *  <p>Esta parte é Java puro (testada fora do celular): ler a Release, decidir se é mais nova que a instalada, baixar o
 *  APK conferindo tamanho e sha256, e comparar as chaves de assinatura. A parte do Android (token cifrado, instalar pela
 *  depuração sem fio, aviso) fica em {@code com.josias.jarvis.Atualizacao}.
 *
 *  <p>O repositório é privado: o Jorge cola no app um token do GitHub só de leitura e só deste repositório
 *  (fine-grained, "Contents: Read-only"). Ele fica cifrado no Android Keystore e nunca vai para o GitHub.
 *
 *  <p>Nunca instala sem o toque do Jorge: por voz, o pedido vai para o cartão de {@link Confirmacao} (só o botão
 *  "Confirmar" vale); na tela do app, o botão "Instalar". */
public final class Atualizador {
    public static final String REPO = "josiascostasmachado-beep/jarvis";
    public static final String TAG_RELEASE = "apk-mais-recente";
    public static final String ARQUIVO = "jarvis.apk";
    public static final long TAMANHO_MAX = 300L * 1024 * 1024;
    /** Os testes trocam pelo servidor de mentira. */
    static String api = "https://api.github.com";
    static boolean aceitarLocal = false;

    private Atualizador() { }

    /** O que a Release oferece. */
    /** Identifica a versão já avisada. O commit pode vir vazio (Release criada sem alvo): aí vale a hora e o versionCode,
     *  senão "" igual a "" fazia o aviso de versão nova nunca aparecer. */
    public static String chaveDeAviso(Release r) {
        return r.commit != null && !r.commit.isEmpty() ? r.commit : "v" + r.versionCode + "@" + r.publicadaMs;
    }

    public static final class Release {
        public final String commit, urlAsset, sha256;
        public final long publicadaMs, versionCode, tamanho;
        Release(String commit, long publicadaMs, long versionCode, String urlAsset, long tamanho, String sha256) {
            this.commit = commit; this.publicadaMs = publicadaMs; this.versionCode = versionCode;
            this.urlAsset = urlAsset; this.tamanho = tamanho; this.sha256 = sha256;
        }
        public String curto() { return commit.length() > 7 ? commit.substring(0, 7) : commit; }
        /** "commit abc1234, de 15/12 10:30" (hora local do celular). */
        public String descricao() {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM HH:mm", new Locale("pt", "BR"));
            return "commit " + curto() + (publicadaMs > 0 ? ", de " + f.format(new java.util.Date(publicadaMs)) : "");
        }
    }

    /** A versão instalada (assets/versao.txt, gravado pelo build.sh, e o versionCode do pacote). */
    public static final class Versao {
        public final String commit;
        public final long compiladaMs, versionCode;
        public Versao(String commit, long compiladaMs, long versionCode) {
            this.commit = commit == null ? "" : commit.trim(); this.compiladaMs = compiladaMs; this.versionCode = versionCode;
        }
        public String curto() { return commit.length() > 7 ? commit.substring(0, 7) : commit.isEmpty() ? "desconhecida" : commit; }
    }

    private static final Pattern VERSION_CODE = Pattern.compile("versionCode\\s*[:=]?\\s*(\\d+)");

    /** Lê o JSON de /repos/{repo}/releases/tags/{tag}. Lança se não houver o jarvis.apk. */
    public static Release lerRelease(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        String commit = o.optString("target_commitish", "").trim();
        if (!commit.matches("[0-9a-fA-F]{7,40}")) commit = "";  // "main" (sem --target) não diz qual commit
        long publicada = 0;
        String quando = o.optString("published_at", "");
        if (!quando.isEmpty() && !"null".equals(quando)) {
            try { publicada = java.time.Instant.parse(quando).toEpochMilli(); } catch (RuntimeException e) { publicada = 0; }
        }
        long vc = 0;
        Matcher m = VERSION_CODE.matcher(o.optString("body", ""));
        if (m.find()) try { vc = Long.parseLong(m.group(1)); } catch (NumberFormatException e) { vc = 0; }
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (!ARQUIVO.equals(a.optString("name"))) continue;
            String digest = a.optString("digest", "");
            String sha = digest.startsWith("sha256:") ? digest.substring(7).toLowerCase(Locale.ROOT) : "";
            if (!sha.matches("[0-9a-f]{64}")) sha = "";
            return new Release(commit, publicada, vc, a.getString("url"), a.optLong("size", 0), sha);
        }
        throw new JSONException("a Release não tem o " + ARQUIVO);
    }

    /** Lê o assets/versao.txt ("commit=...", "tempo=segundos", "versionCode=..."). */
    public static Versao lerVersao(String texto, long versionCodeDoPacote) {
        String commit = "";
        long tempo = 0, vc = versionCodeDoPacote;
        if (texto != null) for (String l : texto.split("\n")) {
            int i = l.indexOf('=');
            if (i < 0) continue;
            String k = l.substring(0, i).trim(), v = l.substring(i + 1).trim();
            try {
                if (k.equals("commit")) commit = v.matches("[0-9a-fA-F]{7,40}") ? v : "";
                else if (k.equals("tempo")) tempo = Long.parseLong(v) * 1000;
                else if (k.equals("versionCode") && vc <= 1) vc = Long.parseLong(v);
            } catch (NumberFormatException e) { }
        }
        return new Versao(commit, tempo, vc);
    }

    /** A Release é mais nova que a instalada? Mesmo commit nunca é; com os dois versionCode, vale o número; sem eles,
     *  a data (a Release publicada depois da compilação da instalada). Na dúvida, não. */
    public static boolean maisNova(Release r, Versao instalada) {
        if (!r.commit.isEmpty() && !instalada.commit.isEmpty()) {
            String a = r.commit.toLowerCase(Locale.ROOT), b = instalada.commit.toLowerCase(Locale.ROOT);
            if (a.startsWith(b) || b.startsWith(a)) return false;
        }
        if (r.versionCode > 0 && instalada.versionCode > 1) return r.versionCode > instalada.versionCode;
        return r.publicadaMs > 0 && instalada.compiladaMs > 0 ? r.publicadaMs > instalada.compiladaMs + 60_000
                : r.publicadaMs > 0 && instalada.compiladaMs == 0;  // APK antigo, sem versao.txt: qualquer Release é mais nova
    }

    /** Parece um token do GitHub? (fine-grained "github_pat_..." ou clássico "ghp_...") */
    public static boolean tokenParece(String t) {
        return t != null && t.trim().matches("(?:github_pat_|ghp_)[A-Za-z0-9_]{20,250}");
    }

    /** Só GitHub, sempre https (o APK vem de *.githubusercontent.com depois do redirecionamento). */
    static boolean hostPermitido(URL u) {
        String h = u.getHost().toLowerCase(Locale.ROOT);
        if (aceitarLocal && h.equals("127.0.0.1")) return true;
        if (!"https".equals(u.getProtocol())) return false;
        return h.equals("api.github.com") || h.equals("github.com") || h.endsWith(".githubusercontent.com");
    }

    // ------------------------------------------------------------------ issues (autoanálise da Safira)
    /** As issues do repositório com o token do app (precisa de "Issues: Read and write" além do "Contents: Read"). */
    public static Autoanalise.GitHub issues(String token) {
        return new Autoanalise.GitHub() {
            @Override public List<String> titulosAbertos(String etiqueta) throws IOException {
                HttpURLConnection c = abrir(api + "/repos/" + REPO + "/issues?state=open&per_page=100&labels="
                        + java.net.URLEncoder.encode(etiqueta, "UTF-8"), token, "application/vnd.github+json");
                try {
                    int cod = c.getResponseCode();
                    if (cod != 200) throw new IOException(erroIssues(cod));
                    String json;
                    try (InputStream in = c.getInputStream()) { json = new String(Armazem.lerTudo(in), StandardCharsets.UTF_8); }
                    List<String> out = new java.util.ArrayList<>();
                    try {
                        org.json.JSONArray a = new org.json.JSONArray(json);
                        for (int i = 0; i < a.length(); i++) {
                            String t = a.getJSONObject(i).optString("title", "");
                            out.add(t.startsWith("Safira: ") ? t.substring(8) : t);
                        }
                    } catch (JSONException e) { throw new IOException("resposta estranha do GitHub: " + e.getMessage()); }
                    return out;
                } finally { c.disconnect(); }
            }

            @Override public int criar(String titulo, String corpo, List<String> etiquetas) throws IOException {
                HttpURLConnection c = abrir(api + "/repos/" + REPO + "/issues", token, "application/vnd.github+json");
                try {
                    JSONObject o = new JSONObject();
                    try { o.put("title", titulo); o.put("body", corpo); o.put("labels", new org.json.JSONArray(etiquetas)); }
                    catch (JSONException e) { throw new IOException(e.getMessage()); }
                    byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    try (OutputStream out = c.getOutputStream()) { out.write(b); }
                    int cod = c.getResponseCode();
                    if (cod != 201) throw new IOException(erroIssues(cod));
                    String json;
                    try (InputStream in = c.getInputStream()) { json = new String(Armazem.lerTudo(in), StandardCharsets.UTF_8); }
                    try { return new JSONObject(json).getInt("number"); }
                    catch (JSONException e) { throw new IOException("resposta estranha do GitHub: " + e.getMessage()); }
                } finally { c.disconnect(); }
            }
        };
    }

    static String erroIssues(int codigo) {
        if (codigo == 403 || codigo == 404)
            return "o GitHub não deixou mexer nas issues (no token do Jarvis, acrescente \"Issues: Read and write\").";
        return erroHttp(codigo);
    }

    // ------------------------------------------------------------------ rede
    private static HttpURLConnection abrir(String endereco, String token, String aceita) throws IOException {
        URL u = new URL(endereco);
        if (!hostPermitido(u)) throw new IOException("endereço fora do GitHub: " + u.getHost());
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setInstanceFollowRedirects(false);  // o redirecionamento é seguido à mão, sem levar o token para outro host
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept", aceita);
        c.setRequestProperty("User-Agent", "jarvis-android");
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token.trim());
        return c;
    }

    static String erroHttp(int codigo) {
        switch (codigo) {
            case 401: return "o GitHub recusou o token (vencido ou apagado). Gere outro e cole no app.";
            case 403: return "o GitHub negou o acesso (token sem permissão de leitura do repositório, ou limite de consultas).";
            case 404: return "não achei a Release " + TAG_RELEASE + " (ou o token não enxerga o repositório " + REPO + ").";
            default: return "o GitHub respondeu " + codigo + ".";
        }
    }

    /** Consulta a Release (precisa do token: o repositório é privado). */
    public static Release consultar(String token) throws IOException {
        HttpURLConnection c = abrir(api + "/repos/" + REPO + "/releases/tags/" + TAG_RELEASE, token, "application/vnd.github+json");
        try {
            int cod = c.getResponseCode();
            if (cod != 200) throw new IOException(erroHttp(cod));
            String json;
            try (InputStream in = c.getInputStream()) { json = new String(Armazem.lerTudo(in), StandardCharsets.UTF_8); }
            try { return lerRelease(json); } catch (JSONException e) { throw new IOException("resposta estranha do GitHub: " + e.getMessage()); }
        } finally { c.disconnect(); }
    }

    public interface Progresso { void baixou(long bytes, long total); }

    /** Baixa o APK da Release para {@code destino}, conferindo tamanho e sha256 (quando o GitHub informa). */
    public static void baixar(Release r, String token, File destino, Progresso prog) throws IOException {
        String endereco = r.urlAsset;
        String tokenDaVez = token;
        HttpURLConnection c = null;
        for (int saltos = 0; ; saltos++) {
            if (c != null) c.disconnect();
            c = abrir(endereco, tokenDaVez, "application/octet-stream");
            int cod = c.getResponseCode();
            if (cod == 200) break;
            if (cod / 100 == 3 && saltos < 4) {
                String loc = c.getHeaderField("Location");
                if (loc == null) throw new IOException("redirecionamento sem destino");
                endereco = new URL(new URL(endereco), loc).toString();
                tokenDaVez = null;  // o endereço assinado do download não leva o token
                continue;
            }
            c.disconnect();
            throw new IOException(erroHttp(cod));
        }
        File tmp = new File(destino.getPath() + ".parcial");
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new IOException(e); }
        long n = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            for (int k; (k = in.read(buf)) > 0; ) {
                n += k;
                if (n > TAMANHO_MAX) throw new IOException("o arquivo passou de " + (TAMANHO_MAX >> 20) + " MB");
                out.write(buf, 0, k);
                sha.update(buf, 0, k);
                if (prog != null) prog.baixou(n, r.tamanho);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally { c.disconnect(); }
        if (r.tamanho > 0 && n != r.tamanho) { tmp.delete(); throw new IOException("download incompleto (" + n + " de " + r.tamanho + " bytes)"); }
        String hex = hex(sha.digest());
        if (!r.sha256.isEmpty() && !r.sha256.equals(hex)) { tmp.delete(); throw new IOException("o sha256 do APK não bate com o da Release"); }
        destino.delete();
        if (!tmp.renameTo(destino)) { tmp.delete(); throw new IOException("não consegui gravar o APK"); }
    }

    // ------------------------------------------------------------------ assinatura
    /** As duas listas de certificados (DER) são o mesmo conjunto, e não vazio? */
    public static boolean mesmaChave(List<byte[]> instalado, List<byte[]> novo) {
        if (instalado == null || novo == null || instalado.isEmpty() || novo.isEmpty()) return false;
        return resumos(instalado).equals(resumos(novo));
    }

    private static Set<String> resumos(List<byte[]> certs) {
        Set<String> s = new HashSet<>();
        try {
            for (byte[] c : certs) s.add(hex(MessageDigest.getInstance("SHA-256").digest(c)));
        } catch (Exception e) { throw new IllegalStateException(e); }
        return s;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    // ------------------------------------------------------------------ por voz
    static final String SEM_TOKEN = "Para eu me atualizar sozinho, cole o token do GitHub no cartão \"Atualizar o Jarvis\", na tela do app.";

    /** O app (Android) liga aqui o que precisa do celular. */
    public interface Acoes {
        boolean temToken();
        /** A Release se for mais nova que a instalada, ou null se já está na mais nova. */
        Release verificar() throws IOException;
        /** Começa a baixar e instalar em segundo plano; devolve o que falar. Só roda depois do toque em Confirmar. */
        String instalar(Release r);
    }

    public static volatile Acoes acoes;

    /** "Jarvis, atualiza", "tem versão nova?": verifica e, se tiver, pede o toque em Confirmar no cartão. */
    public static String responder(Ambiente amb) {
        final Acoes a = acoes;
        if (a == null) return "A atualização sozinha ainda não está ligada neste aparelho.";
        if (!a.temToken()) return SEM_TOKEN;
        final Release r;
        try { r = a.verificar(); }
        catch (IOException e) { return "Não consegui ver se tem versão nova: " + e.getMessage(); }
        if (r == null) return "Já estou na versão mais nova.";
        if (Confirmacao.modo() == Confirmacao.Modo.DIRETO)  // ele pediu para atualizar: instala sem cartão
            return "Tem versão nova, " + r.descricao() + ". " + Confirmacao.fazerDireto(() -> a.instalar(r));
        if (Confirmacao.modo() == Confirmacao.Modo.ENSAIO) return "Tem versão nova do Jarvis, " + r.descricao() + ".";
        Confirmacao.Pedido p = Confirmacao.pedir("Instalar a versão nova do Jarvis (" + r.descricao() + "). O Jarvis reinicia no fim.",
                false, () -> a.instalar(r), System.currentTimeMillis());
        amb.pedirConfirmacao(p);
        return "Tem versão nova do Jarvis, " + r.descricao() + ". Toca em Confirmar no cartão para eu instalar.";
    }
}
