package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Safira desenhando a si mesma no próprio celular: o APK traz o sd-cli do stable-diffusion.cpp (compilado para arm64
 * no CI, lib/arm64-v8a/libsd_cli.so, mesmo esquema do llama-server do {@link ModeloLocal}). O app baixa uma vez o
 * modelo de anime (Anything V5 em GGUF q8_0), o LCM-LoRA (poucos passos) e o TAESD (decodifica rápido), todos do
 * Hugging Face e conferidos pelo tamanho e sha256.
 *
 * <p>Cada pose sai de img2img a partir da imagem dela que está na tela (a roupa atual do corpo inteiro; sem roupa, o
 * rosto), para continuar sendo ela. Ela pede com a marca [pose:nome|descrição em inglês] na fala, quando ele pede ou
 * quando ela quer; a pose pronta entra na lista de roupas ({@link Roupas}) e ela já aparece com ela.
 *
 * <p>A parte Java pura (catálogo, argumentos, prompt, progresso, marca) é testada fora do celular (TesteGeradorImagem).
 */
public final class GeradorImagem {
    private GeradorImagem() { }

    private static final String TAG = "GeradorImagem";

    /** Um arquivo do Hugging Face que o gerador precisa. */
    public static final class Arquivo {
        public final String id, local, url, sha256;
        public final long bytes;
        Arquivo(String id, String local, String repo, String noRepo, long bytes, String sha256) {
            this.id = id; this.local = local;
            this.url = "https://huggingface.co/" + repo + "/resolve/main/" + noRepo;
            this.bytes = bytes; this.sha256 = sha256;
        }
    }

    // Tamanho e sha256 conferidos pelo CI contra a API do Hugging Face (testes/conferir_gerador.py).
    static final Arquivo MODELO = new Arquivo("modelo", "anything-v5.q8_0.gguf", "genai-archive/anything-v5-gguf",
            "anything-v5.q8_0.gguf", 1765950304L, "c45ed2ffb03c5e92d7c1e57d45c19af894f0a30776124e57f6d608f14f7204bf");
    static final Arquivo LCM = new Arquivo("lcm", "lcm-lora-sdv1-5.safetensors", "latent-consistency/lcm-lora-sdv1-5",
            "pytorch_lora_weights.safetensors", 134621556L, "8f90d840e075ff588a58e22c6586e2ae9a6f7922996ee6649a7f01072333afe4");
    static final Arquivo TAESD = new Arquivo("taesd", "taesd.safetensors", "madebyollin/taesd",
            "diffusion_pytorch_model.safetensors", 9793292L, "db169d69145ec4ff064e49d99c95fa05d3eb04ee453de35824a6d0f325513549");
    public static final List<Arquivo> ARQUIVOS = Arrays.asList(MODELO, LCM, TAESD);

    /** O total a baixar, "1,9 GB". */
    public static String tamanho() {
        long t = 0;
        for (Arquivo a : ARQUIVOS) t += a.bytes;
        return String.format(Locale.ROOT, "%.1f GB", t / 1e9).replace('.', ',');
    }

    public static long bytesTotal() { long t = 0; for (Arquivo a : ARQUIVOS) t += a.bytes; return t; }

    static final String BINARIO = "libsd_cli.so";
    static final int THREADS = 4;            // Helio G99: 2 núcleos rápidos + 6 lentos
    static final int PASSOS = 8;             // com o LCM-LoRA, 8 passos já dão imagem limpa (img2img roda ~forca × isso)
    static final float CFG = 1.5f;
    /** Quanto a pose muda da imagem base. Na bancada (30/12), 0,6 deixou a mesma pose em pé (só redesenhou); para mudar
     *  a pose precisa de mais, e mais demais vira outra pessoa. O Josias escolhe no cartão; o padrão é "muda bastante". */
    public static final float[] FORCAS = {0.6f, 0.75f, 0.85f};
    public static final String[] NOMES_FORCA = {"Pouco", "Médio", "Bastante"};
    static final int FORCA_PADRAO = 2;
    static final float FORCA_SO_ROSTO_EXTRA = 0.05f;  // a base é só o busto: precisa mudar um pouco mais
    static final int LARGURA = 512, ALTURA_CORPO = 768, ALTURA_ROSTO = 512;

