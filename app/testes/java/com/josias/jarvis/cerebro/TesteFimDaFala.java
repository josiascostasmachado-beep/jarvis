package com.josias.jarvis.cerebro;

/** Teste fora do celular de quando o Jorge terminou de falar (espera depois da pausa e junção dos trechos).
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteFimDaFala {
    static int falhas = 0;
    static void igual(Object obtido, Object esperado, String o) {
        boolean ok = esperado == null ? obtido == null : esperado.equals(obtido);
        System.out.println((ok ? "ok    " : "FALHOU ") + o + (ok ? "" : " -> [" + obtido + "]"));
        if (!ok) falhas++;
    }

    public static void main(String[] a) {
        // frase cortada no meio: ainda vem coisa
        igual(FimDaFala.pareceIncompleta("eu queria saber se você gosta de rock e"), true, "termina em \"e\"");
        igual(FimDaFala.pareceIncompleta("abre o YouTube porque"), true, "termina em \"porque\"");
        igual(FimDaFala.pareceIncompleta("me lembra de comprar pão na"), true, "termina em \"na\"");
        igual(FimDaFala.pareceIncompleta("então, tipo assim"), true, "termina em \"tipo assim\"");
        igual(FimDaFala.pareceIncompleta("olha só,"), true, "termina em vírgula");
        igual(FimDaFala.pareceIncompleta("eu tava pensando..."), true, "termina em reticências");
        igual(FimDaFala.pareceIncompleta("Safira"), true, "só o nome: o pedido ainda vem");
        igual(FimDaFala.pareceIncompleta("ei Safira"), true, "\"ei Safira\"");
        igual(FimDaFala.pareceIncompleta("não sei se"), true, "termina em \"se\"");
        // frase inteira: espera só o normal
        igual(FimDaFala.pareceIncompleta("abre o WhatsApp"), false, "pedido inteiro");
        igual(FimDaFala.pareceIncompleta("que horas são?"), false, "pergunta com ponto de interrogação");
        igual(FimDaFala.pareceIncompleta("Safira, abre o Spotify"), false, "nome e pedido");
        igual(FimDaFala.pareceIncompleta("eu também"), false, "\"também\" pode terminar");
        igual(FimDaFala.pareceIncompleta("não sei como"), false, "\"como\" pode terminar");
        igual(FimDaFala.pareceIncompleta(""), false, "vazio");
        igual(FimDaFala.pareceIncompleta(null), false, "nulo");

        igual(FimDaFala.janela("abre o WhatsApp", 700), 700L, "janela normal");
        igual(FimDaFala.janela("abre o WhatsApp e", 700), 1900L, "janela maior com frase cortada");
        igual(FimDaFala.janela("abre o WhatsApp e", 0), 0L, "0 desliga a espera");
        igual(FimDaFala.janela("oi", 99999), 5000L, "valor alto fica no máximo");

        igual(FimDaFala.lerEspera("1500"), 1500L, "cartão: número");
        igual(FimDaFala.lerEspera(" 2.000 ms "), 2000L, "cartão: com ponto e ms");
        igual(FimDaFala.lerEspera("0"), 0L, "cartão: 0 desliga");
        igual(FimDaFala.lerEspera("9000"), null, "cartão: acima do máximo");
        igual(FimDaFala.lerEspera("-1"), null, "cartão: negativo");
        igual(FimDaFala.lerEspera("abc"), null, "cartão: texto");

        // juntar os trechos
        igual(FimDaFala.juntar("", "abre o YouTube"), "abre o YouTube", "primeiro trecho");
        igual(FimDaFala.juntar("abre o YouTube", ""), "abre o YouTube", "nada novo");
        igual(FimDaFala.juntar("eu queria saber se você gosta de rock e", "qual a sua banda favorita"),
                "eu queria saber se você gosta de rock e qual a sua banda favorita", "trecho novo vai no fim");
        igual(FimDaFala.juntar("abre o", "abre o YouTube Music"), "abre o YouTube Music", "reconhecedor devolveu tudo de novo");
        igual(FimDaFala.juntar("abre o YouTube Music", "YouTube Music"), "abre o YouTube Music", "repetiu só o fim");
        igual(FimDaFala.juntar("me conta uma coisa sobre", "uma coisa sobre o Linkin Park"),
                "me conta uma coisa sobre o Linkin Park", "fim de um é o começo do outro");
        igual(FimDaFala.juntar("Você é", "é linda"), "Você é é linda", "uma palavra só repetida não conta como emenda");
        igual(FimDaFala.juntar("Safira", "abre o Brave"), "Safira abre o Brave", "nome e depois o pedido");

        // fala enquanto a resposta chega: cada frase sai assim que fecha, sem as marcas
        java.util.List<String> faladas = new java.util.ArrayList<>();
        Conversa.Fatiador fat = new Conversa.Fatiador(faladas::add);
        Personalidade.Filtro filtro = new Personalidade.Filtro(fat::add);
        filtro.pedaco("Oi, Josia");
        filtro.pedaco("zinho! [afe");
        filtro.pedaco("to:+2] Hoje tô de bom humor. ");
        igual(faladas.size(), 1, "a primeira frase sai antes do fim da resposta");
        filtro.pedaco("E você");
        igual(faladas.size(), 2, "a segunda sai quando a próxima começa a chegar");
        igual(String.join(" | ", faladas).contains("["), false, "marca [afeto] não chega na fala");
        igual(faladas.contains("E você"), false, "frase pela metade espera");
        filtro.fim(); fat.fim();
        igual(faladas.get(faladas.size() - 1), "E você", "o resto sai no fim");
        igual(filtro.delta(), 2, "a marca ainda conta para o afeto");

        igual(Cerebro.ritmoDaResposta(4, 1200, 3400, 3500), "resposta: começou a falar em 1,2 s, enquanto o resto chegava (4 frases, fim em 3,5 s)", "diagnóstico: streaming");
        igual(Cerebro.ritmoDaResposta(4, 5000, 5020, 5030), "resposta: 4 frases chegaram juntas em 5,0 s (a API mandou tudo de uma vez, sem streaming)", "diagnóstico: tudo de uma vez");
        igual(Cerebro.ritmoDaResposta(1, 900, 900, 950), "resposta: 1 frase, chegou em 0,9 s", "diagnóstico: uma frase");

        // cortar a fala dizendo o nome: se a fala dela tem o nome, o detector ouviria ela mesma
        igual(FimDaFala.temNome("Oi, aqui é a Safira, prazer!", "Safira"), true, "fala dela com o nome");
        igual(FimDaFala.temNome("O Jarvis original era mais sério.", "Safira"), true, "fala com Jarvis");
        igual(FimDaFala.temNome("Tô ouvindo, Josiazinho.", "Safira"), false, "fala sem o nome");
        igual(FimDaFala.temNome("Gosto de safiras azuis.", "Safira"), false, "\"safiras\" não é o nome");
        igual(FimDaFala.temNome(null, "Safira"), false, "nada falado");

        // medidor de volume: fecha o pedido logo que ele cala, sem cortar no meio
        FimDaFala.Medidor md = new FimDaFala.Medidor();
        long t = 0;
        for (int i = 0; i < 10; i++, t += 50) md.rms(-2f, t);          // silêncio
        igual(md.falou(), false, "volume: silêncio não é fala");
        md.rms(8f, t); t += 50; md.rms(-2f, t); t += 50;                // estalo curto
        igual(md.falou(), false, "volume: estalo não é fala");
        for (int i = 0; i < 30; i++, t += 50) md.rms(i % 4 == 0 ? 2f : 7f, t);  // fala (com sílabas mais baixas)
        igual(md.falou(), true, "volume: fala contínua");
        long fimFala = t - 50;
        igual(md.acabou(fimFala + 500, "abre o YouTube"), false, "pausa curta não fecha");
        for (int i = 0; i < 50; i++, t += 50) md.rms(-2f, t);
        igual(md.acabou(fimFala + 950, "abre o YouTube"), false, "0,9 s ainda é pausa");
        igual(md.acabou(fimFala + 1350, "abre o YouTube"), true, "1,3 s calado fecha o pedido");
        igual(md.acabou(fimFala + 950, "abre o YouTube e"), false, "frase cortada espera mais");
        igual(md.acabou(fimFala + 1850, "abre o YouTube e"), false, "frase cortada: 1,8 s ainda espera");
        igual(md.acabou(fimFala + 2350, "abre o YouTube e"), true, "frase cortada fecha com 2,3 s");
        igual(md.acabou(fimFala + 950, ""), false, "sem texto não fecha (o reconhecedor ainda não entendeu)");
        FimDaFala.Medidor sem = new FimDaFala.Medidor();
        igual(sem.acabou(5000, "abre o YouTube"), false, "sem eventos de volume não decide");

        System.out.println(falhas == 0 ? "TesteFimDaFala: tudo certo" : "TesteFimDaFala: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
