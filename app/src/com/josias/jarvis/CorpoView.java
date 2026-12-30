package com.josias.jarvis;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;

import com.josias.jarvis.cerebro.Roupas;

/** O corpo inteiro da Safira na roupa atual, animado (no chat e no cartão "Rosto da Safira"). Some sem roupa nenhuma.
 *  Anima a ~30 fps só com a tela visível. */
public class CorpoView extends View {
    private final CorpoArte arte;
    private final int alturaDp;
    private final Runnable aoMudar = () -> post(this::recarregar);
    /** Chamado quando passa a ter (ou deixa de ter) roupa para mostrar. */
    public Runnable aoTrocar;
    private boolean tinha = false;

    public CorpoView(Context c, int alturaDp) {
        super(c);
        this.alturaDp = alturaDp;
        arte = new CorpoArte(Math.max(600, c.getResources().getDisplayMetrics().heightPixels));
        tinha = arte.pronto(SystemClock.uptimeMillis());
    }

    public boolean temRoupa() { return arte.pronto(SystemClock.uptimeMillis()); }

    public void recarregar() {
        arte.recarregar();
        boolean tem = arte.pronto(SystemClock.uptimeMillis());
        if (tem != tinha) { tinha = tem; requestLayout(); Runnable r = aoTrocar; if (r != null) r.run(); }
        invalidate();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); Roupas.aoMudar.add(aoMudar); recarregar(); }

    @Override protected void onDetachedFromWindow() { Roupas.aoMudar.remove(aoMudar); super.onDetachedFromWindow(); }

    @Override protected void onMeasure(int w, int h) {
        int alt = tinha ? Math.round(alturaDp * getResources().getDisplayMetrics().density) : 0;
        setMeasuredDimension(MeasureSpec.getSize(w), alt);
    }

    @Override protected void onDraw(Canvas c) {
        long agora = SystemClock.uptimeMillis();
        boolean tem = arte.pronto(agora);
        if (tem != tinha) { tinha = tem; requestLayout(); Runnable r = aoTrocar; if (r != null) r.run(); }
        if (!tem) return;
        float m = 4 * getResources().getDisplayMetrics().density;
        arte.desenhar(c, m, m, getWidth() - m, getHeight() - m, agora, 1f);
        if (isShown()) postInvalidateDelayed(33);
    }
}
