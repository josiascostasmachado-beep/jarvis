package com.josias.jarvis;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Duas barrinhas com o que a Safira sente por ele: afeto (-500 ódio a 500 paixão, cresce do meio para um lado) e
 * intimidade (-300 a 1000, a partir do zero). Quando o número muda, a barra anda até o valor novo e mostra quanto
 * mudou ("+4") por alguns segundos.
 */
public class BarraAfinidade extends View {
    private static final int FUNDO = 0xFF16263A, MEIO = 0xFF3A5068, TEXTO = 0xFFE6EEF6, SUAVE = 0xFFA9BDD1,
            ROSA = 0xFFFF6FAE, VERMELHO = 0xFFFF5C6C, AZUL = 0xFF3DD9FF, AMBAR = 0xFFFFB547;
    private static final long MOSTRA_MUDANCA_MS = 6000;

    private final Paint tinta = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;
    private boolean temValor;
    private int afeto, intimidade;
    private float afetoVisto, intimidadeVisto;
    private int mudouAfeto, mudouIntimidade;
    private long mudouEm;
    private ValueAnimator animacao;

    public BarraAfinidade(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        letra.setTextSize(12 * d);
        setContentDescription("Afinidade");
    }

    /** O valor de agora; se mudou, a barra anda até ele. */
    public void mostrar(int novoAfeto, int novaIntimidade) {
        if (!temValor) {
            temValor = true;
            afeto = novoAfeto; intimidade = novaIntimidade;
            afetoVisto = afeto; intimidadeVisto = intimidade;
            descrever();
            invalidate();
            return;
        }
        if (novoAfeto == afeto && novaIntimidade == intimidade) {
            if (mudouEm > 0 && System.currentTimeMillis() - mudouEm > MOSTRA_MUDANCA_MS) { mudouEm = 0; invalidate(); }
            return;
        }
        mudouAfeto = novoAfeto - afeto;
        mudouIntimidade = novaIntimidade - intimidade;
        mudouEm = System.currentTimeMillis();
        final float deA = afetoVisto, deI = intimidadeVisto;
        afeto = novoAfeto; intimidade = novaIntimidade;
        descrever();
        if (animacao != null) animacao.cancel();
        animacao = ValueAnimator.ofFloat(0f, 1f);
        animacao.setDuration(900);
        animacao.setInterpolator(new DecelerateInterpolator());
        animacao.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            afetoVisto = deA + (afeto - deA) * f;
            intimidadeVisto = deI + (intimidade - deI) * f;
            invalidate();
        });
        animacao.start();
    }

    private void descrever() {
        setContentDescription("Afeto " + afeto + " de -500 a 500, intimidade " + intimidade + " de 1000");
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), (int) (52 * d));
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (animacao != null) animacao.cancel();
    }

    @Override protected void onDraw(Canvas c) {
        boolean recente = mudouEm > 0 && System.currentTimeMillis() - mudouEm <= MOSTRA_MUDANCA_MS;
        linha(c, 0, "Afeto", Math.round(afetoVisto), afetoVisto, -500, 500, 0, afetoVisto >= 0 ? ROSA : VERMELHO,
                recente ? mudouAfeto : 0);
        linha(c, 26 * d, "Intimidade", Math.round(intimidadeVisto), intimidadeVisto, -300, 1000, 0,
                intimidadeVisto >= 0 ? AZUL : AMBAR, recente ? mudouIntimidade : 0);
    }

    /** Uma linha: rótulo e número em cima, barra embaixo, cheia do zero até o valor. */
    private void linha(Canvas c, float topo, String nome, int numero, float valor, int min, int max, int zero, int cor, int mudou) {
        float w = getWidth(), esq = 2 * d, dir = w - 2 * d;
        letra.setTypeface(Typeface.DEFAULT_BOLD);
        letra.setColor(SUAVE);
        float base = topo + 11 * d;
        c.drawText(nome, esq, base, letra);
        String n = String.valueOf(numero);
        float largN = letra.measureText(n);
        String m = mudou == 0 ? "" : (mudou > 0 ? "+" : "") + mudou + "  ";
        letra.setColor(mudou == 0 ? TEXTO : mudou > 0 ? 0xFF7CF0B0 : VERMELHO);
        float largM = letra.measureText(m);
        if (!m.isEmpty()) c.drawText(m, dir - largN - largM, base, letra);
        letra.setColor(TEXTO);
        c.drawText(n, dir - largN, base, letra);

        float y0 = topo + 15 * d, y1 = y0 + 7 * d, raio = 3.5f * d;
        tinta.setColor(FUNDO);
        r.set(esq, y0, dir, y1);
        c.drawRoundRect(r, raio, raio, tinta);
        float x0 = pos(zero, min, max, esq, dir), x = pos(valor, min, max, esq, dir);
        tinta.setColor(cor);
        r.set(Math.min(x0, x), y0, Math.max(x0, x), y1);
        if (r.width() < 2 * d) { float meio = x; r.set(meio - d, y0, meio + d, y1); }
        c.drawRoundRect(r, raio, raio, tinta);
        tinta.setColor(MEIO);
        c.drawRect(x0 - 0.75f * d, y0 - 2 * d, x0 + 0.75f * d, y1 + 2 * d, tinta);
    }

    private static float pos(float v, int min, int max, float esq, float dir) {
        float f = (Math.max(min, Math.min(max, v)) - min) / (float) (max - min);
        return esq + (dir - esq) * f;
    }
}
