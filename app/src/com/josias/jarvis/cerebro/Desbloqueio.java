package com.josias.jarvis.cerebro;

import java.io.File;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Desbloqueio do celular por voz: "Safira, desbloquear" (ou qualquer pedido com o celular bloqueado) -> "Fala o código"
 * -> o Jorge fala os 3 dígitos. Abre com o código da vez; a voz dele (verificação de locutor) só barra se ele ligar
 * "exigir a voz". Se o rosto já liberou o celular (o "V" do Xiaomi), o JarvisService abre sem pedir nada.
 *
 * O código é novo a cada desbloqueio (qualquer desbloqueio, até o manual): logo depois que o celular abre,
 * aparece numa notificação escondida da tela de bloqueio. Vale uma vez só. Três erros (voz ou código)
 * travam o desbloqueio por voz até o próximo desbloqueio normal.
 *
 * O Android não deixa app comum pular um bloqueio com PIN: o Jarvis digita o PIN no teclado do bloqueio
 * pela acessibilidade. Por isso o PIN fica guardado cifrado com uma chave do Android Keystore (ver CofrePin).
 * Se o PIN digitado não abrir (PIN trocado), o desbloqueio por voz se desliga sozinho, para não gastar
 * tentativas do bloqueio do celular.
 */
public final class Desbloqueio {
    public enum Resultado { CERTO, NAO_ENTENDI, VOZ_RECUSADA, CODIGO_ERRADO, TRAVADO, INDISPONIVEL }

    /** PIN do celular, cifrado. No celular é o Android Keystore; no teste, um mapa. */
    public interface Cofre {
        void guardar(String pin) throws Exception;
        String abrir() throws Exception;
        void apagar();
        boolean tem();
    }

    public static final int MAX_TENTATIVAS = 3;
    public static final float LIMIAR_PADRAO = 0.5f;
    public static final int CADASTRO_FALAS = 5;

    /** "desbloquear", "destrava o celular", "destranca", "abre o celular", "libera a tela". */
    public static final Pattern PEDIDO = Pattern.compile(
            "\\b(desbloque\\w*|destrav\\w*|destranc\\w*|(abr\\w*|liber\\w*) (o |a )?(celular|telefone|tela|aparelho))\\b");

    private static CodigoVoz.Guarda guarda;
    private static Cofre cofre;
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private Desbloqueio() { }

    public static synchronized void usar(CodigoVoz.Guarda g, Cofre c) { guarda = g; cofre = c; }

    // ------------------------------------------------------------------ configuração
    /** Guarda o PIN do celular (só números, 4 a 16). Devolve o motivo da recusa, ou null. */
    public static synchronized String definirPin(String pin) {
        if (cofre == null || guarda == null) return "Não consegui guardar o PIN agora.";
        String p = pin == null ? "" : pin.trim();
        if (!p.matches("\\d{4,16}")) return "O PIN tem que ter de 4 a 16 números (bloqueio por senha com letras ou padrão não funciona).";
        try { cofre.guardar(p); } catch (Exception e) { return "Não consegui cifrar o PIN: " + e.getMessage(); }
        guarda.gravar("desb_pin_falhou", null);
        return null;
    }

    /** Guarda a voz do cadastro (a média das falas) e a menor nota de cada fala contra as outras. */
    public static synchronized String salvarVoz(List<float[]> falas) {
        if (guarda == null) return "Não consegui guardar a voz agora.";
        if (falas == null || falas.size() < 3) return "Preciso de pelo menos 3 falas.";
        float menor = 1f;
        for (int i = 0; i < falas.size(); i++) {  // cada fala contra a média das outras: mostra se o cadastro ficou coerente
            List<float[]> outras = new ArrayList<>(falas);
            outras.remove(i);
            menor = Math.min(menor, VozDono.cosseno(falas.get(i), VozDono.media(outras)));
        }
        guarda.gravar("desb_voz", VozDono.codificar(VozDono.media(falas)));
        guarda.gravar("desb_voz_menor", String.valueOf(menor));
        return null;
    }

    public static synchronized float[] voz() { return guarda == null ? null : VozDono.decodificar(guarda.ler("desb_voz")); }

    public static synchronized float menorNotaCadastro() { return lerFloat("desb_voz_menor", Float.NaN); }

    public static synchronized float limiar() { return lerFloat("desb_limiar", LIMIAR_PADRAO); }

