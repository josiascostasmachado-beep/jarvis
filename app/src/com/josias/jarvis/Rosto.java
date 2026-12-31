package com.josias.jarvis;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import com.josias.jarvis.cerebro.Aparencia;

import java.util.ArrayList;
import java.util.Random;

/**
 * O rosto anime da Safira, desenhado em vetores (Canvas) no lugar do orbe: desenho original, sem imagem e sem
 * copiar personagem nenhum. A aparência vem de {@link Aparencia} (ela mesma escolhe).
 *
 * Retrato de busto em estilo de anime clássico (cel-shading): traço fino, cabelo em mechas com uma cor de sombra e um
 * brilho, olhos com pálpebra grossa, íris em degradê e dois pontos de luz, sombra do queixo no pescoço, roupa com
 * dobras. Tudo em formas chapadas (base, sombra, luz) com contorno, como célula de animação.
 *
 * Vivo: pisca (às vezes duas vezes), respira, olha em volta, inclina a cabeça, mexe a boca quando fala (as letras da
 * palavra que o TTS está falando viram formatos de boca: {@link #falarPalavra}) e muda de expressão com o que sente
 * pelo Josias (afeto) e com a última reação dela (a marca da resposta). Estados como o orbe: em espera (calma,
 * olhar passeando), ouvindo (atenta, cabeça de lado), pensando (olha para cima), falando, executando (olha para
 * baixo, concentrada), pausado (dormindo).
 *
 * Tudo é medido num espaço de desenho com o círculo de raio 50 em (0,0); {@link #desenhar} escala para o raio pedido.
 * As formas fixas (cabelo, corpo, roupa) são montadas uma vez por aparência; por quadro só olhos, sobrancelhas e boca
 * mudam. Fora das animações curtas (piscar, olhar, boca) o quadro é lento ({@link #proximoQuadroMs}).
 */
public final class Rosto {
    static final float R = 50f;

    // ------------------------------------------------------------------ aparência e cores
    private Aparencia ap = Aparencia.padrao();
    private int cPele, cPeleSombra, cPeleSombra2, cPeleLinha, cCabelo, cCabeloSombra, cCabeloFundo, cCabeloLinha, cCabeloClaro, cPontas,
            cCilio, cRoupa, cRoupaSombra, cRoupaClara, cRoupaLinha, cLabio, cAcento, cCamiseta, cCamisetaSombra;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pl = new Paint(Paint.ANTI_ALIAS_FLAG);  // linhas
    private final Paint ps = new Paint(Paint.ANTI_ALIAS_FLAG);  // com shader
    private final RectF rf = new RectF();

    // formas fixas (por aparência)
    private final Path circulo = new Path(), cabeloAtras = new Path(), cabeloAtrasSombra = new Path(), rabos = new Path(), rabosSombra = new Path(),
            corpo = new Path(), corpoSombra = new Path(), corpoLuz = new Path(), dobras = new Path(), camiseta = new Path(), camisetaSombra = new Path(),
            golaAtras = new Path(), pescoco = new Path(), sombraQueixo = new Path(), clavicula = new Path(), orelhas = new Path(),
            face = new Path(), contornoFace = new Path(), topoCabeca = new Path(), contornoTopo = new Path(), topoSombra = new Path(),
            mechasLado = new Path(), mechasLadoSombra = new Path(), brilhoCabelo = new Path(), fiosTopo = new Path(), estampa = new Path();
    private final ArrayList<Path> mechasFranja = new ArrayList<>(), bordasFranja = new ArrayList<>(), sombrasFranja = new ArrayList<>();
    private final ArrayList<Mecha> fiosAtras = new ArrayList<>(), fiosLado = new ArrayList<>();
    private Shader shFranja, shTopo, shFundo, shCabeloAtras, shPescoco, shBranco, shIris, shRuborE, shRuborD;
    // formas por quadro
    private final Path olho = new Path(), cilio = new Path(), tmp = new Path(), boca = new Path();

    // ------------------------------------------------------------------ estado animado
    private String estado = "espera";
    private long t0Estado = 0, ultimo = -1;
    private final Random rnd = new Random(7);
    private int afeto = 0;
    private int marca = 0; private long marcaEm = -1_000_000;

    // piscar
    private long piscaEm = 1500, piscaDur = 170; private boolean piscaDupla = false;
    // olhar
    private float gx = 0, gy = 0, gxAlvo = 0, gyAlvo = 0; private long proximoOlhar = 900;
    // expressão (suavizadas)
    private float sorriso = 0.2f, rubor = 0.15f, raiva = 0, sobeSobr = 0, abertura = 1, fechada = 0, feliz = 0, incl = 0, amor = 0;
    // boca
    private float bocaAb = 0, bocaLarg = 0.5f, bocaAbAlvo = 0, bocaLargAlvo = 0.5f;
    private String palavra = null; private long palavraEm = 0, palavraDur = 0; private long ultimaPalavra = -1_000_000;
    private long proximaSilaba = 0;

    public Rosto() { setAparencia(Aparencia.padrao()); }

    // ------------------------------------------------------------------ ilustração (quadros pintados)
    private RostoArte arte;

    /** Usa a ilustração de anime (assets/rosto) no lugar do desenho por código. false se a arte não carregou (fica o
     *  desenho por código, como reserva). */
    public boolean usarArte(android.content.Context ctx) { return usarArte(ctx, RostoArte.AZUL); }

    /** A mesma, numa das variantes ({@link RostoArte#AZUL} ou {@link RostoArte#ROSA}). Troca na hora se já desenhava outra. */
    public boolean usarArte(android.content.Context ctx, String variante) {
        String v = RostoArte.ROSA.equals(variante) ? RostoArte.ROSA : RostoArte.RUIVO.equals(variante) ? RostoArte.RUIVO : RostoArte.AZUL;
        if (arte != null && v.equals(varianteArte)) return true;
        android.graphics.Bitmap[] q = RostoArte.carregar(ctx, v);
        if (q == null && arte == null) q = RostoArte.carregar(ctx, RostoArte.AZUL);
        if (q != null) { arte = new RostoArte(q); varianteArte = v; }
        return arte != null;
    }

    private String varianteArte;

    // ------------------------------------------------------------------ gestos (ela escolhe, ou dá vontade)
    private final Gestos gestos = new Gestos(System.nanoTime());

    /** Ela escolheu um gesto na resposta ([gesto:nome]): entra na fila e sai enquanto ela fala. */
    public boolean gesto(String nome, long agora) { return gestos.pedir(nome, agora); }

    public boolean temArte() { return arte != null; }

    /** A ilustração direto no canvas da tela (acelerado), recortada no círculo: {@code raio} nas unidades do canvas,
     *  {@code pxPorUnidade} para a arte ser reduzida ao tamanho real em pixels. */
    public void desenharArte(Canvas c, float raio, float pxPorUnidade, long agora) {
        atualizar(agora);
        float sono = fechada;
        float piscada = sono > 0.5f ? 0 : piscar(agora);
        float resp = (float) Math.sin(agora / (sono > 0.5f ? 5200.0 : 4000.0) * 2 * Math.PI);
        long t0 = System.nanoTime();
        arte.aceno = gestos.aceno; arte.giro = gestos.giro; arte.piscadinha = gestos.piscadinha; arte.ladoPiscada = gestos.lado();
        arte.sacudir(gestos.tomarImpulso());
        arte.desenhar(c, raio, pxPorUnidade, Math.max(Math.max(piscada, sono), gestos.olho), feliz, bocaAb, bocaLarg, incl, gx, gy, resp,
                Math.max(0, Math.min(1, rubor)), agora);
        fpsNanos += System.nanoTime() - t0;
        contarQuadro(agora);
    }

    private long fpsDesde = -1, fpsNanos = 0; private int fpsQuadros = 0;
    /** Quantos quadros por segundo a arte está saindo (vai para o log a cada 10 s; o teste do emulador lê). */
    private void contarQuadro(long agora) {
        if (fpsDesde < 0 || agora - fpsDesde > 20_000) { fpsDesde = agora; fpsQuadros = 0; fpsNanos = 0; return; }
        fpsQuadros++;
        if (agora - fpsDesde >= 10_000) {
            android.util.Log.i("Jarvis", "rosto: " + Math.round(fpsQuadros * 1000f / (agora - fpsDesde)) + " fps (" + estado + "), "
                    + String.format(java.util.Locale.ROOT, "%.2f", fpsNanos / 1e6 / Math.max(1, fpsQuadros)) + " ms por quadro no desenho");
            fpsDesde = agora; fpsQuadros = 0; fpsNanos = 0;
        }
    }

    public Aparencia aparencia() { return ap; }

    // ------------------------------------------------------------------ entradas
    public void setEstado(String e, long agora) {
        if (e == null) e = "espera";
        if (!e.equals(estado)) { estado = e; t0Estado = agora; proximoOlhar = agora + 250; }
        if (!"falando".equals(e)) { palavra = null; bocaAbAlvo = 0; }
    }

    /** {@code afeto}: o que ela sente por ele (-500..500). */
    public void setAfeto(int a) { afeto = Math.max(-500, Math.min(500, a)); }

    /** A marca da última resposta dela ([afeto:-3..+3]): reação na hora, que passa em alguns segundos. */
    public void reagir(int m, long agora) { marca = Math.max(-3, Math.min(3, m)); marcaEm = agora; }

    /** O TTS começou a falar esta palavra (onRangeStart): as letras viram formatos de boca. */
    public void falarPalavra(String w, long agora) {
        palavra = w == null ? null : w.toLowerCase(java.util.Locale.ROOT);
        palavraEm = agora;
        palavraDur = palavra == null ? 0 : Math.max(160, 66L * letras(palavra));
        ultimaPalavra = agora;
    }

    private float volume = 0; private long volumeEm = -1_000_000;

    /** O volume da fala agora (0..1, medido no som do TTS): com ele a boca abre pelo som, e as letras só dão o formato. */
    public void volumeFala(float nivel, long agora) { volume = Math.max(0, Math.min(1, nivel)); volumeEm = agora; }

