package com.josias.jarvis.cerebro;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Teste fora do celular do {@link Guia}: ordem, contagem do que falta, Xiaomi, cérebro sem chave e o resumo.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteGuia {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static Guia.Item item(List<Guia.Item> l, String id) {
        for (Guia.Item i : l) if (i.id.equals(id)) return i;
        return null;
    }

    static Guia.Estado tudoPronto() {
        Guia.Estado e = new Guia.Estado();
        e.ligado = e.microfone = e.sobrepor = e.acessibilidade = e.bateria = e.notificacoes = e.leitor = e.uso = e.arquivos = true;
        e.usoApi = "nuvem"; e.provedor = "Luna"; e.temUrl = e.temChave = true;
        e.gravouSafira = e.pareado = e.conectadoAdb = e.temToken = e.temPin = e.temVozDono = e.codigoVoz = true;
        return e;
    }

    public static void main(String[] a) {
        // ---- celular novo: quase tudo falta
        Guia.Estado novo = new Guia.Estado();
        List<Guia.Item> l = Guia.itens(novo);
        Set<String> ids = new HashSet<>();
        for (Guia.Item i : l) ids.add(i.id);
        confere(ids.size() == l.size(), "ids sem repetir");
        confere(item(l, Guia.INICIO_AUTOMATICO) == null, "fora da Xiaomi não mostra o início automático");
        confere(l.get(0).id.equals(Guia.MICROFONE), "começa pelo microfone");
        boolean ordem = true;
        for (int k = 1; k < l.size(); k++) if (l.get(k).nivel.ordinal() < l.get(k - 1).nivel.ordinal()) ordem = false;
        confere(ordem, "essenciais, depois recomendados, depois opcionais");
        confere(Guia.faltando(l, Guia.Nivel.ESSENCIAL) == Guia.total(l, Guia.Nivel.ESSENCIAL), "celular novo: falta todo o essencial");
        confere(Guia.resumo(l).startsWith("Faltam "), "resumo conta o que falta: " + Guia.resumo(l));
        confere(Guia.proximo(l).id.equals(Guia.MICROFONE), "próximo passo = microfone");
        confere(item(l, Guia.SAFIRA).detalhe.contains("Ligue o Jarvis"), "Safira desligado: manda ligar antes de gravar");
        confere(item(l, Guia.CEREBRO).detalhe.contains("modelo do celular") && item(l, Guia.CEREBRO).detalhe.contains("API"),
                "cérebro local sem modelo: pede para baixar o modelo do celular ou usar a API");

        // ---- tudo pronto
        List<Guia.Item> p = Guia.itens(tudoPronto());
        confere(Guia.resumo(p).equals("Tudo pronto."), "tudo pronto");
        confere(Guia.proximo(p) == null, "nada a fazer");
        confere(item(p, Guia.CEREBRO).detalhe.equals("Usando Luna em todas as perguntas."), "cérebro pronto diz o provedor");

        // ---- só falta o recomendado
        Guia.Estado r = tudoPronto();
        r.temToken = false;
        List<Guia.Item> lr = Guia.itens(r);
        confere(Guia.resumo(lr).equals("O essencial está pronto. Falta 1 recomendada."), "resumo do recomendado: " + Guia.resumo(lr));

        // ---- cérebro: chave
        Guia.Estado c = tudoPronto();
        c.temChave = false;
        Guia.Item ic = item(Guia.itens(c), Guia.CEREBRO);
        confere(ic.falta() && ic.detalhe.equals("Falta colar a chave da API de Luna."), "sem chave: falta colar a chave");
        c.semChavePorEscolha = true;
        confere(!item(Guia.itens(c), Guia.CEREBRO).falta(), "provedor sem chave de propósito conta como pronto");
        c.temUrl = false;
        confere(item(Guia.itens(c), Guia.CEREBRO).detalhe.contains("URL"), "sem URL: pede a URL");
        Guia.Estado d = tudoPronto();
        d.usoApi = "complexas";
        confere(item(Guia.itens(d), Guia.CEREBRO).detalhe.endsWith("nas perguntas difíceis."), "API só nas difíceis");

        // ---- cérebro: modelo do celular (vem no APK desde o PR 47)
        Guia.Estado m = tudoPronto();
        m.usoApi = "local"; m.temUrl = false; m.temChave = false; m.modeloCelular = true; m.modeloCelularRotulo = "1.5B";
        Guia.Item im = item(Guia.itens(m), Guia.CEREBRO);
        confere(!im.falta() && im.detalhe.equals("Usando o modelo do celular 1.5B (funciona sem internet)."), "só o modelo do celular: pronto [" + im.detalhe + "]");
        m.temUrl = true; m.temChave = true;
        confere(item(Guia.itens(m), Guia.CEREBRO).detalhe.endsWith("Luna fica de reserva."), "modelo do celular com a Luna de reserva");
        m.modeloCelular = false;
        Guia.Item sem = item(Guia.itens(m), Guia.CEREBRO);
        confere(!sem.falta() && sem.detalhe.contains("Luna responde"), "modo local sem modelo, mas com API: a API responde");
        Guia.Estado n = tudoPronto();
        n.temChave = false; n.modeloCelular = true;
        Guia.Item in = item(Guia.itens(n), Guia.CEREBRO);
        confere(!in.falta() && in.detalhe.startsWith("Falta colar a chave") && in.detalhe.contains("modelo do celular responde"),
                "API sem chave, com modelo do celular: pronto, e diz o que falta [" + in.detalhe + "]");

        // ---- Xiaomi: início automático
        Guia.Estado x = tudoPronto();
        x.xiaomi = true;
        x.inicioAutomatico = null;
        List<Guia.Item> lx = Guia.itens(x);
        Guia.Item ia = item(lx, Guia.INICIO_AUTOMATICO);
        confere(ia != null && ia.ok == null && ia.marca().equals("?"), "Xiaomi sem leitura: marca ?");
        confere(Guia.resumo(lx).equals("Tudo pronto."), "não dá para conferir não conta como falta");
        x.inicioAutomatico = false;
        confere(Guia.resumo(Guia.itens(x)).equals("Falta 1 coisa essencial."), "início automático desligado conta como essencial");

        // ---- depuração e desbloqueio
        Guia.Estado dp = tudoPronto();
        dp.pareado = false; dp.shizuku = true;
        confere(item(Guia.itens(dp), Guia.DEPURACAO).detalhe.contains("Shizuku"), "sem pareamento, com Shizuku: diz que usa o Shizuku");
        Guia.Estado ds = tudoPronto();
        ds.pinFalhou = true;
        confere(item(Guia.itens(ds), Guia.DESBLOQUEIO).falta(), "PIN que não abriu = falta");
        ds.pinFalhou = false; ds.temVozDono = false;
        confere(item(Guia.itens(ds), Guia.DESBLOQUEIO).detalhe.equals("Falta cadastrar a voz."), "só falta a voz");

        // ---- lembretes e alarmes
        Guia.Estado al = tudoPronto();
        al.alarmeExato = false;
        List<Guia.Item> lal = Guia.itens(al);
        confere(item(lal, Guia.ALARME_EXATO).falta() && item(lal, Guia.ALARME_EXATO).nivel == Guia.Nivel.RECOMENDADO, "alarme exato desligado = recomendado faltando");
        al.alarmeExato = true; al.telaCheia = false;
        confere(item(Guia.itens(al), Guia.TELA_CHEIA).detalhe.contains("notificação"), "sem tela cheia: diz que vira só notificação");
        confere(!item(Guia.itens(new Guia.Estado()), Guia.ALARME_EXATO).falta(), "Android antigo (sem essa trava) conta como pronto");

        // ---- a lista só muda quando o estado muda
        confere(Guia.assinatura(Guia.itens(tudoPronto())).equals(Guia.assinatura(p)), "mesma assinatura para o mesmo estado");
        confere(!Guia.assinatura(lr).equals(Guia.assinatura(p)), "assinatura muda quando algo muda");

        System.out.println(falhas == 0 ? "TesteGuia: tudo certo" : "TesteGuia: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
