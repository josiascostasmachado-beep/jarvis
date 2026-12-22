package com.josias.jarvis;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

/** Teste fora do celular do que protege o servidor HTTP local do Jarvis e a abertura de links:
 *  token, leitura de linha com teto e prazo, e só abrir https. */
public class TesteServidorLocal {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static boolean lancaIO(String texto, int max, long prazo) {
        try { JarvisService.lerLinha(new BufferedReader(new StringReader(texto)), max, prazo); return false; }
        catch (IOException e) { return true; }  // inclui SocketTimeoutException
    }

    public static void main(String[] a) throws Exception {
        String t = "0123456789abcdef0123";
        confere(JarvisService.tokenConfere(t, t), "token igual vale");
        confere(!JarvisService.tokenConfere(t, "0123456789abcdef0124"), "token diferente não vale");
        confere(!JarvisService.tokenConfere(t, null) && !JarvisService.tokenConfere(null, t), "sem token de um dos lados não vale");
        confere(!JarvisService.tokenConfere("curto", "curto"), "token curto (menos de 16) nunca vale");
        confere(!JarvisService.tokenConfere("", ""), "token vazio nunca vale");

        JarvisService.relogio = System::currentTimeMillis;
        long longe = System.currentTimeMillis() + 60_000;
        confere("GET /x HTTP/1.1".equals(JarvisService.lerLinha(new BufferedReader(new StringReader("GET /x HTTP/1.1\r\nresto")), 100, longe)), "lê a linha e tira o \\r");
        confere(JarvisService.lerLinha(new BufferedReader(new StringReader("")), 100, longe) == null, "fim sem nada: null");
        confere(lancaIO("a".repeat(50) + "\n", 10, longe), "linha acima do teto é recusada");
        confere(lancaIO("abc\n", 10, System.currentTimeMillis() - 1), "prazo vencido é recusado (conexão que pinga devagar)");

        confere(JarvisService.intentUrl("https://exemplo.com/a?b=1", null).getData().toString().equals("https://exemplo.com/a?b=1"), "link https vira intent");
        for (String ruim : new String[]{"http://x.com", "file:///sdcard/a", "javascript:alert(1)", "intent://x#Intent;end", "content://x", "", null}) {
            boolean recusou = false;
            try { JarvisService.intentUrl(ruim, null); } catch (IllegalArgumentException e) { recusou = true; }
            confere(recusou, "recusa " + ruim);
        }
        confere("com.android.chrome".equals(JarvisService.intentUrl("https://x.com", "com.android.chrome").getPackage()), "navegador escolhido vai no intent");
        System.out.println(falhas == 0 ? "TesteServidorLocal: tudo certo" : "TesteServidorLocal: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
