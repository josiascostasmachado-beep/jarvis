package com.josias.jarvis;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;

/** Desenha o {@link Rosto} num bitmap do tamanho real em pixels e apaga o que fica fora do círculo com borda suave
 *  (antialias). O clipPath direto na tela acelerada deixa a borda do círculo serrilhada. O bitmap é reaproveitado:
 *  só cresce quando a bolha cresce (modo home). */
final class RostoQuadro {
    private Bitmap bmp;
    private Canvas bc;
    private int lado = 0;
    private final Path fora = new Path();
    private final Paint pFora = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect origem = new Rect();
    private final RectF destino = new RectF();

    RostoQuadro() {
        pFora.setColor(0xFF000000);
        pFora.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        fora.setFillType(Path.FillType.EVEN_ODD);
    }

    /** {@code raio} nas unidades do canvas de destino; {@code pxPorUnidade}: quantos pixels da tela cada unidade tem. */
    void desenhar(Canvas c, Rosto r, float raio, float pxPorUnidade, long agora) {
        if (r.temArte()) { liberar(); r.desenharArte(c, raio, pxPorUnidade, agora); return; }  // a arte vai direto na GPU
        int n = Math.max(8, (int) Math.ceil(2 * raio * pxPorUnidade));
        if (bmp == null || bmp.getWidth() < n) {
            bmp = Bitmap.createBitmap(n + 16, n + 16, Bitmap.Config.ARGB_8888);
            bc = new Canvas(bmp);
        }
        if (n != lado) {
            lado = n;
            fora.reset();
            fora.addRect(0, 0, n, n, Path.Direction.CW);
            fora.addCircle(n / 2f, n / 2f, n / 2f - 0.5f, Path.Direction.CW);
        }
        bmp.eraseColor(0);
        bc.save();
        bc.clipRect(0, 0, n, n);
        bc.translate(n / 2f, n / 2f);
        r.desenhar(bc, n / 2f, agora, false);
        bc.restore();
        bc.drawPath(fora, pFora);  // apaga fora do círculo, com a borda suave
        origem.set(0, 0, n, n);
        destino.set(-raio, -raio, raio, raio);
        c.drawBitmap(bmp, origem, destino, pBmp);
    }

    void liberar() { bmp = null; bc = null; lado = 0; }  // sem recycle: a GPU pode ainda estar usando o último quadro
}
