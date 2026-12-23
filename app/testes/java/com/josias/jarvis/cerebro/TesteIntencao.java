package com.josias.jarvis.cerebro;

/** Teste fora do celular: a Safira só usa ferramenta (abrir app, Netflix, mídia, wi-fi, agente de tela) com pedido claro
 *  dele na mensagem atual. Conversa, opinião ou gosto (mesmo citando série, app ou música) fica só na conversa.
 *  Caso real: falando de Evangelion, "ver a série tem um peso redobrado" abriu a Netflix.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteIntencao {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final String CONVERSA = "modelo:1_5b";

    /** Print de 22/12, 17:47 a 18:11: as falas reais dele depois de ela oferecer, que ficavam em loop de "quer que eu faça?";
     *  "digita isso" que digitou as palavras "isso..."; "Cláudio Duarte" virando contato; e "me avisa quando chegar
     *  notificação do Claude". */
    static void print2212() {
        long agora = 1_800_000_000_000L, min = 60_000L;
        String[][] ofertas = {
                {"Ah, agora entendi: é no aplicativo Claude, aba Jarvis for Android. Quer que eu faça isso agora no celular? É só dizer \"pode\".", "por favor pode dar sequência"},
                {"Você quer que eu continue no aplicativo Claude, entre no Cloud e abra a aba Jarvis for Android?", "exatamente isso pode fazer isso"},
                {"Ah, certo. Quer que eu siga até Cloud > Jarvis for Android por lá?", "sim pode ir"},
                {"Você quer que eu apague o texto que está na barra de mensagens?", "o que que foi que eu disse foi isso então que só faz"},
                {"Você perguntou se eu ia apagar o que está na barra; quer que eu apague o texto dela?", "eu quero"},
                {"Você quer que eu apague o texto que está na barra de mensagem?", "eu quero isso"},
                {"Josias, você quer que eu apague agora o texto da barra de mensagem?", "eu quero que tu Apague a desgraça do texto que está na porra da barra de mensagem"},
                {"Ah, você quis dizer pra eu digitar literalmente o texto das alterações na barra de mensagem? Quer que eu faça isso agora?", "tu vai apagar o que tá na barra de mensagens agora"},
        };
        for (String[] o : ofertas) {
            java.util.List<Memoria.Troca> h = new java.util.ArrayList<>();
            h.add(new Memoria.Troca("antes", o[0], agora - min, "api:Luna"));
            confere(Oferta.confirma(o[1], h, agora), "depois da oferta, \"" + o[1] + "\" faz");
        }
        String[][] naoFaz = {
                {"Quer que eu apague o texto da barra?", "não sua filha eu já tô aqui com aberto eu só tô fazendo requisição por mensagem"},
                {"Quer que eu apague o texto da barra?", "perfeito muito obrigado"},
                {"Quer que eu abra o Claude agora?", "Por que no emulador?"},
                {"Quer que eu abra o Claude agora?", "gosto de tudo nele, a série é linda"},
        };
        for (String[] o : naoFaz) {
            java.util.List<Memoria.Troca> h = new java.util.ArrayList<>();
            h.add(new Memoria.Troca("antes", o[0], agora - min, "api:Luna"));
            confere(!Oferta.confirma(o[1], h, agora), "depois da oferta, \"" + o[1] + "\" não faz");
        }
        confere("apague o texto que está na barra de mensagens".equals(Oferta.pedidoDaOferta("Você quer que eu apague o texto que está na barra de mensagens?")),
                "o pedido sai da pergunta dela");
        confere(Oferta.pedidoDaOferta("Quer que eu faça isso agora no celular? É só dizer \"pode\".") == null, "\"faça isso\" não diz o quê");
        java.util.List<Memoria.Troca> apaga = new java.util.ArrayList<>();
        apaga.add(new Memoria.Troca("tu vai apagar?", "Josias, você quer que eu apague agora o texto da barra de mensagem?", agora - min, "api:Luna"));
        confere("apague agora o texto da barra de mensagem".equals(Oferta.acaoAceita("eu quero isso", apaga, agora)), "\"eu quero isso\" faz o que ela ofereceu");
        confere(Router.pedeAcao("eu quero que tu Apague a desgraça do texto que está na porra da barra de mensagem"), "\"quero que tu apague\" é pedido");

        // "digita isso aqui pra mim": o texto que ela escreveu, não as palavras "isso aqui pra mim"
        for (String f : new String[]{"digita isso aqui pra mim", "digita isso na barra de mensagens por favor", "escreve o texto que você fez",
                "digita literalmente essas palavras", "cola essa mensagem aí"}) {
            Router.Rota r = Router.classificar(f);
            confere("acao:tela".equals(r.nome) && "digitar".equals(r.parametros.get("op")) && "1".equals(r.parametros.get("anterior")),
                    "\"" + f + "\" digita o texto dela: " + r.nome + " " + r.parametros);
        }
        Router.Rota bomDia = Router.classificar("digita Bom dia, Maria!");
        confere(!bomDia.parametros.containsKey("anterior") && "Bom dia, Maria".equals(bomDia.parametros.get("texto")), "\"digita Bom dia\" continua digitando o que ele disse");
        java.util.List<String> resp = java.util.Arrays.asList("Oi, Josias.",
                "Tá, entendi. Manda isso: \u201cClaude, analise o projeto Jarvis for Android e implemente o recebimento de notificações futuras.\u201d",
                "Ah, porra, entendi.");
        confere("Claude, analise o projeto Jarvis for Android e implemente o recebimento de notificações futuras.".equals(Oferta.textoParaDigitar(resp)),
                "acha o texto entre aspas que ela escreveu antes");
        confere("Oi pessoal, chego às 8 hoje".equals(Oferta.textoParaDigitar(java.util.Arrays.asList("A mensagem: Oi pessoal, chego às 8 hoje"))),
                "acha o texto depois de \"A mensagem:\"");
        confere(Oferta.textoParaDigitar(java.util.Arrays.asList("Boa noite, Josias.")) == null, "sem texto, não inventa");

        // "Claude" na fala
        confere(Transcricao.nomeDoClaude("manda uma mensagem para o Cláudio Duarte").equals("manda uma mensagem para o Claude Duet"), "Cláudio Duarte vira Claude Duet");
        confere(Transcricao.nomeDoClaude("entra no cloud e vai na aba").equals("entra no Claude e vai na aba"), "Cloud vira Claude");
        confere(Transcricao.nomeDoClaude("o link do cloud.amformaturas.net").contains("cloud.amformaturas.net"), "endereço com cloud fica");
        confere("com.anthropic.claude".equals(Ponte.MAPA_APPS.get("claude")), "abrir o Claude acha o app");

        // "me avisa quando chegar notificação do Claude": avisa uma vez, no aviso automático
        try { Avisos.arquivoTeste = java.io.File.createTempFile("avisos", ".json"); Avisos.arquivoTeste.delete(); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        for (String f : new String[]{"me avisa quando chegar notificação do Claude avisando que saiu o APK novo",
                "assim que sair a notificação nova do Claude Duet me avisa", "Safira, me avisa quando chegar uma mensagem do Pedro"}) {
            Router.Rota r = Router.classificar(f);
            confere("acao:avisos".equals(r.nome) && "esperar".equals(r.parametros.get("op")), "\"" + f + "\" -> " + r.nome + " " + r.parametros);
        }
        long t0 = System.currentTimeMillis();
        java.util.Map<String, String> par = new java.util.HashMap<>();
        par.put("op", "esperar"); par.put("nome", Router.classificar("assim que sair a notificação nova do Claude Duet me avisa").parametros.get("nome"));
        String resposta = Avisos.responder(par, t0);
        confere(resposta.startsWith("Combinado: assim que chegar notificação de Claude duet"), "confirma a espera: " + resposta);
        org.json.JSONObject item = new org.json.JSONObject();
        try { item.put("fonte", "notificacao").put("app", "com.anthropic.claude").put("app_nome", "Claude").put("conversa", "Claude")
                .put("remetente", "").put("texto", "Saiu o APK novo do Jarvis").put("quando", t0); }
        catch (org.json.JSONException e) { throw new RuntimeException(e); }
        Avisos.Candidato c = Avisos.classificar(item, t0);
        confere(c.nivel == Avisos.Nivel.ALTA && Avisos.MOTIVO_ESPERA.equals(c.motivo), "a notificação do Claude vira aviso: " + c.nivel + " " + c.motivo);
        Avisos.tirarEspera(item, t0);  // o que Avisos.chegou faz quando avisa
        confere(Avisos.esperaQueCasa(Avisos.config(), item, t0 + 1000) == null, "avisa uma vez só");
        Avisos.arquivoTeste = null;
    }

    /** Caso real (22/12): ela ofereceu abrir a playlist e "por favor pode fazer isso" não contava como pedido; e dizia
     *  "Vou abrir..." e logo depois "Não mexi no celular". */
    static void oferta() {
        String[] sim = {"por favor pode fazer isso", "sim, faz", "pode", "Safira, pode sim", "bora", "faz isso por favor", "pode abrir",
                "isso, pode colocar", "claro", "ok, manda"};
        for (String t : sim) confere(Oferta.ehConfirmacao(t), "sim curto: " + t);
        String[] nao = {"perfeito Muito obrigado", "não, deixa", "pode esperar", "isso é verdade", "minha playlist de rock",
                "pode ser que eu goste mais da série", "depois você faz", "gosto de tudo nele"};
        for (String t : nao) confere(!Oferta.ehConfirmacao(t), "não é sim curto: " + t);

        long agora = 1_800_000_000_000L, min = 60_000L;
        java.util.List<Memoria.Troca> h = new java.util.ArrayList<>();
        h.add(new Memoria.Troca("minha playlist de rock", "Adoro! " + Cerebro.SEM_PEDIDO, agora - min, "api:Luna"));
        confere(Oferta.confirma("por favor pode fazer isso", h, agora), "\"pode fazer isso\" depois da pergunta dela vale como pedido");
        confere(!Oferta.confirma("perfeito Muito obrigado", h, agora), "agradecer não é pedido");
        java.util.List<Memoria.Troca> oferece = new java.util.ArrayList<>();
        oferece.add(new Memoria.Troca("minha playlist de rock", "Quer que eu coloque tua playlist de rock no YouTube Music?", agora - min, "api:Luna"));
        confere(Oferta.confirma("sim, faz", oferece, agora), "sim depois de \"quer que eu coloque\"");
        java.util.List<Memoria.Troca> velha = new java.util.ArrayList<>();
        velha.add(new Memoria.Troca("minha playlist de rock", "Quer que eu coloque tua playlist?", agora - 20 * min, "api:Luna"));
        confere(!Oferta.confirma("pode", velha, agora), "oferta de 20 min atrás não vale");
        java.util.List<Memoria.Troca> conversa = new java.util.ArrayList<>();
        conversa.add(new Memoria.Troca("gosto de tudo nele", "Evangelion é isso: gente quebrada tentando salvar algo.", agora - min, "api:Luna"));
        confere(!Oferta.confirma("pode", conversa, agora), "\"pode\" sem oferta dela não vira ação");

        Oferta.guardar("abrir o YouTube Music no Brave e tocar a playlist de rock", agora);
        confere(Oferta.confirma("por favor pode fazer isso", null, agora + min), "oferta guardada vale para o sim seguinte");
        confere(Oferta.pendente(agora + 11 * min) == null, "oferta guardada expira em 10 min");
        Oferta.limpar();
        confere(Oferta.pendente(agora) == null, "limpar tira a oferta");

        confere(Cerebro.SEM_PEDIDO.trim().endsWith("\"pode\".") && Cerebro.SEM_PEDIDO.startsWith("Quer que eu")
                && !Cerebro.SEM_PEDIDO.contains("Não mexi"), "sem pedido ela pergunta, não diz que não mexeu: " + Cerebro.SEM_PEDIDO);
        confere(Oferta.falaDeAcao(Cerebro.SEM_PEDIDO), "a pergunta dela conta como oferta");
        confere(Oferta.AVISO_COM_ACAO.contains("sem pedir autorização") && Oferta.AVISO_COM_ACAO.contains("não diga que não consegue")
                && Oferta.AVISO_COM_ACAO.contains("só conversa ou opinião, só responda"), "o aviso do app: pedido ela faz sem pedir autorização, conversa só responde");
        java.util.List<org.json.JSONObject> ms = new java.util.ArrayList<>();
        ms.add(Conversa.msg("system", "s"));
        ms.add(Conversa.msg("user", "minha playlist de rock"));
        Conversa.comAviso(ms, Oferta.AVISO_SEM_ACAO);
        confere(ms.get(1).optString("content").equals(Oferta.AVISO_SEM_ACAO + "\nminha playlist de rock"), "o aviso vai antes da mensagem dele");
    }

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
        confere(Personalidade.MARCA.contains("só citado não é pedido") && Personalidade.MARCA.contains("sem pedir autorização") && !Personalidade.MARCA.contains("Na dúvida, pergunte"),
                "o prompt só pede [tela:] com pedido claro");

        oferta();
        print2212();

        System.out.println(falhas == 0 ? "TesteIntencao: tudo certo" : "TesteIntencao: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
