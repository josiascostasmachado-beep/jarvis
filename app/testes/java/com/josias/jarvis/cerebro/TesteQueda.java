package com.josias.jarvis.cerebro;

/** Teste fora do celular da "API fora do ar": quando a conversa pula a API e vai direto ao modelo do celular.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteQueda {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        // o que conta como "caiu"
        confere(Conversa.contaComoQueda("timeout"), "tempo esgotado: caiu");
        confere(Conversa.contaComoQueda("Unable to resolve host \"api.experientiallabs.ai\": No address associated with hostname"), "sem internet: caiu");
        confere(Conversa.contaComoQueda("failed to connect to api.x/1.2.3.4 (port 443) after 10000ms"), "não conectou: caiu");
        confere(Conversa.contaComoQueda("HTTP 502: Bad Gateway"), "HTTP 502: caiu");
        confere(Conversa.contaComoQueda("HTTP 503"), "HTTP 503: caiu");
        confere(Conversa.contaComoQueda("HTTP 429 (espere 20 s)"), "HTTP 429: limite, conta");
        confere(!Conversa.contaComoQueda("HTTP 401: {\"error\":\"chave ruim\"}"), "chave errada (401): não é queda, tenta de novo na próxima");
        confere(!Conversa.contaComoQueda("HTTP 400 / sem extras: HTTP 400"), "pedido recusado (400): não é queda");
        confere(!Conversa.contaComoQueda(Provedor.PARCIAL + "timeout"), "resposta cortada no meio: não é queda");
        confere(!Conversa.contaComoQueda("a resposta veio sem texto"), "resposta sem texto: não é queda");
        confere(!Conversa.contaComoQueda("endereço da API inválido (confira se começa com https://)"), "URL errada: não é queda");
        confere(!Conversa.contaComoQueda(null), "deu certo: não é queda");

        // quanto tempo pula a API
        Conversa.Queda q = new Conversa.Queda();
        String u = "https://api.experientiallabs.ai/v1";
        long t = 1_000_000L, min = 60_000L;
        confere(!q.ativa(u, t), "sem falha: usa a API");
        q.falhou(u, "HTTP 401", t);
        confere(!q.ativa(u, t + 1), "chave errada não liga a queda");
        q.falhou(u, "timeout", t);
        confere(q.ativa(u, t + 1) && q.ativa(u, t + 2 * min - 1) && !q.ativa(u, t + 2 * min), "1ª queda: pula a API por 2 min");
        confere(!q.ativa("https://outra/v1", t + 1), "outra API (trocou na tela): tenta ela");
        q.falhou(u, "timeout", t + 2 * min);
        confere(q.ativa(u, t + 2 * min + 4 * min - 1) && !q.ativa(u, t + 6 * min), "2ª queda seguida: 4 min");
        for (int i = 0; i < 6; i++) q.falhou(u, "HTTP 503", t);
        confere(q.ativa(u, t + 10 * min - 1) && !q.ativa(u, t + 10 * min), "quedas seguidas param em 10 min");
        q.deuCerto(u);
        confere(!q.ativa(u, t + 1), "respondeu de novo: volta para a API na hora");
        q.falhou(u, "timeout", t);
        confere(!q.ativa(u, t + 2 * min), "depois de voltar, a próxima queda começa de novo em 2 min");
        q.limpar();
        q.falhou(u, "HTTP 429 (espere 45 s)", t);
        confere(q.ativa(u, t + 44_000) && !q.ativa(u, t + 45_000), "429: pula pelo tempo que ela pediu");
        q.limpar();
        q.falhou(u, "HTTP 429 (espere 5 s)", t);
        confere(q.ativa(u, t + 29_000) && !q.ativa(u, t + 30_000), "429 curto: pelo menos 30 s");
        q.falhou(u, "timeout", t);
        q.limpar();
        confere(!q.ativa(u, t + 1), "salvou a API de novo na tela: tenta já");

        confere(Provedor.CONEXAO_MAX_MS <= 10000 && Provedor.CONEXAO_MAX_MS < Provedor.TIMEOUT_MS, "conectar desiste em até 10 s (antes 30)");

        System.out.println(falhas == 0 ? "TesteQueda: tudo certo" : "TesteQueda: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
