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
            if (cor == null) return new byte[][]{imagem, null, null};
            boolean junto = roupaJunto == null || roupaJunto;
            byte[][] out = new byte[CorCabelo.CORES.length][];
            for (int k = 0; k < CorCabelo.CORES.length; k++) {
                String alvo = CorCabelo.CORES[k];
                out[k] = alvo.equals(cor) ? imagem : png(CorCabelo.trocar(px, w, h, alvo, junto), w, h);
            }
            return out;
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

    /** Para o modelo do cartão "Visão da tela" (que descreve telas num formato próprio): pede a linha ROUPA no fim. */
    static final String PEDIDO_VISAO = "Esta imagem não é uma tela de app: é a ilustração de corpo inteiro da Safira (anime). "
            + "Responda só com uma linha que comece com ROUPA: e diga a roupa, os calçados e os acessórios dela numa frase curta "
            + "em português do Brasil (exemplo: ROUPA: jaqueta preta aberta, camiseta branca, calça jeans e tênis brancos). "
            + "Não comente o corpo nem a pose.";

    /** A roupa na resposta da visão: a linha ROUPA:, senão o item de imagem/foto, senão o começo do texto. */
    static String roupaDaVisao(String r) {
        if (r == null || r.trim().isEmpty()) return null;
        String item = null;
        for (String linha : r.split("\\r?\\n")) {
            String l = linha.trim();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)^\\W*roupa\\s*:\\s*(.+)$").matcher(l);
            if (m.find()) return m.group(1).trim();
            String[] partes = l.split("\\|");
            if (item == null && partes.length >= 3 && partes[1].trim().matches("(?i)imagem|foto|pessoa")) item = partes[2].trim();
        }
        if (item != null) return item;
        String t = r.replaceAll("(?im)^\\s*TELA:.*$", "").trim();
        return t.isEmpty() ? null : Texto.cortar(t.replaceAll("\\s+", " "), 220);
    }

    /** O que ela veste na imagem: pela API da conversa (vê a imagem, quando o provedor aceita); senão, pelas cores. */
    static String descrever(java.io.File arquivo) {
        Bitmap b = BitmapFactory.decodeFile(arquivo.getPath());
        if (b == null) return null;
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            String visto = null, jpeg = jpegB64(b);
            // 1º o modelo com visão do cartão "Visão da tela" (Gemini...): a Luna da conversa não enxerga
            if (VisaoTela.pronta()) {
                try { visto = roupaDaVisao(VisaoTela.descrever(PEDIDO_VISAO, jpeg)); }
                catch (RuntimeException e) { Log.w("Roupas", "descrever pela visão: " + e); }
                Log.i("Roupas", "visão da tela: " + (visto == null ? "não descreveu" : visto.length() + " letras"));
            }
            if (visto == null) {
                try { visto = Conversa.completarAgente("Você descreve roupas de ilustrações, curto e objetivo.", PEDIDO, jpeg); }
                catch (RuntimeException e) { Log.w("Roupas", "descrever pela API: " + e); }
            }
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
