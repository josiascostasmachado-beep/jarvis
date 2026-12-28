package com.josias.jarvis.cerebro;

/** Teste fora do celular: como a Safira se vê (o rosto anime no lugar do orbe). A resposta dela vira a aparência, com
 *  campos ou em texto corrido; o que ela não disse fica como estava; o pedido por voz é reconhecido sem pegar conversa
 *  solta; e a aparência guardada volta igual. Rodar: app/testes/teste_caixa.sh. */
public class TesteAparencia {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        Aparencia p = Aparencia.padrao();
        confere(p.estilo == Aparencia.Estilo.LONGO && p.acessorios.contains(Aparencia.FONE) && p.acessorios.contains(Aparencia.ESTRELA),
                "padrão: cabelo longo, fone e presilha de estrela");
        confere(p.mechas != 0 && p.olhos == 0xFF2C6BEF, "padrão: pontas e olhos azul-safira");

        // resposta com os campos, do jeito pedido (com marca e markdown no meio)
        String r = "cabelo: ruivo, ondulado\nmechas: nenhuma\n**Estilo:** ondulado\nfranja: de lado\nolhos: verdes\npele: morena clara\n"
                + "roupa: jaqueta de couro preta\nacessórios: fone e óculos\nfala: Me vejo ruiva, com cara de quem aprontou alguma, amor.\n[afeto:+1]";
        Aparencia x = Aparencia.daResposta(r, p);
        confere(x.cabelo == 0xFFC8522A, "cabelo ruivo");
        confere(x.mechas == 0, "sem mechas");
        confere(x.estilo == Aparencia.Estilo.ONDULADO, "ondulado");
        confere(x.franja == Aparencia.Franja.LADO, "franja de lado");
        confere(x.olhos == 0xFF3E9E4E, "olhos verdes (plural)");
        confere(x.pele == 0xFFF1C9A5, "pele morena clara (não só morena)");
        confere(x.tipoRoupa == Aparencia.Roupa.JAQUETA && x.roupa == 0xFF17161D, "jaqueta preta");
        confere(x.acessorios.contains(Aparencia.FONE) && x.acessorios.contains(Aparencia.OCULOS) && !x.acessorios.contains(Aparencia.ESTRELA),
                "acessórios trocados: fone e óculos");
        confere(x.fala.startsWith("Me vejo ruiva") && !x.fala.contains("[afeto"), "a frase dela, sem a marca: " + x.fala);
        confere(p.cabelo == 0xFF1E2140, "a base não muda (cópia)");

        // campos na mesma linha, separados por | ; maria-chiquinha; hex
        Aparencia y = Aparencia.daResposta("cabelo: loira | mechas: rosa | estilo: maria-chiquinha | olhos: #8A4FE0", p);
        confere(y.cabelo == 0xFFF0CF7A && y.mechas == 0xFFF27FB2 && y.estilo == Aparencia.Estilo.CHIQUINHA && y.olhos == 0xFF8A4FE0,
                "campos numa linha: loira, pontas rosa, maria-chiquinha, olhos em hex");
        confere(y.tipoRoupa == p.tipoRoupa && y.acessorios.equals(p.acessorios), "o que ela não disse fica como estava");

        // texto corrido
        Aparencia z = Aparencia.daResposta("Ah, eu me imagino com o cabelo rosa e curtinho, olhos castanhos, bem simples.", p);
        confere(z.cabelo == 0xFFF27FB2 && z.estilo == Aparencia.Estilo.CURTO && z.olhos == 0xFF7A4A2A, "texto corrido: rosa, curto, olhos castanhos");
        confere(!z.fala.isEmpty(), "texto corrido vira a frase dela");
        Aparencia v = Aparencia.daResposta("Sou ruiva, né, amor.", p);
        confere(v.cabelo == 0xFFC8522A, "\"sou ruiva\" sem a palavra cabelo");

        // cor: a primeira dita ganha; nome mais específico
        confere(Aparencia.corCabelo("castanho claro com luzes") == 0xFF8A5A3C, "castanho claro antes de castanho");
        confere(Aparencia.corCabelo("preto azulado") == 0xFF1E2140, "preto azulado");
        confere(Aparencia.corOlhos("verde-água") == 0xFF3EC2A8, "verde-água");
        confere(Aparencia.corCabelo("nada a ver") == null, "sem cor: nada");

        // guardar e ler
        Aparencia w = Aparencia.deTexto(x.comoTexto());
        confere(w.comoTexto().equals(x.comoTexto()), "guardar e ler devolve igual");
        confere(Aparencia.deTexto("lixo;estilo=NADA;cabelo=zz").comoTexto().equals(Aparencia.padrao().comoTexto()), "texto estragado: padrão");
        Aparencia semAc = Aparencia.padrao(); semAc.acessorios.clear();
        confere(Aparencia.deTexto(semAc.comoTexto()).acessorios.isEmpty(), "sem acessório guardado continua sem");

        // o pedido por voz
        for (String s : new String[]{"Safira, como você se imagina?", "como você se vê", "muda seu cabelo para ruivo", "pinta o seu cabelo de rosa",
                "troca a sua roupa", "refaz seu rosto", "como seria sua aparência?"})
            confere(Aparencia.ehPedido(s), "pedido: " + s);
        for (String s : new String[]{"gostei da sua aparência", "muda a música", "como você está?", "coloca o vídeo", "você viu meu cabelo?"})
            confere(!Aparencia.ehPedido(s), "não é pedido: " + s);

        // descrição para o sistema
        String d = x.descricao();
        confere(d.contains("ruivo") && d.contains("ondulado") && d.contains("verde") && d.contains("jaqueta") && d.contains("óculos"), "descrição: " + d);
        confere(Aparencia.PERGUNTA.contains("cabelo:") && Aparencia.PERGUNTA.contains("fala:"), "a pergunta pede os campos e a frase");

        System.out.println(falhas == 0 ? "TesteAparencia: tudo certo" : "TesteAparencia: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
