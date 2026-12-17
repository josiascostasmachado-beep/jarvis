package com.josias.jarvis.cerebro;

import java.util.Arrays;

/** Teste fora do celular do ajuste do reconhecedor de voz: palavrão sem asterisco, nome dela e alternativas.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteTranscricao {
    static int falhas = 0;
    static void igual(String obtido, String esperado, String o) {
        boolean ok = esperado == null ? obtido == null : esperado.equals(obtido);
        System.out.println((ok ? "ok    " : "FALHOU ") + o + (ok ? "" : " -> [" + obtido + "]"));
        if (!ok) falhas++;
    }

    public static void main(String[] a) {
        // o que apareceu no chat (print de 17/12)
        igual(Transcricao.corrigir("p**** de c****** meu"), "porra de caralho meu", "porra de caralho");
        igual(Transcricao.corrigir("p*** que pariu"), "puta que pariu", "puta que pariu");
        igual(Transcricao.corrigir("P**** nenhuma"), "Porra nenhuma", "mantém a maiúscula");
        igual(Transcricao.corrigir("que m**** é essa"), "que merda é essa", "merda");
        igual(Transcricao.corrigir("vai se f****"), "vai se foder", "vai se foder");
        igual(Transcricao.corrigir("ele se f****"), "ele se fodeu", "se fodeu");
        igual(Transcricao.corrigir("f***-se"), "foda-se", "foda-se");
        igual(Transcricao.corrigir("vai tomar no c*"), "vai tomar no cu", "cu");
        igual(Transcricao.corrigir("seu c****"), "seu c****", "cuzão ou corno: na dúvida fica como veio");
        igual(Transcricao.corrigir("3 * 4"), "3 * 4", "conta não é palavrão");
        igual(Transcricao.corrigir("nota 5**"), "nota 5**", "número com asterisco fica");

        igual(Transcricao.corrigir("o que aconteceu sua filha"), "o que aconteceu, Safira", "\"sua filha\" no fim chamando por ela");
        igual(Transcricao.corrigir("o que aconteceu seu filha?"), "o que aconteceu, Safira?", "\"seu filha\" no fim");
        igual(Transcricao.corrigir("sua filha, abre o WhatsApp"), "Safira, abre o WhatsApp", "\"sua filha\" no começo");
        igual(Transcricao.corrigir("a Maria levou a filha dela"), "a Maria levou a filha dela", "filha de verdade fica");

        igual(Transcricao.escolher(Arrays.asList("o que aconteceu sua filha", "o que aconteceu Safira")),
                "o que aconteceu Safira", "alternativa com o nome dela ganha");
        igual(Transcricao.escolher(Arrays.asList("abre o YouTube", "abre o you tube")), "abre o YouTube", "empate fica com a primeira");
        igual(Transcricao.escolher(Arrays.asList("", "qual a idade da Luna ou da API")), "qual a idade da Luna ou da API", "pula vazia");
        igual(Transcricao.escolher(null), null, "sem alternativas");

        System.out.println(falhas == 0 ? "TesteTranscricao: tudo certo" : "TesteTranscricao: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