    static int letras(String w) { int n = 0; for (int i = 0; i < w.length(); i++) if (Character.isLetter(w.charAt(i))) n++; return Math.max(1, n); }

    // ------------------------------------------------------------------ cores
    static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.argb(Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
    static int escuro(int c, float f) { return mix(c, 0xFF000000, f); }
    static int claro(int c, float f) { return mix(c, 0xFFFFFFFF, f); }
    static int alfa(int c, float a) { return (c & 0xFFFFFF) | (Math.round(255 * Math.max(0, Math.min(1, a))) << 24); }
    static float luz(int c) { return (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f; }

    /** Sombra de cel: mais escura e puxada para o frio (como tinta de célula), sem virar preto. */
    static int sombra(int c, float f) { return mix(escuro(c, f), 0xFF2A2350, f * 0.35f); }

    public void setAparencia(Aparencia a) {
        ap = a == null ? Aparencia.padrao() : a;
        cPele = ap.pele;
        cPeleSombra = mix(cPele, 0xFFD27C78, 0.34f);
        cPeleSombra2 = mix(cPele, 0xFFA85A62, 0.42f);
        cPeleLinha = mix(cPele, 0xFF5A1E22, 0.62f);
        cCabelo = ap.cabelo;
        float l = luz(cCabelo);
        cCabeloSombra = sombra(cCabelo, l > 0.6f ? 0.28f : 0.42f);
        cCabeloFundo = sombra(cCabelo, l > 0.6f ? 0.42f : 0.5f);
        cCabeloLinha = mix(sombra(cCabelo, 0.62f), 0xFF120A18, 0.35f);
        cCabeloClaro = l < 0.25f ? mix(cCabelo, 0xFFA8B8FF, 0.42f) : claro(cCabelo, 0.45f);
        cPontas = ap.mechas != 0 ? ap.mechas : cCabelo;
        cCilio = l < 0.5f ? mix(escuro(cCabelo, 0.6f), 0xFF120A14, 0.55f) : mix(escuro(cCabelo, 0.55f), 0xFF2A1416, 0.6f);
        cRoupa = ap.roupa;
        float lr = luz(cRoupa);
        cRoupaSombra = lr < 0.15f ? mix(cRoupa, 0xFF000000, 0.55f) : sombra(cRoupa, lr > 0.7f ? 0.2f : 0.38f);
        cRoupaClara = lr < 0.15f ? mix(cRoupa, 0xFF8090B0, 0.24f) : claro(cRoupa, 0.3f);
        cRoupaLinha = lr < 0.15f ? mix(cRoupa, 0xFF7C88A8, 0.32f) : sombra(cRoupa, 0.6f);  // roupa escura: traço claro, senão some
        cCamiseta = 0xFFF2F1F6;
        cCamisetaSombra = 0xFFB9BCD6;
        cLabio = mix(cPele, 0xFFB0404E, 0.55f);
        cAcento = ap.mechas != 0 ? ap.mechas : ap.olhos;
        montar();
    }

    // ------------------------------------------------------------------ formas fixas
    // medidas do retrato (busto): centro dos olhos, queixo, pescoço
    static final float OLHO_X = 7.6f, OLHO_Y = -2.8f, L = 4.9f, BOCA_Y = 7.6f, PIVO_Y = 18f;

    private void montar() {
        circulo.reset(); circulo.addCircle(0, 0, R, Path.Direction.CW);
        shFundo = new RadialGradient(0, -12, R * 1.1f, new int[]{0xFF1D3150, 0xFF0F1B2E, 0xFF070C16}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shCabeloAtras = new LinearGradient(0, -24, 0, 48, new int[]{cCabeloSombra, mix(cCabeloSombra, sombra(cPontas, 0.3f), 0.6f), sombra(cPontas, 0.22f)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shFranja = new LinearGradient(0, -30, 0, -16, new int[]{mix(cCabelo, cCabeloClaro, 0.22f), cCabelo}, null, Shader.TileMode.CLAMP);
        shTopo = new LinearGradient(0, -44, 0, -16, new int[]{mix(cCabelo, cCabeloClaro, 0.3f), mix(cCabelo, cCabeloClaro, 0.22f), cCabelo}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        shPescoco = new LinearGradient(0, 8, 0, 22, new int[]{cPeleSombra, cPele}, new float[]{0.35f, 1f}, Shader.TileMode.CLAMP);
        shBranco = new LinearGradient(0, OLHO_Y - 4.5f, 0, OLHO_Y + 2.5f, new int[]{mix(0xFFFFFFFF, cPeleSombra, 0.5f), 0xFFFFFFFF}, new float[]{0.1f, 0.55f}, Shader.TileMode.CLAMP);
        shIris = new LinearGradient(0, -4.2f, 0, 4.2f, new int[]{sombra(ap.olhos, 0.62f), ap.olhos, claro(ap.olhos, 0.5f)}, new float[]{0.08f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shRuborE = new RadialGradient(-9.4f, 2.6f, 3.6f, new int[]{alfa(0xFFFF6F86, 0.6f), alfa(0xFFFF6F86, 0)}, null, Shader.TileMode.CLAMP);
        shRuborD = new RadialGradient(9.4f, 2.6f, 3.6f, new int[]{alfa(0xFFFF6F86, 0.6f), alfa(0xFFFF6F86, 0)}, null, Shader.TileMode.CLAMP);

        montarCabeloAtras();
        montarCorpo();

        // pescoço, sombra do queixo e clavícula
        pescoco.reset();
        pescoco.moveTo(-4.7f, 6f); pescoco.cubicTo(-4.7f, 13f, -5.2f, 18f, -6.6f, 22.5f);
        pescoco.lineTo(6.6f, 22.5f); pescoco.cubicTo(5.2f, 18f, 4.7f, 13f, 4.7f, 6f); pescoco.close();
        sombraQueixo.reset();
        sombraQueixo.moveTo(-5.2f, 8f); sombraQueixo.cubicTo(-3.5f, 12.4f, -1.2f, 14.2f, 0f, 14.6f);
        sombraQueixo.cubicTo(1.6f, 14.2f, 3.6f, 12.6f, 5.2f, 8f); sombraQueixo.lineTo(5.2f, 4f); sombraQueixo.lineTo(-5.2f, 4f); sombraQueixo.close();
        clavicula.reset();
        clavicula.moveTo(-2.4f, 24.2f); clavicula.quadTo(-6f, 23.1f, -10.5f, 24f);
        clavicula.moveTo(2.4f, 24.2f); clavicula.quadTo(6f, 23.1f, 10.5f, 24f);

        // rosto (estilo clássico: queixo definido, bochecha suave)
        face.reset();
        face.moveTo(-15.2f, -16f);
        face.cubicTo(-16.2f, -9f, -16.3f, -3f, -15.4f, 1.5f);
        face.cubicTo(-14.4f, 6f, -9.5f, 10.6f, -4.2f, 12.6f);
        face.quadTo(-1.6f, 13.6f, 0f, 13.7f);
        face.quadTo(1.6f, 13.6f, 4.2f, 12.6f);
        face.cubicTo(9.5f, 10.6f, 14.4f, 6f, 15.4f, 1.5f);
        face.cubicTo(16.3f, -3f, 16.2f, -9f, 15.2f, -16f);
        face.cubicTo(12f, -24f, -12f, -24f, -15.2f, -16f);
        face.close();
        contornoFace.reset();  // só a linha do queixo e das bochechas (o resto fica sob o cabelo)
        contornoFace.moveTo(-15.6f, -4f);
        contornoFace.cubicTo(-16f, -1f, -15.8f, 0f, -15.4f, 1.5f);
        contornoFace.cubicTo(-14.4f, 6f, -9.5f, 10.6f, -4.2f, 12.6f);
        contornoFace.quadTo(-1.6f, 13.6f, 0f, 13.7f);
        contornoFace.quadTo(1.6f, 13.6f, 4.2f, 12.6f);
        contornoFace.cubicTo(9.5f, 10.6f, 14.4f, 6f, 15.4f, 1.5f);
        contornoFace.cubicTo(15.8f, 0f, 16f, -1f, 15.6f, -4f);
        orelhas.reset();
        for (int s = -1; s <= 1; s += 2) {
            orelhas.moveTo(s * 15.4f, -5.5f);
            orelhas.cubicTo(s * 18.2f, -7.4f, s * 19.2f, -2.5f, s * 17.6f, 1.2f);
            orelhas.cubicTo(s * 17f, 2.8f, s * 16f, 3f, s * 15.2f, 2.2f);
            orelhas.close();
        }

        montarFranja();
    }

    private void montarCabeloAtras() {
        cabeloAtras.reset(); cabeloAtrasSombra.reset(); rabos.reset(); rabosSombra.reset(); fiosAtras.clear();
        Path h = cabeloAtras;
        switch (ap.estilo) {
            case CURTO:  // chanel na altura do queixo, pontas para dentro
                h.moveTo(0, -42.5f);
                h.cubicTo(-16, -43.5f, -24.5f, -33f, -24f, -16f);
                h.cubicTo(-24f, -4, -25.5f, 6, -23.5f, 12.5f);
                h.cubicTo(-21.5f, 16.5f, -16.5f, 16f, -13.5f, 12.5f);
                h.lineTo(13.5f, 12.5f);
                h.cubicTo(16.5f, 16f, 21.5f, 16.5f, 23.5f, 12.5f);
                h.cubicTo(25.5f, 6, 24f, -4, 24f, -16f);
                h.cubicTo(24.5f, -33f, 16, -43.5f, 0, -42.5f);
                h.close();
                break;
            case RABO:
            case CHIQUINHA:
                h.moveTo(0, -42.5f);
                h.cubicTo(-16, -43.5f, -23.5f, -33f, -23f, -16f);
                h.cubicTo(-22.8f, -8, -22f, -2, -19.5f, 2.5f);
                h.lineTo(19.5f, 2.5f);
                h.cubicTo(22f, -2, 22.8f, -8, 23f, -16f);
                h.cubicTo(23.5f, -33f, 16, -43.5f, 0, -42.5f);
                h.close();
                if (ap.estilo == Aparencia.Estilo.RABO) rabo(rabos, rabosSombra, 1, false);
                else { rabo(rabos, rabosSombra, 1, true); rabo(rabos, rabosSombra, -1, true); }
                break;
            case ONDULADO:
                h.moveTo(0, -42.5f);
                h.cubicTo(-16, -43.5f, -25.5f, -33f, -25f, -16f);
                h.cubicTo(-29f, -6, -23.5f, 4, -28f, 14f);
                h.cubicTo(-32.5f, 24f, -26f, 32f, -32f, 42f);
                h.cubicTo(-35f, 47f, -34f, 54f, -38f, 60f);
                h.lineTo(38f, 60f);
                h.cubicTo(34f, 54f, 35f, 47f, 32f, 42f);
                h.cubicTo(26f, 32f, 32.5f, 24f, 28f, 14f);
                h.cubicTo(23.5f, 4, 29f, -6, 25f, -16f);
                h.cubicTo(25.5f, -33f, 16, -43.5f, 0, -42.5f);
                h.close();
                break;
            default:  // LONGO: liso até o meio das costas, em mechas com as pontas separadas
                h.moveTo(0, -42.5f);
                h.cubicTo(-16, -43.5f, -25f, -33f, -24.8f, -16f);
                h.cubicTo(-25f, -6f, -24f, 2f, -21f, 10f);
                h.lineTo(-14f, 40f); h.lineTo(14f, 40f); h.lineTo(21f, 10f);
                h.cubicTo(24f, 2f, 25f, -6f, 24.8f, -16f);
                h.cubicTo(25f, -33f, 16, -43.5f, 0, -42.5f);
                h.close();
                for (float[] f : FIOS_LONGO) for (int lado = -1; lado <= 1; lado += 2) fiosAtras.add(new Mecha(lado, f));
        }
        // sombra funda atrás do pescoço (o vão entre o cabelo e a nuca)
        Path s = cabeloAtrasSombra;
        s.moveTo(-15f, -4f);
        s.cubicTo(-16f, 8f, -12f, 20f, -9f, 30f);
        s.lineTo(9f, 30f);
        s.cubicTo(12f, 20f, 16f, 8f, 15f, -4f);
        s.close();
    }

    /** Mechas de trás do cabelo longo (lado direito; o esquerdo é o espelho): raiz de dentro (x, y), raiz de fora
     *  (x, y), ponta (x, y), curva. As de fora primeiro. */
    static final float[][] FIOS_LONGO = {
            {16f, -20f, 24.2f, -17f, 30f, 36f, 2f}, {19f, -8f, 25.6f, -5f, 35f, 52f, 3f},
            {13.5f, 0f, 21f, 1f, 23.5f, 56f, 1f}, {21f, 4f, 26f, 7f, 38f, 44f, 3.5f}};

    /** Mechas da frente dos lados do rosto, no cabelo longo (lado direito). */
    static final float[][] LADO_LONGO = {
            {18.2f, -11f, 21.8f, -7f, 27.5f, 31f, 2f}, {14.2f, -17f, 20.8f, -12f, 23.2f, 41f, 1.3f}, {15.0f, -8f, 17.6f, -6f, 18.6f, 23f, 0.6f}};

    /** Uma mecha solta (de trás ou dos lados): contorno de duas bordas curvas até a ponta; a metade de dentro em sombra
     *  (a luz vem da esquerda e de cima). */
    final class Mecha {
        final Path forma = new Path(), borda = new Path(), sombra = new Path();
        Mecha(int lado, float[] f) {
            float s = lado;
            float ax = s * f[0], ay = f[1], bx = s * f[2], by = f[3], tx = s * f[4], ty = f[5], cv = s * f[6];
            float w = bx - ax;
            for (Path q : new Path[]{forma, borda}) {
                q.moveTo(ax, ay);
                q.cubicTo(ax + (tx - ax) * 0.12f, ay + (ty - ay) * 0.45f, tx - w * 0.3f + cv * 0.4f, ty - (ty - ay) * 0.3f, tx, ty);
                q.cubicTo(tx + w * 0.1f + cv * 0.6f, ty - (ty - by) * 0.38f, bx + (tx - bx) * 0.1f + cv * 0.5f, by + (ty - by) * 0.42f, bx, by);
            }
            forma.close();
            // sombra: a faixa do lado de dentro (lado da luz oposto), do meio para baixo
            float mx = ax + w * 0.5f, my = ay + (by - ay) * 0.5f;
            float dentroX = s > 0 ? ax : bx, dentroY = s > 0 ? ay : by;
            sombra.moveTo(mx, my + (ty - my) * 0.15f);
            sombra.cubicTo(mx + (tx - mx) * 0.2f, my + (ty - my) * 0.55f, tx - w * 0.15f, ty - (ty - my) * 0.2f, tx, ty);
            sombra.cubicTo(dentroX + (tx - dentroX) * 0.6f - w * 0.2f, dentroY + (ty - dentroY) * 0.65f,
                    dentroX + (tx - dentroX) * 0.12f, dentroY + (ty - dentroY) * 0.4f, dentroX + (tx - dentroX) * 0.05f, dentroY + (ty - dentroY) * 0.15f);
            sombra.close();
        }
    }

    /** Rabo de cavalo (um lado) ou uma das maria-chiquinhas; {@code lado}: +1 direita, -1 esquerda. */
    private static void rabo(Path r, Path sombra, int lado, boolean chiquinha) {
        float s = lado;
        float ax = chiquinha ? 18f : 15f, ay = chiquinha ? -29f : -35f;
        r.moveTo(s * ax, ay - 3);
        r.cubicTo(s * (ax + 12), ay - 8, s * (ax + 17), ay + 8, s * (ax + 16), ay + 26);
        r.cubicTo(s * (ax + 15), ay + 44, s * (ax + 19), ay + 58, s * (ax + 14), ay + 80);
        r.cubicTo(s * (ax + 10), ay + 60, s * (ax + 8.5f), ay + 44, s * (ax + 8.5f), ay + 28);
        r.cubicTo(s * (ax + 8.5f), ay + 14, s * (ax + 6), ay + 5, s * (ax - 1), ay + 3);
        r.close();
        sombra.moveTo(s * (ax + 9f), ay + 8);
        sombra.cubicTo(s * (ax + 13f), ay + 18, s * (ax + 12f), ay + 40, s * (ax + 14f), ay + 70);
        sombra.cubicTo(s * (ax + 10.5f), ay + 52, s * (ax + 9.2f), ay + 36, s * (ax + 9f), ay + 8);
        sombra.close();
    }

    private void montarCorpo() {
        corpo.reset(); corpoSombra.reset(); corpoLuz.reset(); dobras.reset(); camiseta.reset(); camisetaSombra.reset(); golaAtras.reset(); estampa.reset();
        // ombros e tronco (comum aos três)
        Path b = corpo;
        b.moveTo(-64, 80); b.lineTo(-52, 50);
        b.cubicTo(-46, 36f, -34, 29.5f, -20, 27.2f);
        b.cubicTo(-13.5f, 26.2f, -9f, 24.6f, -6.6f, 21.8f);
        switch (ap.tipoRoupa) {
            case JAQUETA:
                b.lineTo(-9.4f, 25.5f); b.lineTo(-4.6f, 31f); b.lineTo(-3.2f, 52f); b.lineTo(-3.2f, 80f);  // lapela esquerda
                b.close();
                b.moveTo(64, 80); b.lineTo(52, 50);
                b.cubicTo(46, 36f, 34, 29.5f, 20, 27.2f);
                b.cubicTo(13.5f, 26.2f, 9f, 24.6f, 6.6f, 21.8f);
                b.lineTo(9.4f, 25.5f); b.lineTo(4.6f, 31f); b.lineTo(3.2f, 52f); b.lineTo(3.2f, 80f);
                b.close();
                // camiseta clara no V da jaqueta
                camiseta.moveTo(-10, 21.6f); camiseta.quadTo(0, 27.2f, 10, 21.6f); camiseta.lineTo(10, 80); camiseta.lineTo(-10, 80); camiseta.close();
                camisetaSombra.moveTo(-6.4f, 22.6f); camisetaSombra.quadTo(0, 30.5f, 6.4f, 22.6f); camisetaSombra.quadTo(0, 26.8f, -6.4f, 22.6f); camisetaSombra.close();
                camisetaSombra.moveTo(-5f, 31f); camisetaSombra.lineTo(-3.6f, 52f); camisetaSombra.lineTo(-3.6f, 80f); camisetaSombra.lineTo(-7f, 80f); camisetaSombra.close();
                // lapelas dobradas e costuras
                dobras.moveTo(-6.8f, 22.2f); dobras.lineTo(-12.4f, 27.6f); dobras.lineTo(-8.2f, 30.2f); dobras.lineTo(-4.6f, 46f);
                dobras.moveTo(6.8f, 22.2f); dobras.lineTo(12.4f, 27.6f); dobras.lineTo(8.2f, 30.2f); dobras.lineTo(4.6f, 46f);
                dobras.moveTo(-27f, 29f); dobras.cubicTo(-25.5f, 36f, -26f, 44f, -28f, 54f);
                dobras.moveTo(27f, 29f); dobras.cubicTo(25.5f, 36f, 26f, 44f, 28f, 54f);
                // sombra de cel: lado direito do peito e sob a lapela
                corpoSombra.moveTo(4.6f, 31f); corpoSombra.lineTo(8.2f, 30.2f); corpoSombra.lineTo(12.4f, 27.6f); corpoSombra.cubicTo(18f, 34f, 22f, 44f, 22f, 80f);
                corpoSombra.lineTo(3.2f, 80f); corpoSombra.lineTo(3.2f, 52f); corpoSombra.close();
                corpoSombra.moveTo(-26.5f, 34f); corpoSombra.cubicTo(-24.5f, 44f, -26f, 56f, -30f, 80f); corpoSombra.lineTo(-40f, 80f); corpoSombra.cubicTo(-34f, 60f, -30f, 46f, -26.5f, 34f); corpoSombra.close();
                break;
            default:
                b.quadTo(0, 26.6f, 6.6f, 21.8f);  // gola redonda
                b.cubicTo(9f, 24.6f, 13.5f, 26.2f, 20, 27.2f);
                b.cubicTo(34, 29.5f, 46, 36f, 52, 50);
                b.lineTo(64, 80); b.close();
                corpoSombra.moveTo(-6.4f, 22.6f); corpoSombra.quadTo(0, 30f, 6.4f, 22.6f); corpoSombra.quadTo(0, 26.8f, -6.4f, 22.6f); corpoSombra.close();
                corpoSombra.moveTo(8f, 30f); corpoSombra.cubicTo(16f, 34f, 22f, 44f, 23f, 80f); corpoSombra.lineTo(10f, 80f); corpoSombra.cubicTo(12f, 56f, 11f, 40f, 8f, 30f); corpoSombra.close();
                corpoSombra.moveTo(-26.5f, 34f); corpoSombra.cubicTo(-24.5f, 44f, -26f, 56f, -30f, 80f); corpoSombra.lineTo(-40f, 80f); corpoSombra.cubicTo(-34f, 60f, -30f, 46f, -26.5f, 34f); corpoSombra.close();
                if (ap.tipoRoupa == Aparencia.Roupa.MOLETOM) {
                    // capuz franzido atrás do pescoço e caindo nos ombros
                    golaAtras.moveTo(-17f, 29f);
                    golaAtras.cubicTo(-19f, 22f, -13f, 17.5f, -6f, 18.5f);
                    golaAtras.lineTo(6f, 18.5f);
                    golaAtras.cubicTo(13f, 17.5f, 19f, 22f, 17f, 29f);
                    golaAtras.cubicTo(12f, 27.5f, 9f, 26f, 6.6f, 22f);
                    golaAtras.lineTo(-6.6f, 22f);
                    golaAtras.cubicTo(-9f, 26f, -12f, 27.5f, -17f, 29f);
                    golaAtras.close();
                    dobras.moveTo(-2.6f, 27f); dobras.cubicTo(-3.2f, 31f, -2.4f, 34f, -3.4f, 38f);   // cordões
                    dobras.moveTo(2.6f, 27f); dobras.cubicTo(3.0f, 31f, 2.2f, 34f, 3.0f, 37f);
                    dobras.moveTo(0, 26.4f); dobras.lineTo(0, 80);                                   // zíper
                    dobras.moveTo(-27f, 29f); dobras.cubicTo(-25.5f, 36f, -26f, 44f, -28f, 54f);
                    dobras.moveTo(27f, 29f); dobras.cubicTo(25.5f, 36f, 26f, 44f, 28f, 54f);
                } else {
                    dobras.moveTo(-6.9f, 22.6f); dobras.quadTo(0, 28.4f, 6.9f, 22.6f);  // ribana da gola
                    dobras.moveTo(-28f, 30f); dobras.cubicTo(-26.5f, 36f, -27f, 42f, -29f, 50f);
                    dobras.moveTo(28f, 30f); dobras.cubicTo(26.5f, 36f, 27f, 42f, 29f, 50f);
                    dobras.moveTo(-14f, 40f); dobras.quadTo(-9f, 44f, -11f, 50f);   // dobrinhas do tecido
                    dobras.moveTo(13f, 41f); dobras.quadTo(9f, 45f, 10f, 51f);
                    estrela(estampa, 0, 39.5f, 4.0f, 1.7f, -90);  // estampa original: uma estrelinha
                }
        }
        // luz no alto dos ombros
        corpoLuz.moveTo(-44f, 38f); corpoLuz.cubicTo(-38f, 31.5f, -30f, 28.8f, -21f, 27.8f); corpoLuz.cubicTo(-30f, 30.5f, -37f, 34f, -44f, 38f); corpoLuz.close();
        corpoLuz.moveTo(44f, 38f); corpoLuz.cubicTo(38f, 31.5f, 30f, 28.8f, 21f, 27.8f); corpoLuz.cubicTo(30f, 30.5f, 37f, 34f, 44f, 38f); corpoLuz.close();
    }

    static void estrela(Path e, float cx, float cy, float rFora, float rDentro, float giro) {
        for (int i = 0; i < 10; i++) {
            double a = Math.toRadians(giro + i * 36);
            float r = i % 2 == 0 ? rFora : rDentro;
            float x = cx + (float) (Math.cos(a) * r), y = cy + (float) (Math.sin(a) * r);
            if (i == 0) e.moveTo(x, y); else e.lineTo(x, y);
        }
        e.close();
    }

    /** Uma mecha da franja: raiz larga escondida sob o topo da cabeça, afinando até a ponta, com as bordas curvas. */
    private static void mecha(Path f, float raizE, float raizD, float pontaX, float pontaY, float curva, boolean fechar) {
        float ry = -27f, h = pontaY - ry, w = raizD - raizE;
        f.moveTo(raizE, ry);
        f.cubicTo(raizE - 0.6f, ry + h * 0.5f, pontaX - w * 0.32f + curva, pontaY - h * 0.22f, pontaX, pontaY);
        f.cubicTo(pontaX + w * 0.22f + curva, pontaY - h * 0.3f, raizD + 0.6f, ry + h * 0.48f, raizD, ry);
        if (fechar) f.close();
    }

    /** A sombra de cel de uma mecha: a metade de dentro, do meio para baixo, com borda serrilhada de célula. */
    private static void sombraMecha(Path f, float raizE, float raizD, float pontaX, float pontaY, float curva) {
        float ry = -27f, h = pontaY - ry, w = raizD - raizE;
        float meio = raizE + w * 0.55f, y0 = ry + h * 0.35f;
        f.moveTo(meio, y0);
        f.quadTo(meio - w * 0.06f + curva * 0.5f, ry + h * 0.72f, pontaX + (raizD > 0 ? -0.1f : 0.1f), pontaY - 0.3f);
        f.cubicTo(pontaX + w * 0.12f + curva, pontaY - h * 0.38f, raizD + 0.3f, ry + h * 0.5f, raizD - w * 0.04f, y0 - h * 0.05f);
        f.lineTo(meio + w * 0.12f, y0 + h * 0.08f);
        f.close();
    }

    /** Franja (mechas uma por cima da outra, cada uma com sombra), topo da cabeça e mechas dos lados do rosto. */
    private void montarFranja() {
        topoCabeca.reset(); contornoTopo.reset(); topoSombra.reset(); mechasFranja.clear(); bordasFranja.clear(); sombrasFranja.clear();
        mechasLado.reset(); mechasLadoSombra.reset(); fiosTopo.reset(); brilhoCabelo.reset(); fiosLado.clear();
        if (ap.estilo == Aparencia.Estilo.LONGO || ap.estilo == Aparencia.Estilo.ONDULADO)
            for (float[] f : LADO_LONGO) for (int lado = -1; lado <= 1; lado += 2) fiosLado.add(new Mecha(lado, f));
        float[][] m;  // raiz esquerda, raiz direita, ponta x, ponta y, curva (desenhadas nesta ordem: as de cima por último)
        if (ap.franja == Aparencia.Franja.LADO) {
            m = new float[][]{
                    {9f, 19.5f, 16.8f, -4.5f, 1.2f}, {-19.5f, -8f, -17.8f, 1.5f, -1.8f},
                    {3f, 14f, 11.4f, -10.8f, 0.8f}, {-14f, -2f, -12.8f, -4.0f, -2.4f},
                    {-4f, 8f, 4.0f, -11.6f, -1.6f}, {-10f, 3f, -6.6f, -7.6f, -2.6f}, {-1.5f, 3.5f, -1.6f, -6.4f, -1.4f}};
        } else {
            m = new float[][]{
                    {10f, 21f, 18.2f, -1.5f, 1.2f}, {-21f, -10f, -18.0f, -1.5f, -1.2f},
                    {6f, 15f, 13.2f, -7.4f, 1.0f}, {-15f, -6f, -12.8f, -8.2f, -1.0f}, {11f, 17f, 16.4f, -9.6f, 0.8f},
                    {0f, 10f, 6.4f, -10.4f, 0.6f}, {-10f, 0f, -5.6f, -10.8f, -0.5f}, {3.5f, 8f, 3.4f, -12.4f, 0.2f}, {-3f, 3f, 0.6f, -6.8f, 0.3f}};
        }
        for (float[] x : m) {
            Path q = new Path(), borda = new Path(), sombra = new Path();
            mecha(q, x[0], x[1], x[2], x[3], x[4], true);
            mecha(borda, x[0], x[1], x[2], x[3], x[4], false);  // contorno sem a raiz (fica escondida)
            sombraMecha(sombra, x[0], x[1], x[2], x[3], x[4]);
            mechasFranja.add(q); bordasFranja.add(borda); sombrasFranja.add(sombra);
        }
        Path t = topoCabeca;  // topo: cobre as raízes das mechas
        t.moveTo(-20.2f, -2f);
        t.cubicTo(-23.6f, -14f, -24f, -30f, -15.5f, -37.8f);
        t.cubicTo(-8f, -44.6f, 8f, -44.6f, 15.5f, -37.8f);
        t.cubicTo(24f, -30f, 23.6f, -14f, 20.2f, -2f);
        t.lineTo(15.5f, -18f); t.quadTo(0, -26f, -15.5f, -18f);
        t.close();
        contornoTopo.moveTo(-20.2f, -2f);
        contornoTopo.cubicTo(-23.6f, -14f, -24f, -30f, -15.5f, -37.8f);
        contornoTopo.cubicTo(-8f, -44.6f, 8f, -44.6f, 15.5f, -37.8f);
        contornoTopo.cubicTo(24f, -30f, 23.6f, -14f, 20.2f, -2f);
        // sombra no lado direito do topo (a luz vem da esquerda)
        topoSombra.moveTo(10f, -40.6f);
        topoSombra.cubicTo(19f, -36f, 23.6f, -26f, 22.6f, -12f);
        topoSombra.lineTo(20.2f, -2f); topoSombra.lineTo(17f, -12f);
        topoSombra.cubicTo(17.5f, -24f, 15f, -33f, 10f, -40.6f);
        topoSombra.close();

        // fios no topo, seguindo a curva da cabeça
        fiosTopo.moveTo(2.5f, -43.5f); fiosTopo.quadTo(-1.5f, -40f, -4.5f, -37f);  // risca do cabelo
        fiosTopo.moveTo(2.5f, -43.5f); fiosTopo.quadTo(6.5f, -40.5f, 9f, -38f);
        fiosTopo.moveTo(-9f, -39f); fiosTopo.quadTo(-14f, -33f, -15.5f, -27f);
        fiosTopo.moveTo(13f, -38f); fiosTopo.quadTo(17f, -33f, 18f, -27f);
        // brilho (anel de luz de anime): faixa em arco com a borda de baixo em dentes, como na célula
        float[] dentes = {0.6f, 2.4f, 1.0f, 3.0f, 1.4f, 2.2f, 0.8f, 2.8f, 1.2f, 2.0f, 0.9f, 2.5f, 1.1f, 1.8f, 0.7f};
        int nb = dentes.length - 1;
        for (int i = 0; i <= nb; i++) {
            double ang = Math.toRadians(208 + 104.0 * i / nb);
            float x = (float) (Math.cos(ang) * 19.6), y = -19.5f + (float) (Math.sin(ang) * 16.4);
            if (i == 0) brilhoCabelo.moveTo(x, y); else brilhoCabelo.lineTo(x, y);
        }
        for (int i = nb; i >= 0; i--) {
            double ang = Math.toRadians(208 + 104.0 * i / nb);
            float fade = (float) Math.sin(Math.PI * (0.15 + 0.85 * i / nb));
            float d = dentes[i] * fade;
            float x = (float) (Math.cos(ang) * (19.6 - d)), y = -19.5f + (float) (Math.sin(ang) * (16.4 - d));
            brilhoCabelo.lineTo(x, y);
        }
        brilhoCabelo.close();

        // mechas dos lados do rosto (na frente das orelhas), compridas sobre o peito no cabelo longo
        float fim = ap.estilo == Aparencia.Estilo.CURTO ? 8f : ap.estilo == Aparencia.Estilo.LONGO || ap.estilo == Aparencia.Estilo.ONDULADO ? 40f : 16f;
        boolean onda = ap.estilo == Aparencia.Estilo.ONDULADO;
        for (int s = -1; s <= 1; s += 2) {
            Path q = mechasLado;
            q.moveTo(s * 14.2f, -17f);
            q.cubicTo(s * 18f, -18f, s * 20.4f, -14f, s * 20.6f, -8f);
            if (onda) {
                q.cubicTo(s * 23.5f, 2f, s * 18.5f, 10f, s * 21.5f, 19f);
                q.cubicTo(s * 24.5f, 27f, s * 19.5f, 33f, s * 22.5f, fim + 1);
                q.cubicTo(s * 17.5f, 32f, s * 21f, 26f, s * 18.5f, 19f);
                q.cubicTo(s * 16f, 11f, s * 19.5f, 3f, s * 16.2f, -7f);
            } else {
                q.cubicTo(s * 21.2f, 4f, s * 21.4f, fim * 0.62f, s * (20.8f + (fim > 30 ? 3.2f : 0)), fim);
                q.cubicTo(s * 18.8f, fim * 0.62f, s * 17.6f, 4f, s * 16.2f, -7f);
            }
            q.close();
            // segunda mecha mais fina por fora (volume)
            if (fim > 12) {
                q.moveTo(s * 19.6f, -10f);
                q.cubicTo(s * 23.4f, 2f, s * 24.2f, fim * 0.55f, s * (24.5f + (fim > 30 ? 2.5f : 0)), fim * 0.82f);
                q.cubicTo(s * 21.8f, fim * 0.5f, s * 21.4f, 4f, s * 19.6f, -10f);
                q.close();
            }
            // sombra da mecha: a beirada de dentro
            Path ss = mechasLadoSombra;
            ss.moveTo(s * 16.4f, -6f);
            ss.cubicTo(s * 17.6f, 4f, s * 18.6f, fim * 0.6f, s * (20.6f + (fim > 30 ? 3f : 0)), fim - 0.5f);
            ss.cubicTo(s * 19.4f, fim * 0.55f, s * 18.6f, 4f, s * 17.8f, -6f);
            ss.close();
        }
    }
    // ------------------------------------------------------------------ animação
    private static float suave(float atual, float alvo, float dtMs, float tauMs) {
        if (dtMs <= 0) return atual;
        float k = 1f - (float) Math.exp(-dtMs / tauMs);
        return atual + (alvo - atual) * k;
    }

    private float aleat(float a, float b) { return a + rnd.nextFloat() * (b - a); }

    /** Quanto o piscar fecha o olho agora (0 aberto, 1 fechado). */
    private float piscar(long agora) {
        long d = agora - piscaEm;
        if (d < 0) return 0;
        if (d > piscaDur) {
            if (piscaDupla) { piscaDupla = false; piscaEm = agora + 90; return 0; }
            piscaEm = agora + (long) aleat(2200, 5600);
            piscaDupla = rnd.nextFloat() < 0.18f;
            piscaDur = (long) aleat(150, 190);
            return 0;
        }
        float f = d / (float) piscaDur;  // fecha rápido, abre mais devagar
        float q = f < 0.38f ? f / 0.38f : f < 0.5f ? 1f : 1f - (f - 0.5f) / 0.5f;
        return q * q * (3 - 2 * q);  // entra e sai devagar (sem degrau)
    }

    private void atualizar(long agora) {
        float dt = ultimo < 0 ? 16 : Math.min(250, agora - ultimo);
        ultimo = agora;
        long noEstado = agora - t0Estado;

        // humor: o que ela sente + a reação da última resposta (passa em ~12 s)
        float dec = Math.max(0, 1f - (agora - marcaEm) / 12000f);
        float a = Math.max(-1, Math.min(1, afeto / 500f + marca * 0.18f * dec));
        float sorrisoA = Math.max(-0.7f, Math.min(1f, 0.22f + 0.72f * a));
        float ruborA = 0.12f + Math.max(0, Math.min(1, (afeto - 60) / 380f)) * 0.8f + Math.max(0, marca) * 0.1f * dec;
        float raivaA = Math.max(0, Math.min(1, -a * 1.6f - 0.18f));
        gestos.atualizar(agora, estado, a, "falando".equals(estado) && agora - volumeEm < 160 ? volume : 0);
        float sobeA = 0, abertA = 1, fechadaA = 0, inclA = gestos.deriva + gestos.incl;  // sem ciclo fixo: ruído suave + gestos
        float felizA = Math.max(marca >= 2 && agora - marcaEm < 2200 ? 1 : 0, gestos.feliz);
        ruborA += gestos.rubor;
        float amorA = a > 0.66f ? 1 : 0;
        boolean olharLivre = true;
        float alvoX = gxAlvo, alvoY = gyAlvo;

        switch (estado) {
            case "ouvindo":
                sobeA = 0.7f; abertA = 1.08f; inclA += 5.5f; olharLivre = false; alvoX = 0.12f; alvoY = -0.05f;
                sorrisoA = Math.max(sorrisoA, 0.1f);
                break;
            case "pensando":
                sobeA = 0.35f; inclA -= 4.5f; olharLivre = false;
                alvoX = -0.62f + 0.08f * (float) Math.sin(noEstado / 600.0); alvoY = -0.75f;
                sorrisoA *= 0.4f;
                break;
            case "executando":
                raivaA = Math.max(raivaA, 0.18f); olharLivre = false; alvoX = 0.45f; alvoY = 0.6f; abertA = 0.9f;
                break;
            case "pausado":
            case "semPython":
                fechadaA = 1; inclA = 7f + (float) Math.sin(agora / 5000.0 * 2 * Math.PI) * 1.2f; sorrisoA = 0.12f; raivaA = 0; olharLivre = false;
                alvoX = 0; alvoY = 0.2f;
                break;
            case "falando":
                olharLivre = true;
                break;
            default:
        }

        // olhar passeando (em espera e falando)
        if (olharLivre && agora >= proximoOlhar) {
            if (rnd.nextFloat() < 0.45f) { gxAlvo = 0; gyAlvo = 0; }
            else { gxAlvo = aleat(-0.7f, 0.7f); gyAlvo = aleat(-0.45f, 0.35f); }
            proximoOlhar = agora + (long) aleat("falando".equals(estado) ? 700 : 1300, "falando".equals(estado) ? 1800 : 3800);
            alvoX = gxAlvo; alvoY = gyAlvo;
        }
        if (gestos.olharPeso > 0) { alvoX += (gestos.gx - alvoX) * gestos.olharPeso; alvoY += (gestos.gy - alvoY) * gestos.olharPeso; }
        gx = suave(gx, alvoX, dt, 55); gy = suave(gy, alvoY, dt, 55);

        sorriso = suave(sorriso, sorrisoA, dt, 260);
        rubor = suave(rubor, ruborA, dt, 400);
        raiva = suave(raiva, raivaA, dt, 260);
        sobeSobr = suave(sobeSobr, sobeA, dt, 180);
        abertura = suave(abertura, abertA, dt, 160);
        fechada = suave(fechada, fechadaA, dt, 300);
        feliz = suave(feliz, felizA, dt, 140);
        amor = suave(amor, amorA, dt, 500);
        incl = suave(incl, inclA, dt, 380);

        // boca: letras da palavra do TTS; sem palavra há mais de 350 ms, sílabas inventadas
        boolean comVolume = agora - volumeEm < 160;
        if ("falando".equals(estado) && comVolume) {
            // a boca abre pelo som de verdade; a letra da palavra (se o TTS avisou) só escolhe o formato
            if (palavra != null && agora - palavraEm <= palavraDur) {
                int n = letras(palavra);
                int i = (int) Math.min(n - 1, (agora - palavraEm) * n / Math.max(1, palavraDur));
                visema(letraN(palavra, i));
            } else bocaLargAlvo = 0.65f;
            float v = volume < 0.06f ? 0 : Math.min(1f, (volume - 0.06f) * 1.35f);
            bocaAbAlvo = v * (bocaLargAlvo < 0.45f ? 0.8f : 1f);
        } else if ("falando".equals(estado)) {
            if (palavra != null && agora - palavraEm <= palavraDur) {
                int n = letras(palavra);
                int i = (int) Math.min(n - 1, (agora - palavraEm) * n / Math.max(1, palavraDur));
                visema(letraN(palavra, i));
            } else if (agora - ultimaPalavra > 350) {
                if (agora >= proximaSilaba) {
                    boolean pausa = rnd.nextFloat() < 0.14f;
                    bocaAbAlvo = pausa ? 0.04f : aleat(0.25f, 0.9f);
                    bocaLargAlvo = aleat(0.35f, 0.85f);
                    proximaSilaba = agora + (long) aleat(85, 150);
                }
            } else { bocaAbAlvo = 0.1f; }
        } else {
            bocaAbAlvo = "pausado".equals(estado) || "semPython".equals(estado) ? 0.08f : 0;
            bocaLargAlvo = 0.5f;
        }
        if (!"falando".equals(estado)) bocaAbAlvo = Math.max(bocaAbAlvo, gestos.boca);
        else bocaAbAlvo = Math.max(bocaAbAlvo, gestos.boca * 0.6f);
        bocaAb = suave(bocaAb, bocaAbAlvo, dt, 40);
        bocaLarg = suave(bocaLarg, bocaLargAlvo, dt, 50);
    }

    static char letraN(String w, int n) {
        int k = 0;
        for (int i = 0; i < w.length(); i++) { char c = w.charAt(i); if (Character.isLetter(c)) { if (k == n) return c; k++; } }
        return 'a';
    }

    /** Formato da boca para a letra (pt-BR): abertura e largura. */
    private void visema(char c) {
        switch (c) {
            case 'a': case 'á': case 'à': case 'â': case 'ã': bocaAbAlvo = 0.92f; bocaLargAlvo = 0.72f; break;
            case 'e': case 'é': case 'ê': bocaAbAlvo = 0.5f; bocaLargAlvo = 0.95f; break;
            case 'i': case 'í': case 'y': bocaAbAlvo = 0.3f; bocaLargAlvo = 1f; break;
            case 'o': case 'ó': case 'ô': case 'õ': bocaAbAlvo = 0.75f; bocaLargAlvo = 0.36f; break;
            case 'u': case 'ú': case 'w': bocaAbAlvo = 0.4f; bocaLargAlvo = 0.26f; break;
            case 'm': case 'b': case 'p': bocaAbAlvo = 0f; bocaLargAlvo = 0.55f; break;
            case 'f': case 'v': bocaAbAlvo = 0.12f; bocaLargAlvo = 0.7f; break;
            case 'l': case 'n': case 't': case 'd': case 's': case 'z': case 'r': bocaAbAlvo = 0.3f; bocaLargAlvo = 0.7f; break;
            default: bocaAbAlvo = 0.35f; bocaLargAlvo = 0.6f;
        }
    }

    /** Intervalo até o próximo quadro: rápido só enquanto algo mexe de verdade (piscar, olhar, boca, troca de expressão). */
    public int proximoQuadroMs(long agora) {
        boolean pisca = agora >= piscaEm - 20 && agora <= piscaEm + piscaDur + 20;
        boolean mexendo = pisca || Math.abs(gx - gxAlvo) > 0.03f || Math.abs(gy - gyAlvo) > 0.03f || Math.abs(bocaAb - bocaAbAlvo) > 0.03f
                || feliz > 0.02f && feliz < 0.98f || agora - t0Estado < 700;
        if (arte != null) return "pausado".equals(estado) || "semPython".equals(estado) ? 33 : 16;  // a arte respira e balança o cabelo: 60 fps
        if ("falando".equals(estado) || mexendo) return 33;
        if ("ouvindo".equals(estado) || "pensando".equals(estado)) return 66;
        if ("pausado".equals(estado) || "semPython".equals(estado)) return 250;
        long ate = piscaEm - agora;  // em espera: lento, mas acorda a tempo da próxima piscada e do próximo olhar
        long ateOlhar = proximoOlhar - agora;
        return (int) Math.max(33, Math.min(180, Math.min(ate - 15, ateOlhar)));
    }


    // ------------------------------------------------------------------ desenho
    /** Desenha centrado em (0,0) do canvas, no raio {@code raio} (px do canvas atual). */
    public void desenhar(Canvas c, float raio, long agora) { desenhar(c, raio, agora, true); }

    /** {@code recortar}: corta no círculo com clipPath. No celular quem chama é o {@link RostoQuadro}, que desenha sem
     *  recorte num bitmap e apaga fora do círculo com borda suave (o clipPath da GPU deixa a borda serrilhada). */
    public void desenhar(Canvas c, float raio, long agora, boolean recortar) {
        if (arte != null) { desenharArte(c, raio, 1f, agora); return; }
        atualizar(agora);
        float sono = fechada;
        float piscada = sono > 0.5f ? 0 : piscar(agora);
        float resp = (float) Math.sin(agora / (sono > 0.5f ? 5200.0 : 4000.0) * 2 * Math.PI);

        c.save();
        c.scale(raio / R, raio / R);
        if (recortar) c.clipPath(circulo);

        // fundo: noite com estrelinhas
        ps.setShader(shFundo); ps.setStyle(Paint.Style.FILL); ps.setAlpha(255);
        c.drawCircle(0, 0, R, ps);
        estrelasDoFundo(c, agora);

        float hx = gx * 0.6f, hy = resp * 0.3f;  // a cabeça acompanha um pouco o olhar e a respiração

        // cabelo de trás (vai com a cabeça)
        c.save();
        cabeca(c, hx * 0.5f - gx * 0.5f, hy);
        preencher(c, rabos, cCabelo);
        preencher(c, rabosSombra, cCabeloSombra);
        linha(c, rabos, cCabeloLinha, 0.5f, 0.9f);
        ps.setShader(shCabeloAtras); ps.setAlpha(255); c.drawPath(cabeloAtras, ps);
        c.save(); c.clipPath(cabeloAtras); preencher(c, cabeloAtrasSombra, cCabeloFundo); c.restore();
        linha(c, cabeloAtras, cCabeloLinha, 0.5f, 0.9f);
        desenharMechas(c, fiosAtras, cCabeloSombra, cCabeloFundo, 4f, 56f);
        c.restore();

        // corpo (respira)
        c.save();
        c.translate(0, resp * 0.45f);
        if (ap.tipoRoupa == Aparencia.Roupa.MOLETOM) { preencher(c, golaAtras, cRoupaSombra); linha(c, golaAtras, cRoupaLinha, 0.5f, 0.9f); }
        if (ap.acessorios.contains(Aparencia.FONE)) aroFone(c);
        ps.setShader(shPescoco); ps.setAlpha(255); c.drawPath(pescoco, ps);
        c.save();  // sombra do queixo no pescoço (o rosto vem por cima)
        c.clipPath(pescoco);
        c.translate(hx * 0.8f, 0);
        preencher(c, sombraQueixo, cPeleSombra2);
        c.restore();
        linha(c, pescoco, cPeleLinha, 0.45f, 0.7f);
        if (ap.tipoRoupa == Aparencia.Roupa.JAQUETA) {
            preencher(c, camiseta, cCamiseta);
            preencher(c, camisetaSombra, cCamisetaSombra);
        }
        linha(c, clavicula, cPeleLinha, 0.35f, ap.tipoRoupa == Aparencia.Roupa.MOLETOM ? 0 : 0.45f);
        preencher(c, corpo, cRoupa);
        preencher(c, corpoSombra, cRoupaSombra);
        preencher(c, corpoLuz, alfa(cRoupaClara, 0.8f));
        linha(c, dobras, cRoupaLinha, 0.45f, 0.85f);
        linha(c, corpo, cRoupaLinha, 0.55f, 1f);
        if (ap.tipoRoupa == Aparencia.Roupa.MOLETOM) {  // ponteiras dos cordões
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(claro(cRoupa, 0.75f)); c.drawCircle(-3.4f, 38.4f, 0.7f, p); c.drawCircle(3.0f, 37.4f, 0.7f, p);
        }
        if (!estampa.isEmpty()) { preencher(c, estampa, alfa(cAcento, 0.95f)); linha(c, estampa, escuro(cAcento, 0.5f), 0.35f, 0.8f); }
        if (ap.acessorios.contains(Aparencia.FONE)) conchasFone(c);
        c.restore();

        // cabeça
        c.save();
        cabeca(c, hx, hy);
        preencher(c, orelhas, cPele);
        linha(c, orelhas, cPeleLinha, 0.45f, 0.85f);
        preencher(c, face, cPele);
        // sombras de cel no rosto: debaixo da franja e das mechas dos lados (só dentro do rosto)
        c.save();
        c.clipPath(face);
        c.translate(0.5f + gx * 0.2f, 2.0f);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cPeleSombra);
        for (Path q : mechasFranja) c.drawPath(q, p);
        c.drawPath(topoCabeca, p);
        c.translate(-0.5f, -1f);
        c.drawPath(mechasLado, p);
        c.restore();
        linha(c, contornoFace, cPeleLinha, 0.5f, 0.95f);
        // sombra do queixo no pescoço (fica atrás do rosto, mas desenhada aqui por cima do pescoço)

        // traços do rosto (movem um pouco mais que a cabeça: dá ideia de virar)
        c.save();
        c.translate(gx * 1.0f, gy * 0.6f);
        bochechas(c);
        olhos(c, piscada, sono);
        sobrancelhas(c);
        nariz(c);
        desenharBoca(c);
        if (ap.acessorios.contains(Aparencia.OCULOS)) oculos(c);
        c.restore();

        // franja e mechas da frente (parallax menor que os traços)
        c.save();
        c.translate(gx * 0.45f, 0);
        if (fiosLado.isEmpty()) {
            preencher(c, mechasLado, cCabelo);
            preencher(c, mechasLadoSombra, cCabeloSombra);
            if (ap.mechas != 0) pontasColoridas(c, mechasLado, 16f, 44f);
            linha(c, mechasLado, cCabeloLinha, 0.5f, 0.95f);
        } else desenharMechas(c, fiosLado, cCabelo, cCabeloSombra, 8f, 42f);
        for (int i = 0; i < mechasFranja.size(); i++) {  // as mechas primeiro: o topo da cabeça cobre as raízes
            ps.setShader(shFranja); ps.setAlpha(255); c.drawPath(mechasFranja.get(i), ps);
            preencher(c, sombrasFranja.get(i), cCabeloSombra);
            if (ap.mechas != 0) pontasColoridas(c, mechasFranja.get(i), -12f, 0f);
            linha(c, bordasFranja.get(i), cCabeloLinha, 0.38f, 0.75f);
        }
        ps.setShader(shTopo); ps.setAlpha(255); c.drawPath(topoCabeca, ps);
        preencher(c, topoSombra, cCabeloSombra);
        linha(c, fiosTopo, cCabeloSombra, 0.45f, 0.7f);
        preencher(c, brilhoCabelo, alfa(cCabeloClaro, 0.6f));
        linha(c, contornoTopo, cCabeloLinha, 0.5f, 0.95f);
        if (ap.acessorios.contains(Aparencia.ESTRELA)) presilha(c);
        if (ap.acessorios.contains(Aparencia.LACO)) laco(c);
        if (ap.estilo == Aparencia.Estilo.RABO) prendedor(c, 16.5f, -36.5f);
        if (ap.estilo == Aparencia.Estilo.CHIQUINHA) { prendedor(c, 19.5f, -31f); prendedor(c, -19.5f, -31f); }
        c.restore();

        if (sono > 0.5f) zzz(c, agora);
        c.restore();  // cabeça
        c.restore();  // escala do círculo
    }

    private void desenharMechas(Canvas c, ArrayList<Mecha> ms, int base, int sombra, float pontaDe, float pontaAte) {
        for (Mecha m : ms) {
            preencher(c, m.forma, base);
            preencher(c, m.sombra, sombra);
            if (ap.mechas != 0) pontasColoridas(c, m.forma, pontaDe, pontaAte);
            linha(c, m.borda, cCabeloLinha, 0.45f, 0.95f);
        }
    }

    /** As pontas da cor das mechas: o fim de cada mecha (de {@code y0} para baixo) ganha a cor, num degradê. */
    private void pontasColoridas(Canvas c, Path mecha, float y0, float y1) {
        ps.setShader(new LinearGradient(0, y0, 0, y1, new int[]{alfa(cPontas, 0), alfa(cPontas, 0.85f)}, null, Shader.TileMode.CLAMP));
        ps.setAlpha(255);
        c.drawPath(mecha, ps);
    }

    /** Transformação da cabeça: inclina em volta do pescoço. */
    private void cabeca(Canvas c, float dx, float dy) {
        c.translate(dx, dy);
        c.rotate(incl, 0, PIVO_Y);
    }

    private void preencher(Canvas c, Path path, int cor) {
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cor);
        c.drawPath(path, p);
    }

    private void linha(Canvas c, Path path, int cor, float largura, float a) {
        if (a <= 0) return;
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(largura);
        pl.setStrokeCap(Paint.Cap.ROUND); pl.setStrokeJoin(Paint.Join.ROUND);
        pl.setColor(alfa(cor, a * (Color.alpha(cor) / 255f)));
        c.drawPath(path, pl);
    }

    private static final float[][] ESTRELAS = {{-36, -30, 0.8f}, {-28, -42, 0.55f}, {33, -33, 0.75f}, {40, -14, 0.5f}, {-41, -8, 0.55f}, {26, -43, 0.45f}, {-19, -46, 0.4f}, {38, 4, 0.45f}};

    private void estrelasDoFundo(Canvas c, long agora) {
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < ESTRELAS.length; i++) {
            float[] e = ESTRELAS[i];
            float brilho = 0.3f + 0.35f * (float) (0.5 + 0.5 * Math.sin(agora / 1700.0 + i * 1.9));
            p.setColor(alfa(0xFFBFD8FF, brilho));
            c.drawCircle(e[0], e[1], e[2], p);
        }
    }

    private void bochechas(Canvas c) {
        float r = Math.max(0, Math.min(1, rubor));
        if (r < 0.02f) return;
        for (int s = -1; s <= 1; s += 2) {
            float cx = s * 9.4f, cy = 2.6f;
            ps.setShader(s < 0 ? shRuborE : shRuborD);
            ps.setAlpha(Math.round(255 * r));
            rf.set(cx - 4f, cy - 2f, cx + 4f, cy + 2f);
            c.drawOval(rf, ps);
            if (r > 0.55f) {  // tracinhos de vergonha
                pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.4f); pl.setStrokeCap(Paint.Cap.ROUND);
                pl.setColor(alfa(0xFFE0506A, (r - 0.55f) * 1.6f));
                for (int k = -1; k <= 1; k++) c.drawLine(cx + k * 1.3f + 0.6f, cy - 0.9f, cx + k * 1.3f - 0.3f, cy + 0.8f, pl);
            }
        }
    }

    private static float bump(float t, float a, float pw) {
        if (t <= 0 || t >= 1) return 0;
        return (float) Math.pow(Math.sin(Math.PI * Math.pow(t, a)), pw);
    }

    private static final int N = 14;
    private final float[] topo = new float[N + 1], base = new float[N + 1], xs = new float[N + 1];

    /** Pálpebras de um olho: {@code s} = +1 olho da direita (na tela), -1 da esquerda. Olho amendoado, canto de fora
     *  um pouco mais alto. */
    private void palpebras(int s, float aberto, float squint, float raivaLado, float tristeLado) {
        for (int i = 0; i <= N; i++) {
            float t = i / (float) N;               // 0 dentro, 1 fora
            float u = -L + 2 * L * t;
            float linhaY = OLHO_Y + 0.9f - 1.1f * t;
            float topAberto = linhaY - 5.9f * bump(t, 1.2f, 0.6f);
            topAberto += raivaLado * 1.8f * (1 - t) * bump(t, 1f, 0.5f) - tristeLado * 0.9f * t * bump(t, 1f, 0.5f);
            float fechadaNormal = linhaY + 0.9f * bump(t, 1f, 0.9f);
            float fechadaFeliz = linhaY - 1.9f * bump(t, 1f, 0.9f);
            float fechadaY = fechadaNormal + (fechadaFeliz - fechadaNormal) * feliz;
            float bot = linhaY + 2.1f * bump(t, 0.9f, 0.8f);
            bot -= squint * 1.6f * bump(t, 0.95f, 0.85f);
            float top = fechadaY + (topAberto - fechadaY) * aberto;
            if (bot < top) bot = top;
            xs[i] = s * OLHO_X + s * u; topo[i] = top; base[i] = bot;
        }
    }

    private void olhos(Canvas c, float piscada, float sono) {
        float rv = Math.max(0, Math.min(1, raiva));
        float squint = rv * 0.38f + amor * 0.12f + Math.max(0, sorriso - 0.6f) * 0.5f;
        float aberto = Math.max(0, Math.min(1.12f, abertura * (1 - piscada))) * (1 - sono) * (1 - feliz);
        for (int s = -1; s <= 1; s += 2) {
            palpebras(s, Math.min(1, aberto), squint, rv, Math.max(0, -sorriso - 0.2f));
            olho.reset();
            olho.moveTo(xs[0], topo[0]);
            for (int i = 1; i <= N; i++) olho.lineTo(xs[i], topo[i]);
            for (int i = N; i >= 0; i--) olho.lineTo(xs[i], base[i]);
            olho.close();

            if (aberto > 0.1f) {
                ps.setShader(shBranco); ps.setAlpha(255);
                c.drawPath(olho, ps);
                c.save();
                c.clipPath(olho);
                iris(c, s * OLHO_X + gx * 1.4f + s * 0.15f, OLHO_Y - 1.2f + gy * 1.0f);
                tmp.reset(); tmp.moveTo(xs[0], topo[0]);  // sombra da pálpebra de cima por dentro
                for (int i = 1; i <= N; i++) tmp.lineTo(xs[i], topo[i]);
                linha(c, tmp, sombra(ap.olhos, 0.5f), 1.2f, 0.5f);
                c.restore();
                cilios(c, s, true);
                tmp.reset();  // linha de baixo: fina, do meio para fora
                int i0 = (int) (N * 0.45f);
                for (int i = i0; i <= N - 1; i++) { if (i == i0) tmp.moveTo(xs[i], base[i] + 0.15f); else tmp.lineTo(xs[i], base[i] + 0.15f); }
                linha(c, tmp, cCilio, 0.42f, 0.75f);
                tmp.reset();  // dobra da pálpebra
                for (int i = 3; i <= N - 1; i++) { float y = topo[i] - 1.35f - 0.2f * (1 - aberto); if (i == 3) tmp.moveTo(xs[i], y); else tmp.lineTo(xs[i], y); }
                linha(c, tmp, cPeleLinha, 0.35f, 0.55f * Math.min(1, aberto));
            } else {
                cilios(c, s, false);
            }
        }
    }

    private void cilios(Canvas c, int s, boolean aberto) {
        if (aberto) {
            cilio.reset();
            cilio.moveTo(xs[0], topo[0] + 0.15f);
            for (int i = 1; i <= N; i++) cilio.lineTo(xs[i], topo[i]);
            float ox = xs[N], oy = topo[N];
            cilio.quadTo(ox + s * 1.0f, oy - 0.2f, ox + s * 2.1f, oy - 1.6f);  // rabinho do cílio
            cilio.quadTo(ox + s * 0.8f, oy - 1.3f, ox - s * 0.3f, oy - 1.4f);
            for (int i = N - 1; i >= 0; i--) {
                float t = i / (float) N;
                float w = 0.45f + 0.9f * (float) Math.pow(t, 1.1);
                cilio.lineTo(xs[i], topo[i] - w);
            }
            cilio.close();
            preencher(c, cilio, cCilio);
        } else {  // fechado: uma linha com o rabinho
            tmp.reset();
            tmp.moveTo(xs[0], topo[0]);
            for (int i = 1; i <= N; i++) tmp.lineTo(xs[i], topo[i]);
            linha(c, tmp, cCilio, 0.8f, 1f);
            tmp.reset();
            tmp.moveTo(xs[N], topo[N]); tmp.lineTo(xs[N] + s * 1.2f, topo[N] - (feliz > 0.5f ? -0.4f : 0.8f));
            linha(c, tmp, cCilio, 0.6f, 1f);
        }
    }

    private void iris(Canvas c, float ix, float iy) {
        float rx = 3.25f, ry = 4.2f;
        int cor = ap.olhos;
        c.save();
        c.translate(ix, iy);  // o degradê da íris é fixo em (0,0): nada é criado por quadro
        ps.setShader(shIris); ps.setAlpha(255);
        rf.set(-rx, -ry, rx, ry);
        c.drawOval(rf, ps);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(alfa(claro(cor, 0.7f), 0.55f));  // luz de baixo
        rf.set(-2.3f, 0.6f, 2.3f, 3.8f);
        c.drawOval(rf, p);
        p.setColor(sombra(cor, 0.82f));  // pupila
        rf.set(-1.35f, -2.1f, 1.35f, 1.6f);
        c.drawOval(rf, p);
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.35f); pl.setColor(alfa(sombra(cor, 0.72f), 0.95f));
        rf.set(-rx, -ry, rx, ry);
        c.drawOval(rf, pl);
        p.setColor(0xF5FFFFFF);  // brilhos (a luz vem sempre do mesmo lado)
        if (amor > 0.5f) coracao(c, -0.9f, -1.5f, 1.3f);
        else { rf.set(-2.4f, -3.3f, -0.2f, -0.3f); c.drawOval(rf, p); }
        p.setColor(0xD9FFFFFF);
        c.drawCircle(1.3f, 1.5f, 0.5f, p);
        c.restore();
    }

    private void coracao(Canvas c, float x, float y, float r) {
        tmp.reset();
        tmp.moveTo(x, y + r * 0.9f);
        tmp.cubicTo(x - r * 1.4f, y, x - r * 0.8f, y - r * 1.1f, x, y - r * 0.35f);
        tmp.cubicTo(x + r * 0.8f, y - r * 1.1f, x + r * 1.4f, y, x, y + r * 0.9f);
        tmp.close();
        c.drawPath(tmp, p);
    }

    private void sobrancelhas(Canvas c) {
        float rv = Math.max(0, Math.min(1, raiva));
        float triste = Math.max(0, Math.min(1, -sorriso - 0.25f));
        for (int s = -1; s <= 1; s += 2) {
            float sobe = sobeSobr * (s == 1 && "pensando".equals(estado) ? 1.6f : 1f) * 1.4f;
            float yi = -9.4f - sobe + rv * 1.6f - triste * 1.0f;
            float yf = -9.9f - sobe * 0.7f - rv * 0.3f + triste * 0.4f;
            float xi = s * 3.0f, xf = s * 12.4f;
            tmp.reset();
            tmp.moveTo(xi, yi + 0.3f);
            tmp.quadTo(s * 8.2f, yi - 1.3f - (1 - rv) * 0.3f, xf, yf + 0.15f);
            tmp.quadTo(s * 8.2f, yi - 0.7f - (1 - rv) * 0.3f, xi, yi - 0.35f);
            tmp.close();
            preencher(c, tmp, alfa(cCilio, 0.9f));
        }
    }

    private void nariz(Canvas c) {
        tmp.reset();  // sombra do lado do nariz e a pontinha
        tmp.moveTo(0.9f, 0.6f); tmp.quadTo(1.5f, 2.6f, 0.6f, 3.4f); tmp.quadTo(1.1f, 2.4f, 0.9f, 0.6f); tmp.close();
        preencher(c, tmp, alfa(cPeleSombra2, 0.75f));
        tmp.reset(); tmp.moveTo(-0.2f, 3.5f); tmp.lineTo(0.7f, 3.4f);
        linha(c, tmp, cPeleLinha, 0.35f, 0.75f);
    }

    private void desenharBoca(Canvas c) {
        float ab = Math.max(0, Math.min(1, bocaAb));
        float sr = Math.max(-1, Math.min(1, sorriso)) * (1 - ab * 0.5f);
        float rv = Math.max(0, Math.min(1, raiva));
        float y = BOCA_Y, hw = 1.5f + 1.6f * bocaLarg + Math.max(0, sr) * 0.5f;
        float dx = "pensando".equals(estado) ? -0.8f : 0;
        float cantoY = y - sr * 0.7f + rv * 0.35f;
        if (ab < 0.08f) {
            boca.reset();
            boca.moveTo(dx - hw, cantoY);
            boca.quadTo(dx, y + sr * 1.3f - rv * 0.6f, dx + hw, cantoY);
            linha(c, boca, cLabio, 0.55f, 1f);
            return;
        }
        float topoY = y - 0.25f - ab * 0.3f + sr * 0.45f;
        float baixoY = y + 0.5f + 3.2f * ab + sr * 0.3f;
        boca.reset();
        boca.moveTo(dx - hw, cantoY);
        boca.quadTo(dx, topoY - (topoY - cantoY) * 0.2f - 0.4f, dx + hw, cantoY);
        boca.quadTo(dx + hw * 0.7f, baixoY, dx, baixoY);
        boca.quadTo(dx - hw * 0.7f, baixoY, dx - hw, cantoY);
        boca.close();
        preencher(c, boca, 0xFF6A2232);
        c.save();
        c.clipPath(boca);
        p.setColor(0xFFE4737F);  // língua
        rf.set(dx - hw * 0.65f, baixoY - 1.6f, dx + hw * 0.65f, baixoY + 1.0f);
        c.drawOval(rf, p);
        if (ab > 0.4f && bocaLarg > 0.45f) {  // dentes de cima
            p.setColor(0xFFFFFFFF);
            c.drawRect(dx - hw, topoY - 2, dx + hw, topoY + 0.55f + ab * 0.3f, p);
        }
        c.restore();
        linha(c, boca, cLabio, 0.45f, 0.95f);
    }

    private void oculos(Canvas c) {
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.6f); pl.setColor(alfa(0xFF2A2A34, 0.95f));
        for (int s = -1; s <= 1; s += 2) {
            rf.set(s * OLHO_X - 5.6f, OLHO_Y - 4.4f, s * OLHO_X + 5.6f, OLHO_Y + 3.4f);
            c.drawRoundRect(rf, 3f, 3f, pl);
        }
        c.drawLine(-1.9f, OLHO_Y - 1.4f, 1.9f, OLHO_Y - 1.4f, pl);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0x22FFFFFF);
        for (int s = -1; s <= 1; s += 2) { rf.set(s * OLHO_X - 5.6f, OLHO_Y - 4.4f, s * OLHO_X + 5.6f, OLHO_Y + 3.4f); c.drawRoundRect(rf, 3f, 3f, p); }
    }

    private void aroFone(Canvas c) {  // atrás do pescoço
        tmp.reset();
        tmp.moveTo(-10.5f, 28f);
        tmp.cubicTo(-12.5f, 18.5f, 12.5f, 18.5f, 10.5f, 28f);
        linha(c, tmp, 0xFF1E1F26, 2.2f, 1f);
        linha(c, tmp, cAcento, 0.55f, 0.85f);
    }

    private void conchasFone(Canvas c) {
        for (int s = -1; s <= 1; s += 2) {
            c.save();
            c.translate(s * 10.8f, 28.6f);
            c.rotate(s * 20f);
            p.setShader(null); p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF1E1F26); rf.set(-3.2f, -4.0f, 3.2f, 4.0f); c.drawRoundRect(rf, 2.5f, 2.5f, p);
            p.setColor(0xFF353742); rf.set(-2.3f, -3.1f, 2.3f, 3.1f); c.drawRoundRect(rf, 1.8f, 1.8f, p);
            pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.6f); pl.setColor(cAcento);
            rf.set(-1.8f, -2.5f, 1.8f, 2.5f); c.drawOval(rf, pl);
            p.setColor(0x66FFFFFF); rf.set(-2.2f, -3.0f, -0.8f, -0.9f); c.drawOval(rf, p);
            c.restore();
        }
    }

    private void presilha(Canvas c) {
        tmp.reset();
        estrela(tmp, -11.5f, -19.5f, 2.3f, 1.0f, -100);
        preencher(c, tmp, 0xFFFFD36B);
        linha(c, tmp, 0xFFB8862E, 0.35f, 0.95f);
        p.setColor(0xCCFFFFFF); c.drawCircle(-12.0f, -20.3f, 0.45f, p);
    }

    private void laco(Canvas c) {
        float x = 13f, y = -33f;
        tmp.reset();
        tmp.moveTo(x, y); tmp.cubicTo(x - 5, y - 4.5f, x - 6.5f, y + 2, x, y + 0.4f);
        tmp.moveTo(x, y); tmp.cubicTo(x + 5, y - 4.5f, x + 6.5f, y + 2, x, y + 0.4f);
        int cor = ap.mechas != 0 ? ap.mechas : 0xFFE8456E;
        preencher(c, tmp, cor);
        linha(c, tmp, escuro(cor, 0.5f), 0.4f, 0.9f);
        p.setColor(escuro(cor, 0.25f)); c.drawCircle(x, y + 0.2f, 1.1f, p);
    }

    private void prendedor(Canvas c, float x, float y) {
        preencher(c, tmp(x, y), cAcento);
        p.setColor(0x66FFFFFF); c.drawCircle(x - 0.5f, y - 0.6f, 0.6f, p);
    }

    private Path tmp(float x, float y) { tmp.reset(); tmp.addCircle(x, y, 1.8f, Path.Direction.CW); return tmp; }

    private void zzz(Canvas c, long agora) {
        float f = (agora % 3000) / 3000f;
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setTextSize(6f);
        p.setColor(alfa(0xFF9FC3FF, 0.9f * (1 - f)));
        c.drawText("z", 20 + f * 6, -18 - f * 10, p);
        p.setTextSize(4.2f);
        float g = (f + 0.5f) % 1;
        p.setColor(alfa(0xFF9FC3FF, 0.7f * (1 - g)));
        c.drawText("z", 17 + g * 6, -12 - g * 10, p);
    }
}
