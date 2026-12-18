package com.josias.jarvis.cerebro;

/** Teste fora do celular: a Safira só usa ferramenta (abrir app, Netflix, mídia, wi-fi, agente de tela) com pedido claro
 *  dele na mensagem atual. Conversa, opinião ou gosto (mesmo citando série, app ou música) fica só na conversa.
 *  Caso real: falando de Evangelion, "ver a série tem um peso redobrado" abriu a Netflix.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteIntencao {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final String CONVERSA = "modelo:1_5b";

    public static void main(String[] a) {
        String[][] casos = {
                // a conversa do print: nenhuma vira ação
                {"A brisa de parecer ter fumado um baseado, e o conflito bizarro do homem contra si mesmo, também o amor desconstruído "
                        + "e tímido de uma humanidade quebrada, e um mundo onde não existe protagonista, apenas seres humanos tentando "
                        + "salvar o que resta, no geral, gosto de tudo nele", CONVERSA},
                {"Com ele eu consegui entender o anime, mas acho que depois de entender tudo, ver a série tem um peso redobrado "
                        + "que não vi em nenhum outro lugar", CONVERSA},
                {"gosto de tudo nele", CONVERSA},
                {"Por que abriu a Netflix?", CONVERSA},
                // outras falas de conversa que antes viravam ação
                {"eu vi a série ontem e continuei pensando nela", CONVERSA},
                {"você assiste série?", CONVERSA},
                {"eu tava assistindo netflix ontem", CONVERSA},
                {"o próximo episódio foi muito foda", CONVERSA},
                {"qual a próxima série que você quer ver?", CONVERSA},
                {"essa música continua na minha cabeça", CONVERSA},
                {"isso me toca muito", CONVERSA},
                {"a música do linkin park toca no meu coração", CONVERSA},
                {"o vídeo pula muito no meu celular", CONVERSA},
                {"eu abri a porta e ela tava lá", CONVERSA},
                {"abre o jogo comigo, o que você acha de mim de verdade, sem enrolar", CONVERSA},
                {"meu horário de trabalho mudou", CONVERSA},
                {"eu gosto de usar o spotify pra estudar", CONVERSA},
                {"meu wifi tava ligado o dia todo", CONVERSA},
                {"liguei o wifi ontem e nada", CONVERSA},
                {"quero ver você feliz", CONVERSA},
                {"não quero ver a série agora", CONVERSA},
                {"eu procurei furadeira ontem e não achei", CONVERSA},
                // pedidos continuam funcionando
                {"abre a Netflix", "acao:abrir_app"},
                {"Safira, abre a Netflix", "acao:abrir_app"},
                {"pode abrir o whatsapp", "acao:abrir_app"},
                {"você pode abrir o WhatsApp?", "acao:abrir_app"},
                {"oi, abre o whatsapp por favor", "acao:abrir_app"},
                {"quero que você abra o Spotify", "acao:abrir_app"},
                {"quero entrar no spotify", "acao:abrir_app"},
                {"acessa o spotify", "acao:abrir_app"},
                {"procura furadeira", "acao:agente"},
                {"procura furadeira no Mercado Livre", "acao:agente"},
                {"você pode abrir o Mercado Livre e procurar furadeira?", "acao:agente"},
                {"continua a minha série", "acao:continuar_netflix"},
                {"quero continuar vendo minha série", "acao:continuar_netflix"},
                {"volta pro seriado que eu tava vendo", "acao:continuar_netflix"},
                {"toca a música", "acao:controle_midia"},
                {"pausa", "acao:controle_midia"},
                {"próxima", "acao:controle_midia"},
                {"próxima música", "acao:controle_midia"},
                {"pula essa música", "acao:controle_midia"},
                {"continua o som aí", "acao:controle_midia"},
                {"liga o wifi", "acao:toggle_wifi"},
                {"pode desligar o wi-fi", "acao:toggle_wifi"},
                {"que horas são", "acao:hora_atual"},
                {"me diz as horas", "acao:hora_atual"},
        };
        for (String[] c : casos) {
            String r = Router.classificar(c[0]).nome;
            confere(r.equals(c[1]), "\"" + c[0] + "\" -> " + r);
        }

        // a marca [tela:...] da conversa só vale com pedido na mensagem atual
        String[] semPedido = {
                "Com ele eu consegui entender o anime, mas acho que depois de entender tudo, ver a série tem um peso redobrado que não vi em nenhum outro lugar",
                "gosto de tudo nele", "Por que abriu a Netflix?", "o Mercado Livre tá com umas promoções boas", "nossa, que dia cansativo",
                "a série da Netflix que eu vi ontem era boa demais",
        };
        for (String t : semPedido) confere(!Router.pedeAcao(t) && !Cerebro.marcaValida("acao", t), "sem pedido, [tela:] ignorada: " + t);
        String[] comPedido = {
                "vê pra mim quanto tá a furadeira no Mercado Livre", "dá uma olhada no meu Instagram", "me mostra minhas fotos de ontem",
                "pode ver se chegou email do banco?", "quero que você procure um tênis barato", "tá, então abre o YouTube e coloca Linkin Park",
                "gostei da música. Manda ela pro Pedro no zap",
        };
        for (String t : comPedido) confere(Router.pedeAcao(t), "com pedido, [tela:] vale: " + t);
        confere(Cerebro.marcaValida("rotina", "resumo das promoções"), "rotina que ele criou continua podendo");

        // a resposta sobre o que ela fez bate com o que rodou
        confere(Historico.oQueFez("acao:continuar_netflix").contains("abriu a Netflix"), "histórico diz que abriu a Netflix");
        confere(Historico.oQueFez("api:Luna").isEmpty(), "conversa não ganha nota de ação");
        String instr = Historico.instrucao(new Historico.Resumo("", 0), System.currentTimeMillis(), false);
        confere(instr.contains("aconteceu de verdade") && instr.contains("nunca um pedido novo"), "não nega o que fez nem repete ação antiga");
        confere(Personalidade.MARCA.contains("só citado não é pedido") && Personalidade.MARCA.contains("Na dúvida, pergunte"),
                "o prompt só pede [tela:] com pedido claro");

        System.out.println(falhas == 0 ? "TesteIntencao: tudo certo" : "TesteIntencao: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
