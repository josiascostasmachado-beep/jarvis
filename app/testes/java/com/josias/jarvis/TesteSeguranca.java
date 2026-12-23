package com.josias.jarvis;

import com.josias.jarvis.adb.DepuracaoSemFio;

/** Teste fora do celular de duas defesas pequenas: a lista de acessibilidade que vai para o shell e o texto que vai ao logcat. */
public class TesteSeguranca {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        String jarvis = DepuracaoSemFio.listaComAcessibilidade(null);
        confere(jarvis.startsWith("com.josias.jarvis/"), "lista vazia: só o serviço do Jarvis: " + jarvis);
        confere(DepuracaoSemFio.listaComAcessibilidade("null").equals(jarvis) && DepuracaoSemFio.listaComAcessibilidade("").equals(jarvis), "'null' e vazio também");
        confere(DepuracaoSemFio.listaComAcessibilidade("com.x/.Servico").equals("com.x/.Servico:" + jarvis), "junta ao que já estava ligado");
        confere(DepuracaoSemFio.listaComAcessibilidade("com.x/.Servico:" + jarvis).equals("com.x/.Servico:" + jarvis), "não repete o do Jarvis");
        confere(DepuracaoSemFio.listaComAcessibilidade("x'; rm -rf /; '").equals(jarvis), "texto com aspas ou ; não vai para o shell");
        confere(DepuracaoSemFio.listaComAcessibilidade("a/.B$c d").equals(jarvis), "espaço também recusa");
        System.out.println(falhas == 0 ? "TesteSeguranca: tudo certo" : "TesteSeguranca: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
