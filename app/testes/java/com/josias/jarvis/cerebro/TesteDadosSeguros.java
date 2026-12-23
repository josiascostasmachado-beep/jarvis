package com.josias.jarvis.cerebro;

import java.io.File;

/** Teste fora do celular: uma falha de leitura passageira não pode apagar os alarmes (antes o arquivo era renomeado
 *  como "corrompido" e a lista recomeçava do zero); arquivo estragado de verdade continua indo para o lado. */
public class TesteDadosSeguros {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) throws Exception {
        File pasta = java.nio.file.Files.createTempDirectory("lembretes").toFile();
        File arq = new File(pasta, "lembretes.json");
        Lembretes.arquivoTeste = arq;
        Armazem.gravar(arq, "{\"proximo_id\":7,\"itens\":[]}");
        confere(Lembretes.carregar().optInt("proximo_id") == 7, "lê o arquivo bom");
        // falha de leitura: no lugar do arquivo há uma pasta (FileInputStream falha, mas o arquivo "existe")
        arq.delete(); arq.mkdir();
        confere(Lembretes.carregar().optInt("proximo_id") == 7, "falha de leitura: usa o último conteúdo bom (id 7, não 1)");
        confere(arq.isDirectory() && pasta.list((d, n) -> n.contains("corrompido")).length == 0, "falha de leitura: nada é renomeado como corrompido");
        arq.delete();
        Armazem.gravar(arq, "isto não é json");
        confere(Lembretes.carregar().optInt("proximo_id") == 1, "arquivo estragado de verdade: recomeça");
        confere(pasta.list((d, n) -> n.contains("corrompido")).length == 1, "arquivo estragado de verdade: fica a cópia .corrompido");
        System.out.println(falhas == 0 ? "TesteDadosSeguros: tudo certo" : "TesteDadosSeguros: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
