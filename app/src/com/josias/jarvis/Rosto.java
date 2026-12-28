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

import java.util.Random;

/**
 * O rosto anime da Safira, desenhado em vetores (Canvas) no lugar do orbe: desenho original, sem imagem e sem
 * copiar personagem nenhum. A aparência vem de {@link Aparencia} (ela mesma escolhe).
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
    /** Enquadramento: quanto o retrato aproxima e desce dentro do círculo. */
    static final float ZOOM = 1.17f, DESCE = 2.5f;

    // ------------------------------------------------------------------ aparência e cores
    private Aparencia ap = Aparencia.padrao();
    private int cPele, cPeleSombra, cPeleLinha, cCabelo, cCabeloEsc, cCabeloClaro, cPontas, cCilio, cRoupa, cRoupaEsc, cRoupaClara, cLabio, cAcento;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pl = new Paint(Paint.ANTI_ALIAS_FLAG);  // linhas
    private final Paint ps = new Paint(Paint.ANTI_ALIAS_FLAG);  // com shader
    private final RectF rf = new RectF();

    // formas fixas (por aparência)
    private final Path circulo = new Path(), cabeloAtras = new Path(), rabos = new Path(), corpo = new Path(), golaAtras = new Path(),
            pescoco = new Path(), face = new Path(), franja = new Path(), topoCabeca = new Path(), contornoTopo = new Path(), mechas = new Path(), fiosFranja = new Path(),
            brilhoCabelo = new Path(), fiosAtras = new Path(), detalhesRoupa = new Path(), estampa = new Path();
    private final java.util.ArrayList<Path> mechasFranja = new java.util.ArrayList<>(), bordasFranja = new java.util.ArrayList<>();
    private Shader shBranco, shIris, shRuborE, shRuborD, shBordaFranja, shFundo, shCabelo, shCabeloAtras, shRoupa, shPescoco, shCabeloRabo;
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

    public void setAparencia(Aparencia a) {
        ap = a == null ? Aparencia.padrao() : a;
        cPele = ap.pele;
        cPeleSombra = mix(cPele, 0xFFC8746A, 0.30f);
        cPeleLinha = mix(cPele, 0xFF6E2E2A, 0.55f);
        cCabelo = ap.cabelo;
        float l = luz(cCabelo);
        cCabeloEsc = escuro(cCabelo, l > 0.6f ? 0.30f : 0.45f);
        cCabeloClaro = l < 0.2f ? mix(cCabelo, 0xFF8FA6FF, 0.35f) : claro(cCabelo, 0.38f);
        cPontas = ap.mechas != 0 ? ap.mechas : cCabelo;
        cCilio = l < 0.5f ? mix(escuro(cCabelo, 0.55f), 0xFF140C14, 0.5f) : mix(escuro(cCabelo, 0.6f), 0xFF2A1A1A, 0.6f);
        cRoupa = ap.roupa;
        cRoupaEsc = escuro(cRoupa, luz(cRoupa) > 0.7f ? 0.18f : 0.40f);
        cRoupaClara = claro(cRoupa, luz(cRoupa) < 0.15f ? 0.16f : 0.22f);
        cLabio = mix(cPele, 0xFF9C3446, 0.62f);
        cAcento = ap.mechas != 0 ? ap.mechas : ap.olhos;
        montar();
    }

    // ------------------------------------------------------------------ formas fixas
    private void montar() {
        circulo.reset(); circulo.addCircle(0, 0, R, Path.Direction.CW);
        shFundo = new RadialGradient(0, -14, R * 1.15f, new int[]{0xFF1B3352, 0xFF0D1A2C, 0xFF060B14}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        int topo = cCabelo, ponta = cPontas;
        shCabelo = new LinearGradient(0, -44, 0, 8, new int[]{claro(topo, 0.04f), topo, mix(topo, ponta, 0.45f)}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shCabeloAtras = new LinearGradient(0, -30, 0, 52, new int[]{escuro(topo, 0.22f), escuro(mix(topo, ponta, 0.5f), 0.12f), ponta},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shCabeloRabo = new LinearGradient(0, -36, 0, 50, new int[]{topo, mix(topo, ponta, 0.5f), ponta}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        shBranco = new LinearGradient(0, OLHO_Y - 6, 0, OLHO_Y + 6, new int[]{mix(0xFFFFFFFF, cPeleSombra, 0.35f), 0xFFFFFFFF}, new float[]{0.05f, 0.4f}, Shader.TileMode.CLAMP);
        shIris = new LinearGradient(0, -6.6f, 0, 6.6f, new int[]{escuro(ap.olhos, 0.62f), ap.olhos, claro(ap.olhos, 0.42f)}, new float[]{0.05f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shRuborE = new RadialGradient(-15.2f, 12.2f, 5.2f, new int[]{alfa(0xFFFF6F86, 0.55f), alfa(0xFFFF6F86, 0)}, null, Shader.TileMode.CLAMP);
        shRuborD = new RadialGradient(15.2f, 12.2f, 5.2f, new int[]{alfa(0xFFFF6F86, 0.55f), alfa(0xFFFF6F86, 0)}, null, Shader.TileMode.CLAMP);
        int borda = escuro(cCabelo, 0.62f);
        shBordaFranja = new LinearGradient(0, -25, 0, -13, new int[]{alfa(borda, 0), alfa(borda, 0.85f)}, null, Shader.TileMode.CLAMP);
        shRoupa = new LinearGradient(-30, 30, 20, 62, new int[]{cRoupaClara, cRoupa, cRoupaEsc}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        shPescoco = new LinearGradient(0, 17, 0, 33, new int[]{escuro(cPeleSombra, 0.08f), cPeleSombra, cPele}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);

        montarCabeloAtras();
        montarFiosAtras();
        montarCorpo();

        pescoco.reset();
        pescoco.moveTo(-6.6f, 14f); pescoco.cubicTo(-6.6f, 24f, -7.4f, 30f, -8.6f, 35f);
        pescoco.lineTo(8.6f, 35f); pescoco.cubicTo(7.4f, 30f, 6.6f, 24f, 6.6f, 14f); pescoco.close();

        face.reset();
        face.moveTo(-23.2f, -20f);
        face.cubicTo(-24.6f, -8f, -24.4f, 0f, -22.8f, 7f);
        face.cubicTo(-20.8f, 14.5f, -11.5f, 23.2f, 0f, 25.4f);
        face.cubicTo(11.5f, 23.2f, 20.8f, 14.5f, 22.8f, 7f);
        face.cubicTo(24.4f, 0f, 24.6f, -8f, 23.2f, -20f);
        face.cubicTo(19f, -32f, -19f, -32f, -23.2f, -20f);
        face.close();

        montarFranja();
    }

    private void montarCabeloAtras() {
        cabeloAtras.reset(); rabos.reset();
        Path h = cabeloAtras;
        switch (ap.estilo) {
            case CURTO:
                h.moveTo(0, -45.5f);
                h.cubicTo(-23, -46.5f, -34.5f, -34f, -33.5f, -12f);
                h.cubicTo(-33.2f, 0, -34.5f, 9, -31.5f, 16.5f);
                h.cubicTo(-29.5f, 21.5f, -24f, 22.5f, -19.5f, 19.5f);
                h.lineTo(19.5f, 19.5f);
                h.cubicTo(24f, 22.5f, 29.5f, 21.5f, 31.5f, 16.5f);
                h.cubicTo(34.5f, 9, 33.2f, 0, 33.5f, -12f);
                h.cubicTo(34.5f, -34f, 23, -46.5f, 0, -45.5f);
                h.close();
                break;
            case RABO:
            case CHIQUINHA:
                h.moveTo(0, -45.5f);
                h.cubicTo(-23, -46.5f, -33.5f, -34f, -32.5f, -14f);
                h.cubicTo(-32f, -4, -31f, 4, -28f, 9f);
                h.lineTo(28f, 9f);
                h.cubicTo(31f, 4, 32f, -4, 32.5f, -14f);
                h.cubicTo(33.5f, -34f, 23, -46.5f, 0, -45.5f);
                h.close();
                if (ap.estilo == Aparencia.Estilo.RABO) rabo(rabos, 1, false);
                else { rabo(rabos, 1, true); rabo(rabos, -1, true); }
                break;
            case ONDULADO:
                h.moveTo(0, -45.5f);
                h.cubicTo(-23, -46.5f, -35, -34f, -34f, -12f);
                h.cubicTo(-38.5f, -2, -31f, 8, -36.5f, 19f);
                h.cubicTo(-42f, 29f, -33f, 37f, -40f, 48f);
                h.lineTo(-44f, 62f); h.lineTo(44f, 62f); h.lineTo(40f, 48f);
                h.cubicTo(33f, 37f, 42f, 29f, 36.5f, 19f);
                h.cubicTo(31f, 8, 38.5f, -2, 34f, -12f);
                h.cubicTo(35, -34f, 23, -46.5f, 0, -45.5f);
                h.close();
                break;
            default:  // LONGO
                h.moveTo(0, -45.5f);
                h.cubicTo(-23, -46.5f, -34.5f, -34f, -33.5f, -12f);
                h.cubicTo(-33f, 6f, -35.5f, 22f, -38.5f, 36f);
                h.lineTo(-42f, 62f); h.lineTo(42f, 62f); h.lineTo(38.5f, 36f);
                h.cubicTo(35.5f, 22f, 33f, 6f, 33.5f, -12f);
                h.cubicTo(34.5f, -34f, 23, -46.5f, 0, -45.5f);
                h.close();
        }
    }

    private void montarFiosAtras() {
        fiosAtras.reset();
        if (ap.estilo == Aparencia.Estilo.LONGO || ap.estilo == Aparencia.Estilo.ONDULADO) {
            for (int s = -1; s <= 1; s += 2) {
                fiosAtras.moveTo(s * 30.5f, -6f); fiosAtras.cubicTo(s * 31.5f, 10f, s * 32f, 22f, s * 34.5f, 40f);
                fiosAtras.moveTo(s * 33f, 4f); fiosAtras.cubicTo(s * 34f, 16f, s * 35.5f, 28f, s * 38f, 44f);
            }
        } else if (ap.estilo == Aparencia.Estilo.CURTO) {
            for (int s = -1; s <= 1; s += 2) { fiosAtras.moveTo(s * 30.5f, -4f); fiosAtras.cubicTo(s * 31.5f, 4f, s * 31f, 10f, s * 28.5f, 16f); }
        }
    }

    /** Rabo de cavalo (um lado) ou uma das maria-chiquinhas; {@code lado}: +1 direita, -1 esquerda. */
    private static void rabo(Path r, int lado, boolean chiquinha) {
        float s = lado;
        float ax = chiquinha ? 26f : 22f, ay = chiquinha ? -31f : -37f;
        r.moveTo(s * ax, ay - 3);
        r.cubicTo(s * (ax + 14), ay - 8, s * (ax + 21), ay + 8, s * (ax + 19.5f), ay + 28);
        r.cubicTo(s * (ax + 18), ay + 46, s * (ax + 22), ay + 60, s * (ax + 16), ay + 80);
        r.cubicTo(s * (ax + 13), ay + 62, s * (ax + 10.5f), ay + 46, s * (ax + 10.5f), ay + 30);
        r.cubicTo(s * (ax + 10.5f), ay + 16, s * (ax + 8), ay + 6, s * (ax - 1), ay + 4);
        r.close();
    }

    private void montarCorpo() {
        corpo.reset(); golaAtras.reset(); detalhesRoupa.reset(); estampa.reset();
        Path b = corpo;
        b.moveTo(-64, 78); b.lineTo(-58, 54);
        b.cubicTo(-54, 41, -41, 37f, -25, 35.2f);
        b.cubicTo(-17, 34.4f, -11.5f, 33.4f, -8.4f, 32.2f);
        switch (ap.tipoRoupa) {
            case JAQUETA:  // jaqueta aberta: camiseta clara no V
                b.lineTo(-5.5f, 33.5f); b.lineTo(0, 52); b.lineTo(5.5f, 33.5f);
                break;
            default:       // gola redonda
                b.quadTo(0, 38.6f, 8.4f, 32.2f);
        }
        b.cubicTo(11.5f, 33.4f, 17, 34.4f, 25, 35.2f);
        b.cubicTo(41, 37f, 54, 41, 58, 54);
        b.lineTo(64, 78); b.close();

        switch (ap.tipoRoupa) {
            case MOLETOM:
                // capuz franzido atrás do pescoço
                golaAtras.moveTo(-15.5f, 37f);
                golaAtras.cubicTo(-17.5f, 30f, -13f, 25.5f, -7f, 26.5f);
                golaAtras.lineTo(7f, 26.5f);
                golaAtras.cubicTo(13f, 25.5f, 17.5f, 30f, 15.5f, 37f);
                golaAtras.close();
                // cordões
                detalhesRoupa.moveTo(-3.6f, 37.2f); detalhesRoupa.cubicTo(-4.2f, 41f, -3.4f, 44f, -4.4f, 48f);
                detalhesRoupa.moveTo(3.6f, 37.2f); detalhesRoupa.cubicTo(4.0f, 41f, 3.2f, 44f, 4.0f, 47f);
                // costura do ombro e bolso canguru (sugestão)
                detalhesRoupa.moveTo(-31f, 37.5f); detalhesRoupa.cubicTo(-29f, 44f, -29.5f, 52f, -31f, 60f);
                detalhesRoupa.moveTo(31f, 37.5f); detalhesRoupa.cubicTo(29f, 44f, 29.5f, 52f, 31f, 60f);
                break;
            case CAMISETA:
                detalhesRoupa.moveTo(-8.6f, 33f); detalhesRoupa.quadTo(0, 40.4f, 8.6f, 33f);  // ribana da gola
                detalhesRoupa.moveTo(-33f, 38f); detalhesRoupa.cubicTo(-31.5f, 44f, -32f, 50f, -34f, 56f);
                detalhesRoupa.moveTo(33f, 38f); detalhesRoupa.cubicTo(31.5f, 44f, 32f, 50f, 34f, 56f);
                estrela(estampa, 0, 47.5f, 4.2f, 1.8f, -90);  // estampa original: uma estrelinha
                break;
            case JAQUETA:
                // lapelas e zíper
                detalhesRoupa.moveTo(-8.4f, 32.4f); detalhesRoupa.lineTo(-14.5f, 40f); detalhesRoupa.lineTo(-6.5f, 44f); detalhesRoupa.lineTo(-2.2f, 52f);
                detalhesRoupa.moveTo(8.4f, 32.4f); detalhesRoupa.lineTo(14.5f, 40f); detalhesRoupa.lineTo(6.5f, 44f); detalhesRoupa.lineTo(2.2f, 52f);
                detalhesRoupa.moveTo(-31f, 37.5f); detalhesRoupa.cubicTo(-29f, 44f, -29.5f, 52f, -31f, 60f);
                detalhesRoupa.moveTo(31f, 37.5f); detalhesRoupa.cubicTo(29f, 44f, 29.5f, 52f, 31f, 60f);
                break;
        }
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
        f.cubicTo(raizE - 0.6f, ry + h * 0.42f, pontaX - w * 0.2f + curva, pontaY - h * 0.3f, pontaX, pontaY);
        f.cubicTo(pontaX + w * 0.14f + curva, pontaY - h * 0.36f, raizD + 0.6f, ry + h * 0.4f, raizD, ry);
        if (fechar) f.close();
    }

    /** Franja (mechas uma por cima da outra), topo da cabeça e mechas da frente dos lados do rosto. */
    private void montarFranja() {
        franja.reset(); topoCabeca.reset(); contornoTopo.reset(); mechasFranja.clear(); bordasFranja.clear(); mechas.reset(); fiosFranja.reset(); brilhoCabelo.reset();
        float[][] m;  // raiz esquerda, raiz direita, ponta x, ponta y, curva (desenhadas nesta ordem)
        if (ap.franja == Aparencia.Franja.LADO) {
            m = new float[][]{
                    {14f, 27.5f, 23.8f, 2.5f, 1.2f}, {-27.5f, -13f, -24f, 4.5f, -1.4f},
                    {6f, 19.5f, 16.5f, -9.5f, 1.0f}, {-21f, -6f, -17.5f, -2.5f, -2.6f},
                    {-3f, 11f, 5.5f, -12.5f, -1.4f}, {-14f, 2f, -10.5f, -7.5f, -2.8f}, {-8f, 5f, -3.2f, -10.5f, -2.2f}};
        } else {
            m = new float[][]{
                    {14f, 27.5f, 23.6f, 3f, 1.1f}, {-27.5f, -14f, -23.6f, 3f, -1.1f},
                    {7f, 20.5f, 15.8f, -7.2f, 1.3f}, {-20.5f, -7f, -15.4f, -8.0f, -1.3f},
                    {0f, 12.5f, 7.6f, -11.4f, 0.9f}, {-12f, 0.5f, -6.8f, -11.0f, -0.7f}, {-5f, 5.5f, 0.6f, -9.4f, 0.3f}};
        }
        for (float[] x : m) {
            Path q = new Path(), borda = new Path();
            mecha(q, x[0], x[1], x[2], x[3], x[4], true);
            mecha(borda, x[0], x[1], x[2], x[3], x[4], false);  // contorno sem a raiz (fica escondida)
            mechasFranja.add(q); bordasFranja.add(borda);
            franja.addPath(q);
        }
        Path t = topoCabeca;  // topo: cobre as raízes das mechas
        t.moveTo(-28.6f, -1f);
        t.cubicTo(-32f, -16f, -32f, -32f, -21f, -40.5f);
        t.cubicTo(-11f, -48.5f, 11f, -48.5f, 21f, -40.5f);
        t.cubicTo(32f, -32f, 32f, -16f, 28.6f, -1f);
        t.lineTo(22f, -20f); t.quadTo(0, -29f, -22f, -20f);
        t.close();
        franja.addPath(t);
        contornoTopo.moveTo(-28.6f, -1f);
        contornoTopo.cubicTo(-32f, -16f, -32f, -32f, -21f, -40.5f);
        contornoTopo.cubicTo(-11f, -48.5f, 11f, -48.5f, 21f, -40.5f);
        contornoTopo.cubicTo(32f, -32f, 32f, -16f, 28.6f, -1f);

        // poucos fios no topo, seguindo a curva da cabeça
        fiosFranja.moveTo(-2f, -44f); fiosFranja.quadTo(-9f, -36f, -10f, -26f);
        fiosFranja.moveTo(5f, -44.5f); fiosFranja.quadTo(11f, -37f, 12.5f, -27f);
        fiosFranja.moveTo(-15f, -40f); fiosFranja.quadTo(-22f, -31f, -23f, -20f);
        fiosFranja.moveTo(17f, -40f); fiosFranja.quadTo(23.5f, -31f, 24.5f, -20f);
        // brilho (anel de luz): pedacinhos em arco
        float[][] b = {{-22f, -29.5f, -14.5f, -35.5f}, {-12f, -37f, -4f, -39.8f}, {-1.5f, -40.2f, 6.5f, -39.6f}, {9f, -38.6f, 16.5f, -34.8f}, {18.5f, -33.4f, 23.5f, -27.5f}};
        for (float[] k : b) {
            float mx = (k[0] + k[2]) / 2, my = (k[1] + k[3]) / 2 - 1.0f;
            brilhoCabelo.moveTo(k[0], k[1]);
            brilhoCabelo.quadTo(mx, my - 0.9f, k[2], k[3]);
            brilhoCabelo.quadTo(mx, my + 1.4f, k[0], k[1]);
            brilhoCabelo.close();
        }

        // mechas da frente, uma de cada lado do rosto
        float fim = ap.estilo == Aparencia.Estilo.CURTO ? 15f : ap.estilo == Aparencia.Estilo.LONGO || ap.estilo == Aparencia.Estilo.ONDULADO ? 42f : 25f;
        boolean onda = ap.estilo == Aparencia.Estilo.ONDULADO;
        for (int s = -1; s <= 1; s += 2) {
            Path q = mechas;
            q.moveTo(s * 20.5f, -20f);
            q.cubicTo(s * 25f, -21f, s * 28.4f, -17f, s * 28.8f, -10f);
            if (onda) {
                q.cubicTo(s * 31.5f, 4f, s * 26.5f, 12f, s * 29.5f, 22f);
                q.cubicTo(s * 32f, 30f, s * 27f, 36f, s * 29f, fim + 1);
                q.cubicTo(s * 24f, 34f, s * 27.5f, 28f, s * 25.5f, 21f);
                q.cubicTo(s * 23f, 12f, s * 26.5f, 3f, s * 22.4f, -8f);
            } else {
                q.cubicTo(s * 29.8f, 4f, s * 29.6f, fim * 0.7f, s * (27.6f + (fim > 30 ? 2.2f : 0)), fim);
                q.cubicTo(s * 25.8f, fim * 0.66f, s * 24.6f, 4f, s * 22.4f, -8f);
            }
            q.close();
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
        return f < 0.38f ? f / 0.38f : f < 0.5f ? 1f : 1f - (f - 0.5f) / 0.5f;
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
        float sobeA = 0, abertA = 1, fechadaA = 0, inclA = (float) Math.sin(agora / 7000.0 * 2 * Math.PI) * 1.6f;
        float felizA = marca >= 2 && agora - marcaEm < 1400 ? 1 : 0;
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
        gx = suave(gx, alvoX, dt, 55); gy = suave(gy, alvoY, dt, 55);

        sorriso = suave(sorriso, sorrisoA, dt, 260);
        rubor = suave(rubor, ruborA, dt, 400);
        raiva = suave(raiva, raivaA, dt, 260);
        sobeSobr = suave(sobeSobr, sobeA, dt, 180);
        abertura = suave(abertura, abertA, dt, 160);
        fechada = suave(fechada, fechadaA, dt, 300);
        feliz = suave(feliz, felizA, dt, 90);
        amor = suave(amor, amorA, dt, 500);
        incl = suave(incl, inclA, dt, 380);

        // boca: letras da palavra do TTS; sem palavra há mais de 350 ms, sílabas inventadas
        if ("falando".equals(estado)) {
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
        c.scale(ZOOM, ZOOM);  // retrato fechado: o rosto ocupa mais o círculo pequeno
        c.translate(0, DESCE);

        float hx = gx * 0.8f, hy = resp * 0.35f;  // a cabeça acompanha um pouco o olhar e a respiração

        // cabelo de trás (vai com a cabeça)
        c.save();
        cabeca(c, hx * 0.6f - gx * 0.7f, hy);
        ps.setShader(shCabeloRabo); c.drawPath(rabos, ps);
        boolean escuroDemais = luz(cCabelo) < 0.3f;  // cabelo escuro some no fundo da noite: uma luz fina no contorno
        linha(c, rabos, escuroDemais ? cCabeloClaro : cCabeloEsc, 0.8f, escuroDemais ? 0.5f : 0.55f);
        ps.setShader(shCabeloAtras); c.drawPath(cabeloAtras, ps);
        if (escuroDemais) linha(c, cabeloAtras, cCabeloClaro, 0.8f, 0.35f);
        linha(c, fiosAtras, escuro(cCabelo, 0.5f), 0.6f, 0.45f);
        c.restore();

        // corpo (respira)
        c.save();
        c.translate(0, resp * 0.55f);
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        if (ap.tipoRoupa == Aparencia.Roupa.MOLETOM) { p.setColor(cRoupaEsc); c.drawPath(golaAtras, p); }
        if (ap.acessorios.contains(Aparencia.FONE)) aroFone(c);
        ps.setShader(shPescoco); c.drawPath(pescoco, ps);
        if (ap.tipoRoupa == Aparencia.Roupa.JAQUETA) {  // camiseta clara por baixo
            p.setColor(0xFFEDEDF2); c.drawRect(-9, 30, 9, 56, p);
        }
        ps.setShader(shRoupa); c.drawPath(corpo, ps);
        linha(c, corpo, escuro(cRoupa, 0.55f), 0.8f, 0.8f);
        linha(c, detalhesRoupa, ap.tipoRoupa == Aparencia.Roupa.MOLETOM ? claro(cRoupa, 0.55f) : escuro(cRoupa, 0.5f), 0.8f, 0.85f);
        if (ap.tipoRoupa == Aparencia.Roupa.MOLETOM) {  // ponteiras dos cordões
            p.setColor(claro(cRoupa, 0.7f)); c.drawCircle(-4.4f, 48.4f, 0.9f, p); c.drawCircle(4.0f, 47.4f, 0.9f, p);
        }
        if (!estampa.isEmpty()) { p.setColor(alfa(cAcento, 0.9f)); c.drawPath(estampa, p); }
        if (ap.acessorios.contains(Aparencia.FONE)) conchasFone(c);
        c.restore();

        // cabeça
        c.save();
        cabeca(c, hx, hy);
        // rosto
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cPele);
        c.drawPath(face, p);
        // sombra da franja na testa e nas laterais (só dentro do rosto)
        c.save();
        c.clipPath(face);
        c.translate(0.6f + gx * 0.3f, 2.6f);
        p.setColor(alfa(cPeleSombra, 0.85f));
        c.drawPath(franja, p);
        c.drawPath(mechas, p);
        c.restore();
        linha(c, face, cPeleLinha, 0.75f, 0.55f);

        // traços do rosto (movem um pouco mais que a cabeça: dá ideia de virar)
        c.save();
        c.translate(gx * 1.5f, gy * 0.8f);
        bochechas(c);
        olhos(c, piscada, sono);
        sobrancelhas(c);
        nariz(c);
        desenharBoca(c);
        if (ap.acessorios.contains(Aparencia.OCULOS)) oculos(c);
        c.restore();

        // franja e mechas da frente (parallax menor que os traços)
        c.save();
        c.translate(gx * 0.7f, 0);
        int contorno = escuro(cCabelo, 0.62f);
        ps.setShader(shCabelo); ps.setAlpha(255);
        c.drawPath(mechas, ps);
        linha(c, mechas, contorno, 0.7f, 0.7f);
        c.drawPath(topoCabeca, ps);
        linha(c, contornoTopo, contorno, 0.8f, 0.75f);
        linha(c, fiosFranja, cCabeloEsc, 0.55f, 0.45f);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(alfa(cCabeloClaro, 0.7f));
        c.drawPath(brilhoCabelo, p);
        for (int i = 0; i < mechasFranja.size(); i++) {
            c.drawPath(mechasFranja.get(i), ps);
            pl.setShader(shBordaFranja); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.7f);  // o contorno some perto da raiz
            pl.setStrokeCap(Paint.Cap.ROUND); pl.setStrokeJoin(Paint.Join.ROUND); pl.setAlpha(255);
            c.drawPath(bordasFranja.get(i), pl);
            pl.setShader(null);
        }
        if (ap.acessorios.contains(Aparencia.ESTRELA)) presilha(c);
        if (ap.acessorios.contains(Aparencia.LACO)) laco(c);
        if (ap.estilo == Aparencia.Estilo.RABO) prendedor(c, 24f, -39f);
        if (ap.estilo == Aparencia.Estilo.CHIQUINHA) { prendedor(c, 27.5f, -33f); prendedor(c, -27.5f, -33f); }
        c.restore();

        if (sono > 0.5f) zzz(c, agora);
        c.restore();  // cabeça
        c.restore();  // escala do círculo
    }

    /** Transformação da cabeça: inclina em volta do pescoço. */
    private void cabeca(Canvas c, float dx, float dy) {
        c.translate(dx, dy);
        c.rotate(incl, 0, 28);
    }

    private void linha(Canvas c, Path path, int cor, float largura, float a) {
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(largura);
        pl.setStrokeCap(Paint.Cap.ROUND); pl.setStrokeJoin(Paint.Join.ROUND);
        pl.setColor(alfa(cor, a));
        c.drawPath(path, pl);
    }

    private static final float[][] ESTRELAS = {{-36, -30, 0.9f}, {-28, -42, 0.6f}, {33, -33, 0.8f}, {40, -14, 0.55f}, {-41, -8, 0.6f}, {24, -44, 0.5f}, {-17, -46, 0.45f}};

    private void estrelasDoFundo(Canvas c, long agora) {
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < ESTRELAS.length; i++) {
            float[] e = ESTRELAS[i];
            float brilho = 0.35f + 0.35f * (float) (0.5 + 0.5 * Math.sin(agora / 1700.0 + i * 1.9));
            p.setColor(alfa(0xFFBFD8FF, brilho));
            c.drawCircle(e[0], e[1], e[2], p);
        }
    }

    private void bochechas(Canvas c) {
        float r = Math.max(0, Math.min(1, rubor));
        if (r < 0.02f) return;
        for (int s = -1; s <= 1; s += 2) {
            float cx = s * 15.2f, cy = 12.2f;
            ps.setShader(s < 0 ? shRuborE : shRuborD);
            ps.setAlpha(Math.round(255 * r));
            rf.set(cx - 5.6f, cy - 3f, cx + 5.6f, cy + 3f);
            c.drawOval(rf, ps);
            if (r > 0.55f) {  // tracinhos de vergonha
                pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.55f); pl.setStrokeCap(Paint.Cap.ROUND);
                pl.setColor(alfa(0xFFE0506A, (r - 0.55f) * 1.6f));
                for (int k = -1; k <= 1; k++) c.drawLine(cx + k * 1.9f + 0.9f, cy - 1.3f, cx + k * 1.9f - 0.5f, cy + 1.1f, pl);
            }
        }
    }

    // olho: canto de dentro u=-L, de fora u=+L
    static final float OLHO_X = 11.3f, OLHO_Y = 3.8f, L = 7.3f;

    private static float bump(float t, float a, float pw) {
        if (t <= 0 || t >= 1) return 0;
        return (float) Math.pow(Math.sin(Math.PI * Math.pow(t, a)), pw);
    }

    private static final int N = 14;
    private final float[] topo = new float[N + 1], base = new float[N + 1], xs = new float[N + 1];

    /** Pálpebras de um olho: {@code s} = +1 olho da direita (na tela), -1 da esquerda. */
    private void palpebras(int s, float aberto, float squint, float raivaLado, float tristeLado) {
        for (int i = 0; i <= N; i++) {
            float t = i / (float) N;               // 0 dentro, 1 fora
            float u = -L + 2 * L * t;
            float linhaY = OLHO_Y + 0.6f + (-0.9f) * t;  // canto de fora um pouco mais alto
            float topAberto = linhaY - 8.6f * bump(t, 1.18f, 0.62f);
            topAberto += raivaLado * 2.6f * (1 - t) * bump(t, 1f, 0.5f) - tristeLado * 1.4f * t * bump(t, 1f, 0.5f);
            float fechadaNormal = linhaY + 1.3f * bump(t, 1f, 0.9f);
            float fechadaFeliz = linhaY - 2.8f * bump(t, 1f, 0.9f);
            float fechadaY = fechadaNormal + (fechadaFeliz - fechadaNormal) * feliz;
            float bot = linhaY + 5.3f * bump(t, 0.95f, 0.85f);
            bot -= squint * 3.2f * bump(t, 0.95f, 0.85f);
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
            palpebras(s, Math.min(1, aberto) * (aberto > 1 ? 1 : 1), squint, rv, Math.max(0, -sorriso - 0.2f));
            float abertoReal = aberto;
            olho.reset();
            olho.moveTo(xs[0], topo[0]);
            for (int i = 1; i <= N; i++) olho.lineTo(xs[i], topo[i]);
            for (int i = N; i >= 0; i--) olho.lineTo(xs[i], base[i]);
            olho.close();

            if (abertoReal > 0.1f) {
                // branco do olho, com sombra da pálpebra
                ps.setShader(shBranco); ps.setAlpha(255);
                c.drawPath(olho, ps);
                c.save();
                c.clipPath(olho);
                iris(c, s * OLHO_X + gx * 1.9f + s * 0.3f, OLHO_Y - 0.3f + gy * 1.5f);
                // sombra da pálpebra de cima por dentro
                tmp.reset(); tmp.moveTo(xs[0], topo[0]);
                for (int i = 1; i <= N; i++) tmp.lineTo(xs[i], topo[i]);
                linha(c, tmp, escuro(ap.olhos, 0.55f), 1.6f, 0.45f);
                c.restore();
                cilios(c, s, true);
                // cílio de baixo (curto, no canto de fora)
                tmp.reset();
                for (int i = (int) (N * 0.6f); i <= N - 1; i++) { if (i == (int) (N * 0.6f)) tmp.moveTo(xs[i], base[i] + 0.2f); else tmp.lineTo(xs[i], base[i] + 0.2f); }
                linha(c, tmp, cCilio, 0.6f, 0.55f);
                // dobra da pálpebra
                tmp.reset();
                for (int i = 3; i <= N - 1; i++) { float y = topo[i] - 2.2f - 0.3f * (1 - abertoReal); if (i == 3) tmp.moveTo(xs[i], y); else tmp.lineTo(xs[i], y); }
                linha(c, tmp, cPeleLinha, 0.5f, 0.35f * Math.min(1, abertoReal));
            } else {
                cilios(c, s, false);
            }
        }
    }

    private void cilios(Canvas c, int s, boolean aberto) {
        if (aberto) {
            cilio.reset();
            cilio.moveTo(xs[0], topo[0] + 0.2f);
            for (int i = 1; i <= N; i++) cilio.lineTo(xs[i], topo[i]);
            // ponta de fora (rabinho do cílio)
            float ox = xs[N], oy = topo[N];
            cilio.quadTo(ox + s * 1.6f, oy - 0.4f, ox + s * 3.3f, oy - 2.6f);  // rabinho do cílio
            cilio.quadTo(ox + s * 1.2f, oy - 2.2f, ox - s * 0.4f, oy - 2.3f);
            for (int i = N - 1; i >= 0; i--) {
                float t = i / (float) N;
                float w = 0.85f + 1.9f * (float) Math.pow(t, 1.15);
                cilio.lineTo(xs[i], topo[i] - w);
            }
            cilio.close();
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cCilio);
            c.drawPath(cilio, p);
        } else {  // fechado: uma linha com o rabinho
            tmp.reset();
            tmp.moveTo(xs[0], topo[0]);
            for (int i = 1; i <= N; i++) tmp.lineTo(xs[i], topo[i]);
            linha(c, tmp, cCilio, 1.25f, 1f);
            tmp.reset();
            tmp.moveTo(xs[N], topo[N]); tmp.lineTo(xs[N] + s * 1.8f, topo[N] - (feliz > 0.5f ? -0.6f : 1.2f));
            linha(c, tmp, cCilio, 0.9f, 1f);
        }
    }

    private void iris(Canvas c, float ix, float iy) {
        float rx = 5.3f, ry = 6.6f;
        int cor = ap.olhos;
        c.save();
        c.translate(ix, iy);  // o degradê da íris é fixo em (0,0): nada é criado por quadro
        ps.setShader(shIris); ps.setAlpha(255);
        rf.set(-rx, -ry, rx, ry);
        c.drawOval(rf, ps);
        // brilho de baixo (lua)
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(alfa(claro(cor, 0.65f), 0.55f));
        rf.set(-3.6f, 0.6f, 3.6f, 5.6f);
        c.drawOval(rf, p);
        // pupila
        p.setColor(escuro(cor, 0.82f));
        rf.set(-2.2f, -3.2f, 2.2f, 2.4f);
        c.drawOval(rf, p);
        // aro
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.55f); pl.setColor(alfa(escuro(cor, 0.7f), 0.9f));
        rf.set(-rx, -ry, rx, ry);
        c.drawOval(rf, pl);
        // brilhos (a luz vem sempre do mesmo lado)
        p.setColor(0xF2FFFFFF);
        if (amor > 0.5f) coracao(c, -1.7f, -2.4f, 2.3f);
        else { rf.set(-3.6f, -4.8f, -0.4f, -0.6f); c.drawOval(rf, p); }
        p.setColor(0xD9FFFFFF);
        c.drawCircle(2.2f, 2.6f, 0.95f, p);
        c.drawCircle(0.6f, -3.4f, 0.45f, p);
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
            float sobe = sobeSobr * (s == 1 && "pensando".equals(estado) ? 1.6f : 1f) * 2.2f;
            float yi = -8.4f - sobe + rv * 2.4f - triste * 1.6f;   // ponta de dentro
            float yf = -8.9f - sobe * 0.7f - rv * 0.4f + triste * 0.6f;
            float xi = s * 5.2f, xf = s * 18.6f;
            tmp.reset();
            tmp.moveTo(xi, yi + 0.5f);
            tmp.quadTo(s * 12f, yi - 1.9f - (1 - rv) * 0.4f, xf, yf + 0.25f);
            tmp.quadTo(s * 12f, yi - 1.0f - (1 - rv) * 0.4f, xi, yi - 0.55f);
            tmp.close();
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(alfa(cCilio, 0.88f));
            c.drawPath(tmp, p);
        }
    }

    private void nariz(Canvas c) {
        tmp.reset();
        tmp.moveTo(0.4f, 10.3f); tmp.quadTo(1.3f, 11.4f, 0.5f, 12.1f);
        linha(c, tmp, cPeleLinha, 0.6f, 0.5f);
    }

    private void desenharBoca(Canvas c) {
        float ab = Math.max(0, Math.min(1, bocaAb));
        float sr = Math.max(-1, Math.min(1, sorriso)) * (1 - ab * 0.5f);
        float rv = Math.max(0, Math.min(1, raiva));
        float y = 17.4f, hw = 2.3f + 2.7f * bocaLarg + Math.max(0, sr) * 0.8f;
        float dx = "pensando".equals(estado) ? -1.2f : 0;
        float cantoY = y - sr * 1.1f + rv * 0.5f;
        if (ab < 0.08f) {
            boca.reset();
            boca.moveTo(dx - hw, cantoY);
            boca.quadTo(dx, y + sr * 2.0f - rv * 0.9f, dx + hw, cantoY);
            linha(c, boca, cLabio, 0.95f, 1f);
            return;
        }
        float topoY = y - 0.4f - ab * 0.5f + sr * 0.7f;
        float baixoY = y + 0.8f + 5.4f * ab + sr * 0.5f;
        boca.reset();
        boca.moveTo(dx - hw, cantoY);
        boca.quadTo(dx, topoY - (topoY - cantoY) * 0.2f - 0.6f, dx + hw, cantoY);
        boca.quadTo(dx + hw * 0.7f, baixoY, dx, baixoY);
        boca.quadTo(dx - hw * 0.7f, baixoY, dx - hw, cantoY);
        boca.close();
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0xFF6A2232);
        c.drawPath(boca, p);
        c.save();
        c.clipPath(boca);
        p.setColor(0xFFE4737F);  // língua
        rf.set(dx - hw * 0.65f, baixoY - 2.6f, dx + hw * 0.65f, baixoY + 1.6f);
        c.drawOval(rf, p);
        if (ab > 0.4f && bocaLarg > 0.45f) {  // dentes de cima
            p.setColor(0xFFFFFFFF);
            c.drawRect(dx - hw, topoY - 2, dx + hw, topoY + 0.9f + ab * 0.5f, p);
        }
        c.restore();
        linha(c, boca, cLabio, 0.65f, 0.95f);
    }

    private void oculos(Canvas c) {
        pl.setShader(null); pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.9f); pl.setColor(alfa(0xFF2A2A34, 0.95f));
        for (int s = -1; s <= 1; s += 2) {
            rf.set(s * OLHO_X - 8.6f, OLHO_Y - 6.8f, s * OLHO_X + 8.6f, OLHO_Y + 6.6f);
            c.drawRoundRect(rf, 4.5f, 4.5f, pl);
        }
        c.drawLine(-2.7f, OLHO_Y - 1.5f, 2.7f, OLHO_Y - 1.5f, pl);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0x22FFFFFF);
        for (int s = -1; s <= 1; s += 2) { rf.set(s * OLHO_X - 8.6f, OLHO_Y - 6.8f, s * OLHO_X + 8.6f, OLHO_Y + 6.6f); c.drawRoundRect(rf, 4.5f, 4.5f, p); }
    }

    private void aroFone(Canvas c) {  // atrás do pescoço
        tmp.reset();
        tmp.moveTo(-14.5f, 39f);
        tmp.cubicTo(-17f, 26.5f, 17f, 26.5f, 14.5f, 39f);
        linha(c, tmp, 0xFF22232B, 3.0f, 1f);
        linha(c, tmp, cAcento, 0.8f, 0.8f);
    }

    private void conchasFone(Canvas c) {
        for (int s = -1; s <= 1; s += 2) {
            c.save();
            c.translate(s * 14.6f, 40.6f);
            c.rotate(s * 18f);
            p.setShader(null); p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF22232B); rf.set(-4.6f, -5.6f, 4.6f, 5.6f); c.drawRoundRect(rf, 3.6f, 3.6f, p);
            p.setColor(0xFF34363F); rf.set(-3.4f, -4.4f, 3.4f, 4.4f); c.drawRoundRect(rf, 2.6f, 2.6f, p);
            pl.setStyle(Paint.Style.STROKE); pl.setStrokeWidth(0.9f); pl.setColor(cAcento);
            rf.set(-2.6f, -3.6f, 2.6f, 3.6f); c.drawOval(rf, pl);
            p.setColor(0x55FFFFFF); rf.set(-3.2f, -4.2f, -1.2f, -1.2f); c.drawOval(rf, p);
            c.restore();
        }
    }

    private void presilha(Canvas c) {
        tmp.reset();
        estrela(tmp, -15.8f, -23.5f, 3.4f, 1.45f, -100);
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFD36B);
        c.drawPath(tmp, p);
        linha(c, tmp, 0xFFB8862E, 0.5f, 0.9f);
        p.setColor(0xCCFFFFFF); c.drawCircle(-16.6f, -24.6f, 0.6f, p);
    }

    private void laco(Canvas c) {
        float x = 17.5f, y = -36f;
        tmp.reset();
        tmp.moveTo(x, y); tmp.cubicTo(x - 7, y - 6, x - 9, y + 3, x, y + 0.5f);
        tmp.moveTo(x, y); tmp.cubicTo(x + 7, y - 6, x + 9, y + 3, x, y + 0.5f);
        int cor = ap.mechas != 0 ? ap.mechas : 0xFFE8456E;
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cor);
        c.drawPath(tmp, p);
        linha(c, tmp, escuro(cor, 0.5f), 0.5f, 0.9f);
        p.setColor(escuro(cor, 0.25f)); c.drawCircle(x, y + 0.2f, 1.5f, p);
    }

    private void prendedor(Canvas c, float x, float y) {
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(cAcento);
        c.drawCircle(x, y, 2.4f, p);
        p.setColor(0x66FFFFFF); c.drawCircle(x - 0.7f, y - 0.8f, 0.8f, p);
    }

    private void zzz(Canvas c, long agora) {
        float f = (agora % 3000) / 3000f;
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setTextSize(7f);
        p.setColor(alfa(0xFF9FC3FF, 0.9f * (1 - f)));
        c.drawText("z", 26 + f * 6, -14 - f * 10, p);
        p.setTextSize(5f);
        p.setColor(alfa(0xFF9FC3FF, 0.7f * (1 - ((f + 0.5f) % 1))));
        float g = (f + 0.5f) % 1;
        c.drawText("z", 23 + g * 6, -8 - g * 10, p);
    }
}