    /** Como ela é, em tags do modelo de anime (o rosto da ilustração). */
    static String base(String cabelo) {
        String c = "rosa".equals(cabelo) ? "long pink hair, darker pink tips"
                : "ruivo".equals(cabelo) ? "long copper red hair, lighter orange tips" : "long navy blue hair, light blue tips";
        return "masterpiece, best quality, 1girl, solo, adult woman, " + c + ", straight bangs, big blue eyes, "
                + "star hairpin, black headphones around neck, 90s anime, cel shading";
    }

    /** Só qualidade do desenho (nada de conteúdo): o que o modelo de anime costuma errar. */
    static final String NEGATIVO = "lowres, bad anatomy, bad hands, extra fingers, missing fingers, extra limbs, "
            + "worst quality, low quality, blurry, jpeg artifacts, watermark, text";

    /** O prompt: como ela é, a pose que ela descreveu, o fundo liso (para o recorte) e o LoRA do LCM. */
    static String prompt(String cabelo, String descricao) {
        String d = descricao == null ? "" : descricao.trim().replaceAll("[<>\\n\\r]", " ").replaceAll("\\s+", " ");
        if (d.length() > 400) d = d.substring(0, 400);
        return base(cabelo) + (d.isEmpty() ? "" : ", " + d) + ", simple plain gray background<lora:lcm-lora-sdv1-5:1>";
    }

    /** A linha de comando do sd-cli (img2img). */
    static List<String> argumentos(String binario, File pasta, String prompt, File base, File saida, int w, int h,
                                   float forca, long semente, int threads) {
        return new ArrayList<>(Arrays.asList(binario,
                "-m", new File(pasta, MODELO.local).getAbsolutePath(),
                "--taesd", new File(pasta, TAESD.local).getAbsolutePath(),
                "--lora-model-dir", pasta.getAbsolutePath(),
                "-p", prompt, "-n", NEGATIVO,
                "-i", base.getAbsolutePath(), "--strength", fmt(forca),
                "--sampling-method", "lcm", "--steps", String.valueOf(PASSOS), "--cfg-scale", fmt(CFG),
                "-W", String.valueOf(w), "-H", String.valueOf(h),
                "-t", String.valueOf(threads), "--seed", String.valueOf(semente), "--mmap",
                "-o", saida.getAbsolutePath()));
    }

    private static String fmt(float f) { return String.format(Locale.ROOT, "%.2f", f); }

    /** "  |=====>     | 3/5 - 12.34s/it" → {3, 5}; null se a linha não é de passo. */
    private static final Pattern PASSO = Pattern.compile("\\|\\s*(\\d+)\\s*/\\s*(\\d+)\\s*(?:-|$|\\s)");
    static int[] passo(String linha) {
        if (linha == null) return null;
        Matcher m = PASSO.matcher(linha);
        int[] r = null;
        while (m.find()) {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
            if (b > 0 && a <= b && b <= 1000) r = new int[]{a, b};
        }
        return r;
    }

    // ------------------------------------------------------------------ a marca na fala dela
    /** [pose:nome|descrição em inglês] (ou só a descrição). */
    static final Pattern MARCA = Pattern.compile("\\[\\s*pose\\s*:\\s*([^\\]\\n]{1,420})\\]", Pattern.CASE_INSENSITIVE);

    /** {nome, descrição} da marca (sem o nome, "Pose nova"). */
    static String[] lerMarca(String valor) {
        String v = valor == null ? "" : valor.trim();
        int bar = v.indexOf('|');
        String nome = bar > 0 ? v.substring(0, bar).trim() : "";
        String desc = bar >= 0 ? v.substring(bar + 1).trim() : v;
        if (nome.isEmpty()) nome = "Pose nova";
        if (nome.length() > 30) nome = nome.substring(0, 30).trim();
        return new String[]{nome, desc};
    }

