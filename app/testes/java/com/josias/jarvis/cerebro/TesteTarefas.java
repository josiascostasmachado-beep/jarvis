package com.josias.jarvis.cerebro;

/** Teste fora do celular de quando um passo de tarefa conta como falha (e pausa a tarefa).
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteTarefas {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        String[] certas = {
                "Não deve chover amanhã em Içara: a chance é de 10%.",
                "Não está chovendo agora em Içara. No resto do dia a chance é de 20%.",
                "Não deve fazer frio amanhã.",
                "Não muito: amanhã a máxima é de 25 graus.",
                "Não tem nenhuma notificação nova.",
                "Não tenho mensagens novas do WhatsApp.",
                "Pronto, abri o WhatsApp.",
        };
        for (String r : certas) confere(!Tarefas.passoFalhou(r), "resposta certa não pausa: " + r);
        String[] erradas = {
                "", null,
                "Erro: sem internet",
                "Não consegui abrir o app.",
                "Nao consegui ler a tela.",
                "Não achei o contato Maria.",
                "Não encontrei a cidade Xyz.",
                "Não entendi o pedido.",
                "Não foi possível falar com a API.",
                "Não deu para tocar no botão.",
                "O celular está bloqueado.",
                "Demorei demais e parei.",
                "App não encontrado.",
                "[ação reconhecida] abrir",
        };
        for (String r : erradas) confere(Tarefas.passoFalhou(r), "falha pausa: " + r);
        System.out.println(falhas == 0 ? "TesteTarefas: tudo certo" : "TesteTarefas: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
