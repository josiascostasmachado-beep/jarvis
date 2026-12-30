package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Modelo do celular sem Termux (Etapa 5 do plano). O APK traz o llama-server do llama.cpp, compilado para arm64 no CI
 *  e empacotado como lib/arm64-v8a/libllama_server.so (o Android só deixa executar o que está em nativeLibraryDir).
 *  O app baixa o .gguf uma vez (Qwen 2.5 oficial, conferido pelo tamanho e sha256) para a pasta dele e liga o
 *  servidor em 127.0.0.1:8081 com uma chave nova a cada vez, para outro app do celular não usar o modelo.
 *  {@link LlmLocal} continua sendo quem conversa com ele. Nada aqui depende do Termux.
 *
 *  <p>A parte Java pura (catálogo, conferir arquivo, baixar com retomada, argumentos) é testada fora do celular
 *  (TesteModeloLocal). */
public final class ModeloLocal {
    private ModeloLocal() { }

    private static final String TAG = "ModeloLocal";

    /** Um .gguf oficial do Qwen no Hugging Face. */
    public static final class Modelo {
        public final String id, rotulo, arquivo, url, sha256;
        public final long bytes;
        Modelo(String id, String rotulo, String arquivo, String repo, long bytes, String sha256) {
            this.id = id; this.rotulo = rotulo; this.arquivo = arquivo;
            this.url = "https://huggingface.co/Qwen/" + repo + "/resolve/main/" + arquivo;
            this.bytes = bytes; this.sha256 = sha256;
        }
        public String tamanho() { return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9).replace('.', ','); }
    }

    // Tamanho e sha256 conferidos pelo CI contra a API do Hugging Face (passo "Conferir os modelos do celular").
    public static final Modelo LEVE = new Modelo("0_6b", "0.6B (leve)", "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "Qwen2.5-0.5B-Instruct-GGUF", 491400032L, "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db");
    public static final Modelo CONVERSA = new Modelo("1_5b", "1.5B (conversa melhor)", "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "Qwen2.5-1.5B-Instruct-GGUF", 1117320736L, "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e");
    public static final List<Modelo> MODELOS = Arrays.asList(LEVE, CONVERSA);

    public static Modelo porId(String id) {
        for (Modelo m : MODELOS) if (m.id.equals(id)) return m;
        return null;
    }

    /** O servidor que vem no APK (nome de biblioteca para o instalador extrair e deixar executável). */
    static final String BINARIO = "libllama_server.so";
    static final int THREADS = 4;   // Helio G99: 2 núcleos rápidos + 6 lentos; 4 foi o melhor no Termux
    /** Tokens de contexto do servidor. Era 2048 e o prompt da Safira cresceu (rosto, roupas, lembranças): só o sistema
     *  passou de 2300 tokens e o servidor recusava toda pergunta. 4096 dá folga (o KV do 1.5B cresce uns 60 MB). */
    static final int CONTEXTO = 4096;

    /** Só baixa do Hugging Face por HTTPS (o arquivo ainda é conferido pelo sha256, venha de onde vier o redirecionamento). */
    static boolean urlConfiavel(String url) {
        try {
            URL u = new URL(url);
            return "https".equals(u.getProtocol()) && "huggingface.co".equals(u.getHost().toLowerCase(Locale.ROOT));
        } catch (IOException e) { return false; }
    }

    /** A linha de comando do servidor: só em 127.0.0.1, com chave, sem a página web. */
    static List<String> argumentos(String binario, File modelo, String chave) {
        return new ArrayList<>(Arrays.asList(binario, "-m", modelo.getAbsolutePath(), "--host", "127.0.0.1",
                "--port", String.valueOf(Conversa.PORTA_LOCAL), "-c", String.valueOf(CONTEXTO), "-t", String.valueOf(THREADS),
                "--api-key", chave, "--no-webui"));
    }

    /** O arquivo tem o tamanho e o sha256 esperados? (tamanho primeiro: é instantâneo) */
    static boolean arquivoOk(File f, long bytes, String sha256) {
        if (!f.isFile() || bytes <= 0 || sha256.isEmpty() || f.length() != bytes) return false;
        try { return sha256(f).equals(sha256.toLowerCase(Locale.ROOT)); } catch (IOException e) { return false; }
    }

    static String sha256(File f) throws IOException {
        MessageDigest md;
        try { md = MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new FileInputStream(f)) { for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n); }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public interface Progresso { void feito(long baixados, long total); }

    /** Para os testes: aceita http://127.0.0.1. */
    static boolean aceitarLocal = false;

    /** Baixa para destino + ".parcial" (retoma de onde parou), confere tamanho e sha256 e só então renomeia.
     *  null se deu certo; senão o motivo, em português. Arquivo errado é apagado. */
    static String baixar(String url, File destino, long bytes, String sha256, Progresso p) {
        boolean local = aceitarLocal && url.startsWith("http://127.0.0.1:");
        if (!local && !urlConfiavel(url)) return "endereço do modelo não é do Hugging Face";
        if (bytes <= 0 || sha256.isEmpty()) return "este APK não sabe o tamanho do modelo; atualize o Jarvis";
        if (arquivoOk(destino, bytes, sha256)) return null;
        File parcial = new File(destino.getPath() + ".parcial");
        File pasta = destino.getParentFile();
        if (pasta != null) pasta.mkdirs();
        if (parcial.length() > bytes) parcial.delete();
        long livre = pasta == null ? Long.MAX_VALUE : pasta.getUsableSpace();
        if (livre > 0 && livre < bytes - parcial.length() + 100_000_000L)
            return "falta espaço: o modelo precisa de " + (bytes / 1_000_000) + " MB livres";
        HttpURLConnection c = null;
        try {
            long ja = parcial.length();
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Jarvis");
            if (ja > 0 && ja < bytes) c.setRequestProperty("Range", "bytes=" + ja + "-");
            int cod = c.getResponseCode();
            if (cod == 200) ja = 0;                     // servidor mandou tudo de novo
            else if (cod == 416 && ja == bytes) cod = 206;  // já estava inteiro
            else if (cod != 206) return "o Hugging Face respondeu HTTP " + cod;
            if (ja < bytes) {
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(parcial, ja > 0)) {
                    byte[] buf = new byte[1 << 16];
                    long feito = ja, ultimo = 0;
                    for (int n; (n = in.read(buf)) > 0; ) {
                        if (feito + n > bytes) return apagar(parcial, "o arquivo veio maior que o esperado");
                        out.write(buf, 0, n);
                        feito += n;
                        if (p != null && feito - ultimo >= 4_000_000L) { p.feito(feito, bytes); ultimo = feito; }
                    }
                }
            }
        } catch (IOException e) {
            return "download parou (" + e.getClass().getSimpleName() + "); toque de novo para continuar de onde parou";
        } finally { if (c != null) c.disconnect(); }
        if (parcial.length() != bytes) return "download incompleto; toque de novo para continuar de onde parou";
        if (p != null) p.feito(bytes, bytes);
        if (!arquivoOk(parcial, bytes, sha256)) return apagar(parcial, "o arquivo baixado não confere (sha256); apaguei e dá para tentar de novo");
        if (destino.exists()) destino.delete();
        if (!parcial.renameTo(destino)) return "não consegui guardar o modelo";
        return null;
    }

    private static String apagar(File f, String motivo) { f.delete(); return motivo; }

    // ------------------------------------------------------------------ Android: escolha, download e servidor
    private static Process processo;
    /** Chave do servidor em execução ({@link LlmLocal} manda no Authorization). */
    static volatile String chave;
    private static volatile String situacao = "";
    private static volatile boolean baixando;
    private static volatile long baixadosAgora, totalAgora;
    private static long ultimaTentativa;

    static SharedPreferences p(Context c) { return c.getSharedPreferences("modelo_local", Context.MODE_PRIVATE); }

    static File arquivo(Modelo m) { return new File(Armazem.pasta("models"), m.arquivo); }

    /** O llama-server veio neste APK? */
    public static File binario(Context c) { return new File(c.getApplicationInfo().nativeLibraryDir, BINARIO); }

    public static boolean temServidor(Context c) { File b = binario(c); return b.isFile() && b.canExecute(); }

    /** O modelo escolhido (o último baixado), ou null. */
    public static Modelo escolhido(Context c) { return porId(p(c).getString("escolhido", "")); }

    /** Baixado e conferido? Confere pelo tamanho (o sha256 foi conferido no download). */
    public static boolean baixado(Modelo m) { File f = arquivo(m); return m.bytes > 0 && f.isFile() && f.length() == m.bytes; }

    public static boolean ligado(Context c) { return p(c).getBoolean("ligado", false); }

    public static boolean baixando() { return baixando; }

    public static synchronized boolean rodando() {
        if (processo == null) return false;
        try {
            int cod = processo.exitValue();
            if (saida.isEmpty()) {  // acabou de sair: guarda o motivo (a última linha do log do servidor) para a tela
                saida = "o servidor saiu com código " + cod + motivo(cauda(arquivoLog(), 40));
                Log.w(TAG, saida);
            }
            return false;
        } catch (IllegalThreadStateException e) { return true; }
    }

    /** Por que o servidor saiu da última vez ("" se não saiu). */
    private static volatile String saida = "";

    static File arquivoLog() { return new File(Armazem.pasta("logs"), "modelo_local.log"); }

    /** As últimas {@code n} linhas não vazias de um arquivo. */
    static List<String> cauda(File f, int n) {
        java.util.ArrayDeque<String> fila = new java.util.ArrayDeque<>();
        if (f == null || !f.isFile()) return new ArrayList<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.trim().isEmpty()) continue;
                fila.addLast(l.length() > 300 ? l.substring(0, 300) : l);
                if (fila.size() > n) fila.pollFirst();
            }
        } catch (IOException e) { /* sem log */ }
        return new ArrayList<>(fila);
    }

    /** A linha do log do llama-server que explica a saída: a de erro mais recente, senão a última. */
    static String motivo(List<String> linhas) {
        for (int i = linhas.size() - 1; i >= 0; i--) {
            String l = linhas.get(i).toLowerCase(Locale.ROOT);
            if (l.contains("error") || l.contains("failed") || l.contains("cannot") || l.contains("unable") || l.contains("abort")
                    || l.contains("killed") || l.contains("out of memory") || l.contains("not found") || l.contains("invalid"))
                return ": " + linhas.get(i).trim();
        }
        return linhas.isEmpty() ? " (sem log)" : ": " + linhas.get(linhas.size() - 1).trim();
    }

    /** Para o "Copiar diagnóstico": a situação, a saída e o fim do log do servidor. */
    public static String diagnostico(Context c) {
        StringBuilder sb = new StringBuilder();
        Modelo m = escolhido(c);
        sb.append("situação: ").append(situacao(c));
        sb.append("\nescolhido: ").append(m == null ? "nenhum" : m.id + (baixado(m) ? " (baixado)" : " (falta baixar)"))
          .append(" · ligado no app: ").append(ligado(c)).append(" · servidor no APK: ").append(temServidor(c))
          .append(" · rodando: ").append(rodando()).append(" · respondeu /health: ").append(LlmLocal.ultimoEstado());
        if (!saida.isEmpty()) sb.append("\nsaída: ").append(saida);
        if (!LlmLocal.ultimoErro.isEmpty()) sb.append("\núltimo erro na conversa: ").append(LlmLocal.ultimoErro);
        if (!situacao.isEmpty()) sb.append("\naviso: ").append(situacao);
        List<String> log = cauda(arquivoLog(), 12);
        sb.append("\nfim do log do servidor:");
        if (log.isEmpty()) sb.append(" (vazio)");
        for (String l : log) sb.append("\n  ").append(l);
        return sb.toString();
    }

    /** Uma linha para a tela do app. */
    public static String situacao(Context c) {
        if (!temServidor(c)) return "Este APK veio sem o servidor do modelo. Atualize o Jarvis.";
        if (baixando) {
            long t = totalAgora > 0 ? totalAgora : 1;
            return String.format(Locale.ROOT, "Baixando: %d de %d MB (%d%%)", baixadosAgora / 1_000_000, t / 1_000_000, baixadosAgora * 100 / t);
        }
        Modelo m = escolhido(c);
        if (m == null || !baixado(m)) return situacao.isEmpty() ? "Nenhum modelo baixado." : situacao;
        if (!ligado(c)) return "Modelo " + m.rotulo + " baixado, desligado.";
        if (rodando()) return LlmLocal.ultimoEstado() ? "Modelo " + m.rotulo + " pronto (funciona sem internet)." : "Carregando o modelo " + m.rotulo + "…";
        if (!situacao.isEmpty()) return situacao;
        return "Modelo " + m.rotulo + " parado" + (saida.isEmpty() ? "" : " (" + saida + ")") + "; vou religar.";
    }

    /** Baixa em segundo plano; aoTerminar roda na mesma thread do download com null (deu certo) ou o motivo. */
    public static synchronized boolean baixarEmSegundoPlano(Context ctx, Modelo m, java.util.function.Consumer<String> aoTerminar) {
        if (baixando) return false;
        baixando = true; baixadosAgora = 0; totalAgora = m.bytes; situacao = "";
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            String erro;
            try {
                erro = baixar(m.url, arquivo(m), m.bytes, m.sha256, (feito, total) -> { baixadosAgora = feito; totalAgora = total; });
            } catch (Throwable t) { erro = String.valueOf(t); }
            finally { baixando = false; }  // qualquer erro: a tela não fica em "Baixando" para sempre
            if (erro == null) {
                try {
                    // um modelo por vez: apaga o outro para não ocupar espaço
                    for (Modelo outro : MODELOS) if (outro != m) { arquivo(outro).delete(); new File(arquivo(outro).getPath() + ".parcial").delete(); }
                    p(app).edit().putString("escolhido", m.id).putBoolean("ligado", true).apply();
                    desligar();
                    String aviso = ligar(app);
                    situacao = aviso == null ? "" : aviso;
                } catch (Throwable t) { situacao = "Baixei, mas não consegui ligar o modelo: " + t + "."; }
            } else situacao = "Não baixei: " + erro + ".";
            Log.i(TAG, "download " + m.id + ": " + (erro == null ? "ok" : erro));
            if (aoTerminar != null) aoTerminar.accept(erro);
        }, "baixa-modelo").start();
        return true;
    }

    public static void definirLigado(Context c, boolean sim) {
        p(c).edit().putBoolean("ligado", sim).apply();
        if (sim) ligar(c); else desligar();
    }

    /** Apaga o modelo baixado (e o pedaço de um download parado). */
    public static void apagar(Context c) {
        desligar();
        for (Modelo m : MODELOS) { arquivo(m).delete(); new File(arquivo(m).getPath() + ".parcial").delete(); }
        p(c).edit().remove("escolhido").putBoolean("ligado", false).apply();
        situacao = "";
    }

    /** Liga o servidor se estiver ligado no app e o modelo estiver baixado. null se ligou (ou já estava); senão o aviso. */
    public static synchronized String ligar(Context c) {
        if (rodando()) return null;
        Modelo m = escolhido(c);
        if (!ligado(c) || m == null) return "modelo do celular desligado";
        if (!baixado(m)) return "falta baixar o modelo " + m.rotulo;
        File bin = binario(c);
        if (!temServidor(c)) return "este APK veio sem o servidor do modelo";
        matarSobra(c);
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder k = new StringBuilder();
        for (byte x : b) k.append(String.format("%02x", x));
        try {
            File log = arquivoLog();
            ProcessBuilder pb = new ProcessBuilder(argumentos(bin.getAbsolutePath(), arquivo(m), k.toString()))
                    .directory(Armazem.pasta("models")).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.to(log));
            pb.environment().put("HOME", Armazem.pasta("models").getAbsolutePath());
            processo = pb.start();
            saida = "";
            chave = k.toString();
            if (android.os.Build.VERSION.SDK_INT >= 33) p(c).edit().putLong("pid", processo.pid()).apply();
            situacao = "";
            Log.i(TAG, "servidor ligado com " + m.id);
            return null;
        } catch (IOException e) {
            situacao = "Não consegui ligar o modelo: " + e.getMessage();
            Log.w(TAG, "ligar: " + e);
            return situacao;
        }
    }

    public static synchronized void desligar() {
        Process pr = processo;
        processo = null;
        chave = null;
        if (pr == null) return;
        pr.destroy();
        try { if (!pr.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) pr.destroyForcibly(); }
        catch (InterruptedException e) { pr.destroyForcibly(); Thread.currentThread().interrupt(); }
    }

    /** Um servidor que sobrou de uma execução anterior do app (que fechou sem desligar) ocupa a porta: derruba. */
    private static void matarSobra(Context c) {
        long pid = p(c).getLong("pid", 0);
        if (pid <= 0) return;
        p(c).edit().remove("pid").apply();
        String cmd = Armazem.ler(new File("/proc/" + pid + "/cmdline"));
        if (cmd != null && cmd.contains(BINARIO)) android.os.Process.killProcess((int) pid);
    }

    /** Chamado quando o modelo não respondeu: religa (no máximo uma vez por minuto) se estiver ligado no app. */
    public static void garantir() {
        Context c = Armazem.contexto();
        if (c == null || baixando) return;
        synchronized (ModeloLocal.class) {
            long agora = System.currentTimeMillis();
            if (rodando() || agora - ultimaTentativa < 60_000) return;
            ultimaTentativa = agora;
        }
        if (ligado(c)) ligar(c);
    }

    /** O que dizer quando ninguém respondeu e o modelo do celular está ligado (ou null se não está). */
    public static String avisoSemResposta() {
        Context c = Armazem.contexto();
        if (c == null || !ligado(c)) return null;
        Modelo m = escolhido(c);
        if (m == null || !baixado(m)) return "O modelo do celular ainda não foi baixado. Baixe na tela do Jarvis, no cartão Modelo do celular.";
        return rodando() ? "O modelo do celular ainda está carregando. Me pergunta de novo daqui a pouco."
                : "O modelo do celular não ligou. Abre a tela do Jarvis, no cartão Modelo do celular, para ver o motivo.";
    }
}