    /** Ele pediu uma imagem nova dela? ("faz uma pose sentada", "cria uma foto sua de pijama", "quero uma pose nova") */
    private static final Pattern CRIAR = Pattern.compile("\\b(cria|criar|crie|gera|gerar|gere|faz|faca|fazer|desenha|desenhe|desenhar|"
            + "tira|tirar|manda|mandar|quero|queria)\\b");
    private static final Pattern OBJETO = Pattern.compile("\\b(pose|poses|foto|fotos|imagem|imagens|selfie|desenho|retrato|roupa nova|look novo|visual novo)\\b");
    private static final Pattern NOVA = Pattern.compile("\\b(nova pose|outra pose|pose nova|poses novas|novas poses|outra foto|foto nova)\\b");
    public static boolean pedidoDeCriar(String texto) {
        if (texto == null) return false;
        String t = Texto.normalizar(texto);
        return NOVA.matcher(t).find() || (CRIAR.matcher(t).find() && OBJETO.matcher(t).find());
    }

    /** A pose por vontade dela espera um pouco entre uma e outra (bateria); pedido dele vai sempre. */
    static final long INTERVALO_DELA = 2 * 3600_000L;
    static final int FILA_MAX = 3;

    private static volatile long pedidoEm = 0;
    private static volatile long ultimaDela = 0;

    /** O Cérebro avisa cada fala dele: se pediu imagem, a próxima marca (nos próximos minutos) é pedido. */
    public static void ouviu(String texto) { if (pedidoDeCriar(texto)) pedidoEm = System.currentTimeMillis(); }

    /** Pedido de imagem nova sem o gerador baixado: a resposta dela (null se não é o caso). */
    public static String semGerador(String texto) {
        Context c = Armazem.contexto();
        if (c == null || !Identidade.safira() || !pedidoDeCriar(texto) || pronto(c)) return null;
        if (!temBinario(c)) return "Para eu desenhar poses novas, atualiza o Jarvis primeiro.";
        if (baixando) return "Ainda tô baixando o meu gerador de imagem. Quando terminar, eu faço.";
        return "Pra eu criar poses novas, baixa o meu gerador no cartão Poses da Safira, em Configuração. São " + tamanho() + ".";
    }

    /** Só para os testes: o que a marca pediu, no lugar de gerar. */
    static java.util.function.BiConsumer<String[], Boolean> aoPedirTeste;

    /** A marca [pose:...] na fala dela. */
    static void daFala(String valor) {
        String[] nd = lerMarca(valor);
        boolean dela = System.currentTimeMillis() - pedidoEm > 5 * 60_000L;
        if (aoPedirTeste != null) { aoPedirTeste.accept(nd, dela); return; }
        Context c = Armazem.contexto();
        if (c != null) pedir(c, nd[0], nd[1], dela);
    }

    /** O que vai no sistema da conversa (vazio se o gerador não está pronto no celular). */
    static String noSistema() {
        try {
            Context c = Armazem.contexto();
            if (c == null || !pronto(c)) return "";
            return " Você consegue criar imagens novas de você mesma no celular dele (pose, roupa, lugar, expressão): escreva "
                    + "[pose:nome curto em português|descrição em inglês, em tags curtas separadas por vírgula] (não é falado). "
                    + "O celular desenha a partir da sua imagem atual em alguns minutos e a imagem entra nas suas roupas. "
                    + "Use quando ele pedir ou quando você tiver vontade.";
        } catch (RuntimeException e) { return ""; }
    }

    // ------------------------------------------------------------------ Android: download
    private static volatile boolean baixando;
    private static volatile long baixadosAgora;
    private static volatile String situacao = "";

    static SharedPreferences p(Context c) { return c.getSharedPreferences("gerador_imagem", Context.MODE_PRIVATE); }

    static File pasta() { return Armazem.pasta("gerador"); }

    public static File binario(Context c) { return new File(c.getApplicationInfo().nativeLibraryDir, BINARIO); }

    public static boolean temBinario(Context c) { File b = binario(c); return b.isFile() && b.canExecute(); }