    public static synchronized String definirLimiar(float l) {
        if (guarda == null) return "Não consegui guardar agora.";
        if (!(l >= 0.2f && l <= 0.95f)) return "Use um limiar entre 0,2 e 0,95.";
        guarda.gravar("desb_limiar", String.valueOf(l));
        return null;
    }

    /** Exigir a voz do Jorge junto com o código? Desligado por padrão: no teste real a voz não batia e o
     *  Jorge pediu só o código (2026-12-22). Ligado, a voz tem que passar da exigência (limiar). */
    public static synchronized boolean exigeVoz() { return guarda != null && "1".equals(guarda.ler("desb_exige_voz")); }

    public static synchronized void definirExigeVoz(boolean sim) { if (guarda != null) guarda.gravar("desb_exige_voz", sim ? "1" : null); }

    /** A voz do próprio pedido ("Safira, abre o WhatsApp", gravado com o celular bloqueado) com nota a partir disto
     *  abre sem código. O Jorge pediu 0,7 (2026-12-22). 1 = desligado: sempre o código (ou o rosto). */
    public static final float DIRETO_PADRAO = 0.7f;

    public static synchronized float limiarDireto() { return lerFloat("desb_direto", DIRETO_PADRAO); }

    /** Precisa da voz cadastrada; sem ela, só o código. */
    public static synchronized boolean diretoLigado() { return limiarDireto() < 1f && temVoz(); }

    public static synchronized String definirLimiarDireto(float l) {
        if (guarda == null) return "Não consegui guardar agora.";
        if (!(l >= 0.5f && l <= 1f)) return "Use um valor entre 0,5 e 1 (1 = sempre pedir o código).";
        guarda.gravar("desb_direto", String.valueOf(l));
        return null;
    }

