package com.josias.jarvis.cerebro;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Teste fora do celular do desbloqueio por voz: números falados, código da vez, travas, teclas do PIN
 *  e (com o caminho do modelo CAM++ como argumento) o embedding de voz.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteDesbloqueio {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final class Mapa implements CodigoVoz.Guarda {
        final Map<String, String> m = new HashMap<>();
        public String ler(String k) { return m.get(k); }
        public void gravar(String k, String v) { if (v == null) m.remove(k); else m.put(k, v); }
    }

    static final class CofreFalso implements Desbloqueio.Cofre {
        String pin;
        public void guardar(String p) { pin = p; }
        public String abrir() { return pin; }
        public void apagar() { pin = null; }
        public boolean tem() { return pin != null; }
    }

    static float[] vetor(int semente) {
        java.util.Random r = new java.util.Random(semente);
        float[] v = new float[512];
        for (int i = 0; i < v.length; i++) v[i] = (float) r.nextGaussian();
        return VozDono.normalizar(v);
    }

    static float[] perto(float[] base, int semente, float ruido) {
        float[] o = base.clone(), n = vetor(semente);
        for (int i = 0; i < o.length; i++) o[i] += ruido * n[i];
        return VozDono.normalizar(o);
    }

    public static void main(String[] a) throws Exception {
        // ---- números falados
        String[][] casos = {
                {"quatro sete dois", "472"}, {"4 7 2", "472"}, {"472", "472"}, {"4-7-2", "472"},
                {"quatrocentos e setenta e dois", "472"}, {"zero zero sete", "007"}, {"zero 7 3", "073"},
                {"um dois três", "123"}, {"código nove meia um", "961"}, {"cento e dois", "102"},
                {"quarenta e sete e dois", "472"}, {"dezessete e três", "173"}, {"o código é cinco cinco cinco", "555"},
                {"duas uma zero", "210"}, {"", ""}, {"desbloquear", ""}};
        for (String[] c : casos) confere(Desbloqueio.digitos(c[0]).equals(c[1]), "dígitos de \"" + c[0] + "\" -> " + Desbloqueio.digitos(c[0]));

        // ---- pedido
        for (String p : new String[]{"desbloquear", "Jarvis desbloqueia o celular", "destrava", "abre o celular", "libera a tela"})
            confere(Desbloqueio.ehPedido(p), "é pedido: " + p);
        for (String p : new String[]{"abre o whatsapp", "bloqueia a tela", "qual o clima"})
            confere(!Desbloqueio.ehPedido(p), "não é pedido: " + p);

        // ---- teclas do teclado do PIN
        confere(Desbloqueio.teclaDigito("2") == 2 && Desbloqueio.teclaDigito("2 ABC") == 2 && Desbloqueio.teclaDigito("2,ABC") == 2
                && Desbloqueio.teclaDigito("0 +") == 0 && Desbloqueio.teclaDigito("9 WXYZ") == 9, "teclas com letras");
        confere(Desbloqueio.teclaDigito("12:30") == -1 && Desbloqueio.teclaDigito("1 hora") == -1
                && Desbloqueio.teclaDigito("3 notificações") == -1, "relógio e avisos não são teclas");
        confere(Desbloqueio.teclaDigito("22") == -1 && Desbloqueio.teclaDigito("") == -1 && Desbloqueio.teclaDigito(null) == -1, "não-teclas");
        confere(Desbloqueio.teclaConfirmar("Enter null") && Desbloqueio.teclaConfirmar(" com.android.systemui:id/key_enter")
                && Desbloqueio.teclaConfirmar("OK null") && !Desbloqueio.teclaConfirmar("Chamada de emergência null"), "tecla confirmar");

        // ---- configuração
        Mapa g = new Mapa(); CofreFalso cofre = new CofreFalso();
        Desbloqueio.usar(g, cofre);
        confere(!Desbloqueio.ativo() && Desbloqueio.motivoIndisponivel() != null, "começa desligado");
        confere(Desbloqueio.definirPin("12a4") != null && Desbloqueio.definirPin("123") != null, "PIN inválido recusado");
        confere(Desbloqueio.definirPin("482916") == null && "482916".equals(cofre.pin), "PIN guardado no cofre");
        confere(!Desbloqueio.exigeVoz() && Desbloqueio.ativo(), "voz não exigida por padrão: só o PIN já liga");
        Desbloqueio.definirExigeVoz(true);
        confere(!Desbloqueio.ativo() && Desbloqueio.motivoIndisponivel().contains("voz"), "exigindo a voz: falta cadastrar");
        float[] dono = vetor(1);
        List<float[]> cad = new ArrayList<>();
        for (int i = 0; i < 5; i++) cad.add(perto(dono, 100 + i, 0.6f));
        confere(Desbloqueio.salvarVoz(cad.subList(0, 2)) != null, "cadastro com poucas falas recusado");
        confere(Desbloqueio.salvarVoz(cad) == null && Desbloqueio.temVoz() && Desbloqueio.menorNotaCadastro() > 0.5f,
                "voz cadastrada (menor nota " + Desbloqueio.menorNotaCadastro() + ")");
        confere(Desbloqueio.ativo() && Desbloqueio.codigo() == null && Desbloqueio.motivoIndisponivel() != null, "sem código ainda: pede desbloqueio normal");
        confere(Desbloqueio.conferir("um dois três", 0.9f) == Desbloqueio.Resultado.INDISPONIVEL, "sem código: indisponível");

        // ---- código da vez, exigindo a voz
        String c = Desbloqueio.novoCodigo();
        confere(c.matches("\\d{3}"), "código de 3 dígitos");
        confere(Desbloqueio.motivoIndisponivel() == null, "pronto");
        float vozDono = VozDono.cosseno(perto(dono, 200, 0.6f), Desbloqueio.voz());
        float vozOutro = VozDono.cosseno(vetor(2), Desbloqueio.voz());
        confere(vozDono > Desbloqueio.limiar() && vozOutro < Desbloqueio.limiar(), "notas: dono " + vozDono + ", outro " + vozOutro);
        String falado = c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2);
        String errado = String.format("%03d", (Integer.parseInt(c) + 1) % 1000);

        confere(Desbloqueio.conferir("não sei", vozDono) == Desbloqueio.Resultado.NAO_ENTENDI && Desbloqueio.restantes() == 3, "sem números não gasta tentativa");
        confere(Desbloqueio.conferir(falado, vozOutro) == Desbloqueio.Resultado.VOZ_RECUSADA && Desbloqueio.restantes() == 2, "código certo com outra voz: recusa");
        confere(Desbloqueio.conferir(falado, Float.NaN) == Desbloqueio.Resultado.VOZ_RECUSADA && Desbloqueio.restantes() == 1, "voz não medida: recusa");
        confere(Desbloqueio.conferir(errado, vozDono) == Desbloqueio.Resultado.TRAVADO && Desbloqueio.travado(), "terceiro erro trava");
        confere(Desbloqueio.conferir(falado, vozDono) == Desbloqueio.Resultado.TRAVADO, "travado: nem o certo abre");
        String ult = Desbloqueio.ultimaTentativa();
        confere(ult != null && !ult.contains(c), "última tentativa sem o código: " + ult);

        c = Desbloqueio.novoCodigo();  // desbloqueio normal: código novo, destrava
        falado = c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2);
        confere(!Desbloqueio.travado() && Desbloqueio.restantes() == 3, "desbloqueio normal destrava");
        confere(Desbloqueio.conferir(falado, vozDono) == Desbloqueio.Resultado.CERTO, "código e voz certos: abre");
        confere(Desbloqueio.codigo() == null && Desbloqueio.conferir(falado, vozDono) == Desbloqueio.Resultado.INDISPONIVEL, "código vale uma vez só");
        confere("482916".equals(Desbloqueio.pin()), "PIN sai do cofre depois do certo");

        // ---- a voz do próprio pedido abre sem código (padrão 0,7)
        Desbloqueio.definirExigeVoz(false);
        c = Desbloqueio.novoCodigo();
        confere(Desbloqueio.diretoLigado() && Desbloqueio.limiarDireto() == 0.7f, "voz do pedido: ligada em 0,7");
        confere(!Desbloqueio.vozDoPedidoAbre(0.65f) && c.equals(Desbloqueio.codigo()) && Desbloqueio.restantes() == 3, "0,65: não abre, código continua, sem gastar tentativa");
        String ultP = Desbloqueio.ultimaTentativa();
        confere(ultP.contains("0.65") && ultP.contains("pediu o código"), "resumo mostra a nota do pedido: " + ultP);
        confere(!Desbloqueio.vozDoPedidoAbre(Float.NaN), "voz não medida: não abre");
        confere(Desbloqueio.vozDoPedidoAbre(0.72f) && Desbloqueio.codigo() == null, "0,72: abre e gasta o código");
        c = Desbloqueio.novoCodigo();
        confere(Desbloqueio.definirLimiarDireto(0.4f) != null && Desbloqueio.definirLimiarDireto(0.8f) == null
                && !Desbloqueio.vozDoPedidoAbre(0.75f) && Desbloqueio.vozDoPedidoAbre(0.85f), "limite ajustável (0,8)");
        confere(Desbloqueio.definirLimiarDireto(1f) == null && !Desbloqueio.diretoLigado() && !Desbloqueio.vozDoPedidoAbre(0.99f), "1 desliga: só código");
        Desbloqueio.definirLimiarDireto(0.7f);
        float antes = VozDono.cosseno(perto(dono, 300, 1.2f), Desbloqueio.voz());
        float[] longe = perto(dono, 300, 1.2f);
        for (int i = 0; i < 5; i++) Desbloqueio.aprenderVoz(longe);
        float depois = VozDono.cosseno(longe, Desbloqueio.voz());
        confere(depois > antes && VozDono.cosseno(vetor(2), Desbloqueio.voz()) < 0.5f, "código certo ensina a voz: " + antes + " -> " + depois);
        Desbloqueio.aprenderVoz(null);
        Desbloqueio.novoCodigo();

        // ---- só o código (padrão): a voz não barra, só vai para o resumo
        Desbloqueio.definirExigeVoz(false);
        c = Desbloqueio.novoCodigo();
        falado = c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2);
        errado = String.format("%03d", (Integer.parseInt(c) + 1) % 1000);
        confere(Desbloqueio.conferir(errado, vozDono) == Desbloqueio.Resultado.CODIGO_ERRADO && Desbloqueio.restantes() == 2, "só código: código errado gasta tentativa");
        confere(Desbloqueio.conferir(falado, 0.1f) == Desbloqueio.Resultado.CERTO, "só código: voz baixa não barra o código certo");
        ult = Desbloqueio.ultimaTentativa();
        confere(ult != null && ult.contains("não exigida") && !ult.contains(c), "resumo mostra a voz como não exigida: " + ult);
        c = Desbloqueio.novoCodigo();
        falado = c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2);
        confere(Desbloqueio.conferir(falado, Float.NaN) == Desbloqueio.Resultado.CERTO, "só código: sem modelo de voz também abre");
        c = Desbloqueio.novoCodigo();
        errado = String.format("%03d", (Integer.parseInt(c) + 1) % 1000);
        for (int i = 0; i < 3; i++) Desbloqueio.conferir(errado, 0.9f);
        confere(Desbloqueio.travado(), "só código: 3 códigos errados travam");
        Desbloqueio.novoCodigo();

        Desbloqueio.marcarPinFalhou();
        confere(!Desbloqueio.ativo() && Desbloqueio.motivoIndisponivel().contains("PIN"), "PIN que não abriu desliga o recurso");
        Desbloqueio.definirPin("482916");
        confere(Desbloqueio.ativo(), "guardar o PIN de novo religa");
        confere(Desbloqueio.definirLimiar(0.1f) != null && Desbloqueio.definirLimiar(0.6f) == null && Desbloqueio.limiar() == 0.6f, "limiar");
        Desbloqueio.desligar();
        confere(!Desbloqueio.temPin() && !Desbloqueio.temVoz() && Desbloqueio.codigo() == null, "desligar apaga tudo");

        // ---- fbank e modelo de voz (opcional: caminho do wespeaker_en_voxceleb_CAM++.onnx)
        short[] sinal = sintetico(2.3, 180, 1);
        float[][] f = Fbank.calcular(sinal);
        confere(f.length == (sinal.length + 80) / 160 && f[0].length == 80, "fbank " + f.length + "x" + f[0].length);
        if (a.length > 0) {
            VozDono.carregar(Files.readAllBytes(Paths.get(a[0])));
            float[] e1 = VozDono.embedding(sinal), e2 = VozDono.embedding(sinal), e3 = VozDono.embedding(sintetico(2.3, 260, 7));
            confere(e1.length == 512 && Math.abs(VozDono.cosseno(e1, e2) - 1) < 1e-5, "embedding estável (512)");
            confere(VozDono.cosseno(e1, e3) < 0.95f, "sinais diferentes dão embeddings diferentes: " + VozDono.cosseno(e1, e3));
            if (a.length > 1) {  // embedding de referência do sherpa-onnx (float32 little-endian) para o mesmo sinal
                java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(Files.readAllBytes(Paths.get(a[1]))).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                float[] ref = new float[b.remaining() / 4];
                for (int i = 0; i < ref.length; i++) ref[i] = b.getFloat();
                confere(VozDono.cosseno(e1, ref) > 0.9999f, "igual ao sherpa-onnx: " + VozDono.cosseno(e1, ref));
            }
        }
        // a fala com código/senha não vai para o logcat
        confere(!Texto.paraLog("Safira, código 472", true).contains("472"), "fala com código: o log não mostra os números");
        confere(!Texto.paraLog("minha senha é banana", true).contains("banana"), "fala com senha: escondida no log");
        confere(!Texto.paraLog("Maria: te amo, chego às 8", false).contains("Maria"), "mensagem de outra pessoa: só o tamanho no log");
        confere(Texto.paraLog("abre o WhatsApp", true).contains("WhatsApp"), "pedido comum continua no log (diagnóstico)");
        confere(!Texto.sensivel("toca Pink Floyd") && !Texto.sensivel("opinião dela"), "\"pin\" só como palavra inteira");
        System.out.println(falhas == 0 ? "TUDO OK" : falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    /** O mesmo sinal de teste usado para gerar a referência no sherpa-onnx (tom modulado + bipes + ruído). */
    public static short[] sintetico(double seg, double f0, long semente) {
        int n = (int) (16000 * seg);
        double[] x = new double[n];
        java.util.Random r = new java.util.Random(semente);
        double max = 0;
        for (int i = 0; i < n; i++) {
            double t = i / 16000.0;
            x[i] = 0.3 * Math.sin(2 * Math.PI * (f0 + 60 * Math.sin(2 * Math.PI * 3 * t)) * t)
                    + ((t % 0.4) < 0.25 ? 0.15 * Math.sin(2 * Math.PI * 720 * t) : 0) + 0.05 * r.nextGaussian();
            max = Math.max(max, Math.abs(x[i]));
        }
        short[] s = new short[n];
        for (int i = 0; i < n; i++) s[i] = (short) (x[i] / max * 0.6 * 32767);
        return s;
    }
}