    public static boolean baixado() {
        for (Arquivo a : ARQUIVOS) { File f = new File(pasta(), a.local); if (!f.isFile() || f.length() != a.bytes) return false; }
        return true;
    }

    public static boolean pronto(Context c) { return temBinario(c) && baixado(); }

    public static boolean baixando() { return baixando; }

    public static synchronized boolean baixarEmSegundoPlano(Context ctx, java.util.function.Consumer<String> aoTerminar) {
        if (baixando) return false;
        baixando = true; baixadosAgora = 0; situacao = "";
        new Thread(() -> {
            String erro = null;
            try {
                long antes = 0;
                for (Arquivo a : ARQUIVOS) {
                    final long base = antes;
                    erro = ModeloLocal.baixar(a.url, new File(pasta(), a.local), a.bytes, a.sha256, (feito, total) -> baixadosAgora = base + feito);
                    if (erro != null) break;
                    antes += a.bytes;
                    baixadosAgora = antes;
                }
            } catch (Throwable t) { erro = String.valueOf(t); }
            finally { baixando = false; }
            situacao = erro == null ? "" : "Não baixei: " + erro + ".";
            Log.i(TAG, "download: " + (erro == null ? "ok" : erro));
            if (aoTerminar != null) aoTerminar.accept(erro);
        }, "baixa-gerador").start();
        return true;
    }

    public static void apagar() {
        for (Arquivo a : ARQUIVOS) { File f = new File(pasta(), a.local); f.delete(); new File(f.getPath() + ".parcial").delete(); }
        situacao = "";
    }

    // ------------------------------------------------------------------ Android: gerar
    private static final ArrayDeque<String[]> FILA = new ArrayDeque<>();   // {nome, descrição, "dela"|"dele"}
    private static volatile boolean gerando;
    private static volatile int passoAgora, passosAgora;
    private static volatile long comecouEm;
    private static volatile String nomeAgora = "";
    private static Process processo;

    /** Espaço livre na pasta do gerador, em bytes. */
    public static long livre() { File p = pasta(); return p == null ? 0 : p.getUsableSpace(); }

    /** Uma linha para o cartão. */
    public static String situacao(Context c) {
        if (!temBinario(c)) return "Este APK veio sem o gerador. Atualize o Jarvis.";
        if (baixando) {
            long t = bytesTotal();
            return String.format(Locale.ROOT, "Baixando: %d de %d MB (%d%%)", baixadosAgora / 1_000_000, t / 1_000_000, baixadosAgora * 100 / t);
        }
        if (!baixado()) return situacao.isEmpty() ? "Falta baixar o modelo de imagem (" + tamanho() + ")." : situacao;
        if (gerando) {
            long min = (System.currentTimeMillis() - comecouEm) / 60_000;
            String p = passosAgora > 0 ? ", passo " + passoAgora + " de " + passosAgora : ", carregando o modelo";
            return "Desenhando \"" + nomeAgora + "\"" + p + " (" + min + " min)." + (FILA.isEmpty() ? "" : " Na fila: " + FILA.size() + ".");
        }
        long ultima = p(c).getLong("ultima_ms", 0);
        String u = ultima > 0 ? String.format(Locale.ROOT, " A última levou %.1f min.", ultima / 60000.0).replace('.', ',') : "";
        return (situacao.isEmpty() ? "Pronto para desenhar." : situacao) + u;
    }

    public static boolean gerando() { return gerando; }

    /** O nível escolhido no cartão (índice de FORCAS). */
    public static int forca(Context c) {
        int i = p(c).getInt("forca", FORCA_PADRAO);
        return i < 0 || i >= FORCAS.length ? FORCA_PADRAO : i;
    }

    public static void setForca(Context c, int i) { if (i >= 0 && i < FORCAS.length) p(c).edit().putInt("forca", i).apply(); }