    /**
     * A voz do pedido abre sem código? Sim se a nota (cosseno contra o cadastro) chegar ao limite direto. Não conta
     * erro quando não chega: aí ela pede o código. Anota a nota no resumo, para o Jorge ver quanto a voz dele dá.
     */
    public static synchronized boolean vozDoPedidoAbre(float nota) {
        if (!ativo() || travado() || !diretoLigado() || Float.isNaN(nota)) return false;
        boolean abre = nota >= limiarDireto();
        guarda.gravar("desb_ultima", new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new java.util.Date())
                + String.format(Locale.ROOT, ": voz do pedido %.2f (abre a partir de %.2f), ", nota, limiarDireto())
                + (abre ? "abriu sem código" : "pediu o código"));
        if (abre) {
            guarda.gravar("desb_codigo", null);  // o próximo desbloqueio gera outro
            guarda.gravar("desb_erros", "0");
        }
        return abre;
    }

    /** Depois de um código certo (é ele): puxa o cadastro um pouco para a voz de agora, para a nota subir com o uso
     *  (outro lugar, outra distância do celular). Peso pequeno: uma fala não muda o cadastro de vez. */
    public static synchronized void aprenderVoz(float[] fala) {
        float[] v = voz();
        if (guarda == null || v == null || fala == null || fala.length != v.length) return;
        float[] m = new float[v.length];
        for (int i = 0; i < v.length; i++) m[i] = 0.85f * v[i] + 0.15f * fala[i];
        guarda.gravar("desb_voz", VozDono.codificar(VozDono.normalizar(m)));
    }

    public static synchronized void desligar() {
        if (cofre != null) cofre.apagar();
        if (guarda == null) return;
        for (String k : new String[]{"desb_voz", "desb_voz_menor", "desb_codigo", "desb_erros", "desb_pin_falhou", "desb_ultima"})
            guarda.gravar(k, null);
    }

    public static synchronized boolean temPin() { return cofre != null && cofre.tem(); }

    public static synchronized boolean temVoz() { return voz() != null; }

    public static synchronized boolean pinFalhou() { return guarda != null && "1".equals(guarda.ler("desb_pin_falhou")); }

    /** Pronto para usar: PIN guardado, voz cadastrada (só se exigida) e o último PIN digitado não falhou. */
    public static synchronized boolean ativo() { return temPin() && (!exigeVoz() || temVoz()) && !pinFalhou(); }

    /** O que falar quando pedem o desbloqueio e ele não está pronto (null = pronto). */
    public static synchronized String motivoIndisponivel() {
        if (guarda == null) return "O desbloqueio por voz não carregou.";
        if (!temPin() && !temVoz()) return "O desbloqueio por voz não está configurado. Configure na tela do Jarvis.";
        if (!temPin()) return "Falta guardar o PIN na tela do Jarvis.";
        if (exigeVoz() && !temVoz()) return "Falta cadastrar a sua voz na tela do Jarvis.";
        if (pinFalhou()) return "O PIN guardado não abriu o celular da última vez. Guarde o PIN de novo na tela do Jarvis.";
        if (codigo() == null) return "Ainda não tenho código. Desbloqueie normal uma vez para eu gerar o primeiro.";
        if (travado()) return "O desbloqueio por voz está travado depois de 3 erros. Desbloqueie normal.";
        return null;
    }

    // ------------------------------------------------------------------ código da vez
    /** Celular desbloqueado (por qualquer meio): código novo, tentativas zeradas. Devolve o código (3 dígitos). */
    public static synchronized String novoCodigo() {
        if (guarda == null) return null;
        String c = String.format(Locale.ROOT, "%03d", ALEATORIO.nextInt(1000));
        guarda.gravar("desb_codigo", c);
        guarda.gravar("desb_erros", "0");
        return c;
    }

    public static synchronized String codigo() { return guarda == null ? null : guarda.ler("desb_codigo"); }

    public static synchronized boolean travado() { return erros() >= MAX_TENTATIVAS; }

    public static synchronized int restantes() { return Math.max(0, MAX_TENTATIVAS - erros()); }

    private static int erros() {
        try { return Integer.parseInt(guarda.ler("desb_erros")); } catch (RuntimeException e) { return 0; }
    }

    // ------------------------------------------------------------------ pedido e conferência
    public static boolean ehPedido(String falado) {
        return falado != null && PEDIDO.matcher(Texto.normalizar(falado)).find();
    }

    /**
     * Confere uma tentativa: o texto transcrito do que ele falou e a nota da voz (cosseno contra o cadastro;
     * NaN se o modelo falhou ou não há cadastro). A voz só barra se {@link #exigeVoz()}; senão a nota vai só para o
     * resumo. Código usado ou errado não volta a valer. Fala sem 3 dígitos não conta tentativa.
     */
    public static synchronized Resultado conferir(String falado, float notaVoz) {
        if (!ativo() || codigo() == null) return Resultado.INDISPONIVEL;
        if (travado()) return Resultado.TRAVADO;
        String d = digitos(falado);
        boolean vozOk = !exigeVoz() || (!Float.isNaN(notaVoz) && notaVoz >= limiar());
        registrar(d, notaVoz, vozOk);
        if (d.length() != 3) return Resultado.NAO_ENTENDI;
        boolean codigoOk = java.security.MessageDigest.isEqual(d.getBytes(), codigo().getBytes());
        if (vozOk && codigoOk) {
            guarda.gravar("desb_codigo", null);  // vale uma vez: o próximo vem no próximo desbloqueio
            guarda.gravar("desb_erros", "0");
            return Resultado.CERTO;
        }
        guarda.gravar("desb_erros", String.valueOf(erros() + 1));
        if (travado()) return Resultado.TRAVADO;
        return vozOk ? Resultado.CODIGO_ERRADO : Resultado.VOZ_RECUSADA;
    }

    /** O PIN, só para digitar depois de um CERTO. */
    public static synchronized String pin() throws Exception { return cofre == null ? null : cofre.abrir(); }

    /** O PIN digitado não abriu: desliga o desbloqueio por voz até guardar o PIN de novo. */
    public static synchronized void marcarPinFalhou() { if (guarda != null) guarda.gravar("desb_pin_falhou", "1"); }

    /** Resumo da última tentativa para a tela do app (sem o código). */
    public static synchronized String ultimaTentativa() { return guarda == null ? null : guarda.ler("desb_ultima"); }

    private static void registrar(String d, float nota, boolean vozOk) {
        String voz = Float.isNaN(nota) ? "voz não medida"
                : !exigeVoz() ? String.format(Locale.ROOT, "voz %.2f (não exigida)", nota)
                : String.format(Locale.ROOT, "voz %.2f (limiar %.2f) %s", nota, limiar(), vozOk ? "aceita" : "recusada");
        String cod = d.length() == 3 ? "ouvi 3 dígitos" : "não ouvi 3 dígitos";
        guarda.gravar("desb_ultima", new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new java.util.Date()) + ": " + voz + ", " + cod);
    }

    private static float lerFloat(String chave, float padrao) {
        if (guarda == null) return padrao;
        try { String s = guarda.ler(chave); return s == null ? padrao : Float.parseFloat(s); } catch (RuntimeException e) { return padrao; }
    }

    // ------------------------------------------------------------------ números falados
    private static final Map<String, int[]> NUM = new HashMap<>();  // palavra -> {valor, ordem}  (3 centena, 2 dezena, 1 unidade)
    static {
        String[] u = {"zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove"};
        for (int i = 0; i < u.length; i++) NUM.put(u[i], new int[]{i, 1});
        NUM.put("uma", new int[]{1, 1}); NUM.put("duas", new int[]{2, 1}); NUM.put("meia", new int[]{6, 1});
        String[] teen = {"dez", "onze", "doze", "treze", "quatorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove"};
        for (int i = 0; i < teen.length; i++) NUM.put(teen[i], new int[]{10 + i, 0});  // 0 = dezena que já fecha a unidade
        NUM.put("catorze", new int[]{14, 0}); NUM.put("dezasseis", new int[]{16, 0}); NUM.put("dezassete", new int[]{17, 0}); NUM.put("dezanove", new int[]{19, 0});
        String[] dez = {"vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa"};
        for (int i = 0; i < dez.length; i++) NUM.put(dez[i], new int[]{20 + 10 * i, 2});
        NUM.put("cem", new int[]{100, 3}); NUM.put("cento", new int[]{100, 3});
        String[] cen = {"duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos"};
        for (int i = 0; i < cen.length; i++) NUM.put(cen[i], new int[]{200 + 100 * i, 3});
        NUM.put("duzentas", new int[]{200, 3}); NUM.put("trezentas", new int[]{300, 3});
    }

    /** "quatro sete dois", "4 7 2", "472", "quatrocentos e setenta e dois", "zero zero sete" -> só os dígitos. */
    public static String digitos(String falado) {
        if (falado == null) return "";
        StringBuilder out = new StringBuilder();
        int atual = -1, ordem = 9;
        for (String tk : Texto.normalizar(falado).split(" ")) {
            if (tk.isEmpty() || tk.equals("e")) continue;
            if (tk.matches("\\d+")) {
                if (atual >= 0) out.append(atual);
                atual = -1; ordem = 9;
                out.append(tk);
                continue;
            }
            int[] v = NUM.get(tk);
            if (v == null) { if (atual >= 0) out.append(atual); atual = -1; ordem = 9; continue; }
            int o = v[1] == 0 ? 2 : v[1];          // "dezessete" entra como dezena...
            if (atual >= 0 && atual > 0 && o < ordem) { atual += v[0]; }
            else { if (atual >= 0) out.append(atual); atual = v[0]; }
            ordem = v[1] == 0 ? 1 : o;             // ...e já fecha a unidade
            if (v[0] == 0) { out.append(0); atual = -1; ordem = 9; }  // "zero" sempre é um dígito sozinho
        }
        if (atual >= 0) out.append(atual);
        return out.toString();
    }

    // ------------------------------------------------------------------ teclado do bloqueio
    private static final Pattern TECLA = Pattern.compile("^\\s*(\\d)(?:[\\s,.;]*(abc|def|ghi|jkl|mno|pqrs|tuv|wxyz|\\+))?\\s*$");
    private static final Pattern CONFIRMA = Pattern.compile("\\b(enter|ok|entrar|confirmar|concluir|concluido|done|key_enter|okbutton|key_ok)\\b");

    /** Rótulo de uma tecla do teclado do PIN ("2", "2 ABC", "2,ABC", "0 +") -> o dígito; senão -1. */
    public static int teclaDigito(String rotulo) {
        if (rotulo == null) return -1;
        java.util.regex.Matcher m = TECLA.matcher(Texto.semAcento(rotulo));
        return m.matches() ? m.group(1).charAt(0) - '0' : -1;
    }

    /** Tecla de confirmar do teclado do PIN (Enter / OK / Confirmar), pelo rótulo ou pelo id da view. */
    public static boolean teclaConfirmar(String rotuloEId) {
        if (rotuloEId == null) return false;
        String t = Texto.semAcento(rotuloEId).replace(':', ' ').replace('/', ' ');
        return CONFIRMA.matcher(t).find();
    }

    /** Reserva: transcreve o áudio do código pela API (o Groq transcreve de graça), se o reconhecedor do aparelho falhar. */
    public static String transcreverNaNuvem(File wav) throws Exception { return new ApiMidia().transcrever(wav); }
}
