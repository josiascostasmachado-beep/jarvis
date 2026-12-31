package com.josias.jarvis.cerebro;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.ByteArrayOutputStream;

/** O lado Android da troca de cor ({@link CorCabelo}): lê a imagem que entra, faz as versões de cabelo azul e rosa e
 *  devolve as duas em PNG. Ligado em {@link Roupas#preparar} pelo {@link Armazem}. */
final class CorAndroid {
    private CorAndroid() { }

    /** {azul, rosa}; rosa null se a imagem não tem cabelo colorido (aí fica uma só). null se não leu a imagem. */
    static byte[][] preparar(byte[] imagem, Boolean roupaJunto) {
        Bitmap b = BitmapFactory.decodeByteArray(imagem, 0, imagem.length);
        if (b == null) return null;
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            String cor = CorCabelo.corDoCabelo(px, w, h);
            Log.i("Roupas", "imagem nova " + w + "x" + h + ": cabelo " + (cor == null ? "sem cor forte" : cor));
            if (cor == null) return new byte[][]{imagem, null};
            boolean junto = roupaJunto == null || roupaJunto;
            int[] azul = "azul".equals(cor) ? px : CorCabelo.trocar(px, w, h, "azul", junto);
            int[] rosa = CorCabelo.trocar(px, w, h, "rosa", junto);
            return new byte[][]{"azul".equals(cor) ? imagem : png(azul, w, h), png(rosa, w, h)};
        } finally { b.recycle(); }
    }

    static byte[] png(int[] px, int w, int h) {
        Bitmap s = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            s.compress(Bitmap.CompressFormat.PNG, 100, out);
            return out.toByteArray();
        } finally { s.recycle(); }
    }

    static final String PEDIDO = "Esta é a imagem do corpo inteiro da Safira (ilustração de anime), como aparece na tela do Josias. "
            + "Diga só a roupa, os calçados e os acessórios que ela está usando, numa frase curta em português do Brasil, sem "
            + "começar com \"ela está\" (exemplo: jaqueta preta aberta, camiseta branca, calça jeans e tênis brancos). "
            + "Não comente o corpo nem a pose.";

    /** O que ela veste na imagem: pela API da conversa (vê a imagem, quando o provedor aceita); senão, pelas cores. */
    static String descrever(java.io.File arquivo) {
        Bitmap b = BitmapFactory.decodeFile(arquivo.getPath());
        if (b == null) return null;
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            String visto = null;
            try { visto = Conversa.completarAgente("Você descreve roupas de ilustrações, curto e objetivo.", PEDIDO, jpegB64(b)); }
            catch (RuntimeException e) { Log.w("Roupas", "descrever pela API: " + e); }
            if (visto != null && visto.trim().length() > 5 && visto.length() < 400 && !visto.toLowerCase(java.util.Locale.ROOT).contains("não consigo ver")) {
                Log.i("Roupas", "roupa vista pela API (" + visto.length() + " letras)");
                return visto;
            }
            String cores = CorCabelo.coresDaRoupa(px, w, h);
            Log.i("Roupas", "roupa pelas cores: " + cores);
            return cores == null ? null : "roupa em " + cores;
        } finally { b.recycle(); }
    }

    /** JPEG pequeno (até 768 px de altura) sobre fundo cinza-claro (o JPEG não tem transparência), em base64. */
    static String jpegB64(Bitmap b) {
        float e = Math.min(1f, 768f / b.getHeight());
        int w = Math.max(1, Math.round(b.getWidth() * e)), h = Math.max(1, Math.round(b.getHeight() * e));
        Bitmap f = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            android.graphics.Canvas c = new android.graphics.Canvas(f);
            c.drawColor(0xFFE6E6EA);
            c.drawBitmap(b, null, new android.graphics.Rect(0, 0, w, h), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            f.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
        } finally { f.recycle(); }
    }
}