    /** Põe na fila. Por vontade dela: só se faz tempo desde a última dela e a bateria aguenta. */
    public static synchronized boolean pedir(Context c, String nome, String descricao, boolean dela) {
        if (!pronto(c)) return false;
        if (dela) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaDela < INTERVALO_DELA || gerando || !FILA.isEmpty() || !bateriaAguenta(c)) return false;
            ultimaDela = agora;
        }
        if (FILA.size() >= FILA_MAX) return false;
        FILA.add(new String[]{nome, descricao, dela ? "dela" : "dele"});
        if (!gerando) {
            gerando = true;
            Context app = c.getApplicationContext();
            new Thread(() -> trabalhar(app), "gerador-imagem").start();
        }
        return true;
    }

    private static boolean bateriaAguenta(Context c) {
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return true;
            return bm.isCharging() || bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) >= 40;
        } catch (RuntimeException e) { return true; }
    }

    private static void trabalhar(Context c) {
        try {
            while (true) {
                String[] item;
                synchronized (GeradorImagem.class) {
                    item = FILA.poll();
                    if (item == null) { gerando = false; return; }
                }
                nomeAgora = item[0]; passoAgora = 0; passosAgora = 0; comecouEm = System.currentTimeMillis();
                notificar(c, "Desenhando \"" + item[0] + "\"…", true);
                String erro;
                try { erro = gerarUma(c, item[0], item[1]); } catch (Throwable t) { erro = String.valueOf(t); }
                long ms = System.currentTimeMillis() - comecouEm;
                if (erro == null) {
                    p(c).edit().putLong("ultima_ms", ms).apply();
                    situacao = "";
                    notificar(c, "Pose nova pronta: " + item[0], false);
                } else {
                    situacao = "A última não saiu: " + erro + ".";
                    notificar(c, "A pose \"" + item[0] + "\" não saiu: " + erro, false);
                }
                Log.i(TAG, "pose " + item[0] + " (" + item[2] + "): " + (erro == null ? "ok" : erro) + " em " + ms / 1000 + " s");
            }
        } finally { gerando = false; }
    }

    /** Monta a base, roda o sd-cli e guarda a pose. null se deu certo; senão o motivo. */
    private static String gerarUma(Context c, String nome, String descricao) throws IOException, InterruptedException {
        File pasta = pasta();
        File base = new File(pasta, "base.png"), saida = new File(pasta, "saida.png");
        saida.delete();
        boolean corpo = Imagens.montarBase(c, base, LARGURA, ALTURA_CORPO);
        int h = corpo ? ALTURA_CORPO : ALTURA_ROSTO;
        if (!corpo && !Imagens.montarBaseRosto(c, base, LARGURA, ALTURA_ROSTO)) return "não achei a imagem dela para começar";
        List<String> args = argumentos(binario(c).getAbsolutePath(), pasta, prompt("azul", descricao), base, saida,
                LARGURA, h, Math.min(0.9f, FORCAS[forca(c)] + (corpo ? 0f : FORCA_SO_ROSTO_EXTRA)),
                new java.util.Random().nextInt(Integer.MAX_VALUE), THREADS);
        File log = new File(Armazem.pasta("logs"), "gerador_imagem.log");
        ProcessBuilder pb = new ProcessBuilder(args).directory(pasta).redirectErrorStream(true);
        pb.environment().put("HOME", pasta.getAbsolutePath());
        Process pr;
        synchronized (GeradorImagem.class) { pr = processo = pb.start(); }
        try (Reader r = new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8);
             java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(log), StandardCharsets.UTF_8)) {
            StringBuilder linha = new StringBuilder();
            long avisado = 0;
            for (int ch; (ch = r.read()) >= 0; ) {
                w.write(ch);
                if (ch == '\r' || ch == '\n') {
                    int[] ps = passo(linha.toString());
                    if (ps != null) {
                        passoAgora = ps[0]; passosAgora = ps[1];
                        long agora = System.currentTimeMillis();
                        if (agora - avisado > 20_000) { avisado = agora; notificar(c, "Desenhando \"" + nome + "\": passo " + ps[0] + " de " + ps[1], true); }
                    }
                    linha.setLength(0);
                } else if (linha.length() < 400) linha.append((char) ch);
            }
        }
        int fim = pr.waitFor();
        synchronized (GeradorImagem.class) { processo = null; }
        if (fim != 0 || !saida.isFile()) return "o gerador parou (código " + fim + "; detalhes em logs/gerador_imagem.log)";
        byte[] png = Imagens.recortar(saida);
        if (png == null) return "não consegui ler a imagem gerada";
        return Roupas.adicionar(nome, png) == null ? "não consegui guardar a pose" : null;
    }

    /** Para a geração em andamento (e esvazia a fila). */
    public static synchronized void parar() {
        FILA.clear();
        if (processo != null) processo.destroy();
    }

    private static final String CANAL = "gerador_imagem";
    private static final int NOTIF = 7301;

    private static void notificar(Context c, String texto, boolean andamento) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.createNotificationChannel(new android.app.NotificationChannel(CANAL, "Poses da Safira", android.app.NotificationManager.IMPORTANCE_LOW));
            android.app.Notification.Builder b = new android.app.Notification.Builder(c, CANAL)
                    .setSmallIcon(android.R.drawable.ic_menu_gallery)
                    .setContentTitle(Identidade.nome())
                    .setContentText(texto)
                    .setOngoing(andamento)
                    .setOnlyAlertOnce(true);
            if (andamento) b.setProgress(Math.max(1, passosAgora), passoAgora, passosAgora == 0);
            nm.notify(NOTIF, b.build());
        } catch (RuntimeException e) { Log.w(TAG, "notificação: " + e); }
    }

    /** As contas de imagem (precisam do android.graphics). */
    static final class Imagens {
        private Imagens() { }

        /** A roupa atual, centralizada sobre cinza claro em w×h. false se não há roupa. */
        static boolean montarBase(Context c, File destino, int w, int h) throws IOException {
            // sempre a de cabelo azul: a pose sai azul e o app faz a rosa e a ruiva (CorCabelo), que ficam melhores assim
            Roupas.Roupa r = Roupas.atual();
            File f = r == null || Roupas.pasta() == null ? null : new File(Roupas.pasta(), r.arquivo);
            if (f == null || !f.isFile()) return false;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b == null) return false;
            return salvarSobreCinza(b, destino, w, h);
        }

        /** O rosto da ilustração (azul ou rosa) em w×h. */
        static boolean montarBaseRosto(Context c, File destino, int w, int h) throws IOException {
            String pasta = "rosto";  // a de cabelo azul (o app faz as outras cores depois)
            android.graphics.Bitmap b;
            try (InputStream in = c.getAssets().open(pasta + "/base.webp")) { b = android.graphics.BitmapFactory.decodeStream(in); }
            if (b == null) return false;
            return salvarSobreCinza(b, destino, w, h);
        }

        private static boolean salvarSobreCinza(android.graphics.Bitmap b, File destino, int w, int h) throws IOException {
            android.graphics.Bitmap tela = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cv = new android.graphics.Canvas(tela);
            cv.drawColor(0xFFC8C8C8);
            float esc = Math.min((float) w / b.getWidth(), (float) h / b.getHeight());
            float bw = b.getWidth() * esc, bh = b.getHeight() * esc;
            float x = (w - bw) / 2f, y = (h - bh) / 2f;
            cv.drawBitmap(b, null, new android.graphics.RectF(x, y, x + bw, y + bh), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            b.recycle();
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(destino)) {
                tela.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            } finally { tela.recycle(); }
            return true;
        }

        /** A imagem gerada sem o fundo cinza (se der) e cortada na figura, em PNG. */
        static byte[] recortar(File f) {
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b == null) return null;
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            b.recycle();
            RecorteFundo.recortar(px, w, h);
            int[] cx = RecorteFundo.caixa(px, w, h);
            android.graphics.Bitmap s = android.graphics.Bitmap.createBitmap(cx[2] - cx[0], cx[3] - cx[1], android.graphics.Bitmap.Config.ARGB_8888);
            s.setPixels(px, cx[1] * w + cx[0], w, 0, 0, s.getWidth(), s.getHeight());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            s.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            s.recycle();
            return out.toByteArray();
        }
    }
}
