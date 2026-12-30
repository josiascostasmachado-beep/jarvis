package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.List;

/**
 * Guia de configuração: junta num lugar só o que já está pronto e o que falta (permissões, gravar "Safira", chave da
 * API, pareamento, token do GitHub...). Só decide o texto e a ordem; quem lê o estado e abre cada tela é a ConfiguracaoActivity.
 *
 * O estado só tem sim/não e o nome do provedor: nunca a chave, o token, o PIN ou a senha. Por isso nada secreto
 * aparece no guia, nem por engano.
 */
public final class Guia {
    private Guia() { }

    public enum Nivel { ESSENCIAL, RECOMENDADO, OPCIONAL }

    /** Ids dos itens (a ConfiguracaoActivity escolhe a ação de cada um pelo id). */
    public static final String LIGADO = "ligado", MICROFONE = "microfone", SOBREPOR = "sobrepor", ACESSIBILIDADE = "acessibilidade",
            BATERIA = "bateria", INICIO_AUTOMATICO = "inicio_automatico", CEREBRO = "cerebro", SAFIRA = "safira",
            NOTIFICACOES = "notificacoes", ALARME_EXATO = "alarme_exato", TELA_CHEIA = "tela_cheia", LEITOR = "leitor", USO = "uso", DEPURACAO = "depuracao", TOKEN = "token",
            ARQUIVOS = "arquivos", DESBLOQUEIO = "desbloqueio", CODIGO = "codigo", QUEM = "quem";

    /** O que a tela leu do celular. Só sim/não (e o nome do provedor, que não é segredo). */
    public static final class Estado {
        public boolean ligado, microfone, sobrepor, acessibilidade, bateria, notificacoes, leitor, uso, arquivos;
        /** Xiaomi/Redmi/POCO: o HyperOS mata o app em segundo plano sem o "início automático". */
        public boolean xiaomi;
        /** null = o sistema não deixa conferir daqui. */
        public Boolean inicioAutomatico;
        /** "local", "complexas" ou "nuvem" (cartão Cérebro da conversa). */
        public String usoApi = "local";
        public String provedor = "";
        public boolean temUrl, temChave, semChavePorEscolha;
        /** O modelo do celular (llama-server do APK) baixado e ligado no cartão Modelo do celular; rótulo dele (ex.: "1.5B"). */
        public boolean modeloCelular;
        public String modeloCelularRotulo = "";
        public boolean gravouSafira;
        /** Quem responde: a Safira (true) ou o Jarvis original (false). O item SAFIRA é gravar o nome de chamada dela ou dele. */
        public boolean safira = true;
        public boolean pareado, conectadoAdb, shizuku;
        public boolean temToken;
        public boolean temPin, temVozDono, pinFalhou;
        public boolean codigoVoz;
        /** Lembretes e alarmes: tocar na hora exata e abrir a tela do alarme por cima do bloqueio. */
        public boolean alarmeExato = true, telaCheia = true;
    }

    public static final class Item {
        public final String id, titulo, detalhe, botao;
        public final Nivel nivel;
        /** true pronto, false falta, null não dá para conferir. */
        public final Boolean ok;

        Item(String id, Nivel nivel, String titulo, Boolean ok, String detalhe, String botao) {
            this.id = id; this.nivel = nivel; this.titulo = titulo; this.ok = ok; this.detalhe = detalhe; this.botao = botao;
        }

        public boolean falta() { return Boolean.FALSE.equals(ok); }

        public String marca() { return ok == null ? "?" : ok ? "✓" : "✗"; }
    }

    /** Todos os itens, na ordem em que vale a pena fazer: essenciais, recomendados e opcionais. */
    public static List<Item> itens(Estado e) {
        List<Item> l = new ArrayList<>();
        Nivel ess = Nivel.ESSENCIAL, rec = Nivel.RECOMENDADO, opc = Nivel.OPCIONAL;
        String ela = e.safira ? "ela" : "ele", Ela = e.safira ? "Ela" : "Ele", nome = e.safira ? "Safira" : "Jarvis";

        l.add(new Item(MICROFONE, ess, "Microfone", e.microfone,
                e.microfone ? "Liberado." : "Sem ele " + ela + " não te ouve.", "Liberar"));
        l.add(new Item(SOBREPOR, ess, "Mostrar sobre outros apps", e.sobrepor,
                e.sobrepor ? "A bolha aparece por cima dos apps." : "É o que deixa a bolha aparecer por cima dos apps.", "Abrir"));
        l.add(new Item(ACESSIBILIDADE, ess, "Acessibilidade do Jarvis", e.acessibilidade,
                e.acessibilidade ? Ela + " vê e toca na tela."
                        : "É o que deixa " + ela + " ver e tocar na tela. Se o Android disser \"configuração restrita\": ajustes do app, "
                        + "três pontos, \"Permitir configurações restritas\".", "Abrir"));
        l.add(new Item(BATERIA, ess, "Sem restrição de bateria", e.bateria,
                e.bateria ? "O Android não corta o Jarvis para poupar bateria." : "Sem isso o Android desliga o Jarvis em segundo plano.", "Abrir"));
        if (e.xiaomi) {
            String d = e.inicioAutomatico == null
                    ? "O HyperOS não deixa conferir daqui. Abra e veja se o Jarvis está ligado na lista."
                    : e.inicioAutomatico ? "Ligado: o HyperOS deixa o Jarvis voltar sozinho."
                    : "Sem isso o HyperOS mata o Jarvis e ele não volta depois de reiniciar.";
            l.add(new Item(INICIO_AUTOMATICO, ess, "Início automático (Xiaomi)", e.inicioAutomatico, d, "Abrir"));
        }
        l.add(new Item(LIGADO, ess, "Jarvis ligado", e.ligado,
                e.ligado ? "O serviço está rodando." : "O serviço está desligado.", "Ir"));
        l.add(new Item(SAFIRA, ess, "Gravar \"" + nome + "\"", e.gravouSafira,
                e.gravouSafira ? Ela + " reconhece a sua voz chamando."
                        : e.ligado ? "Sem a gravação " + ela + " não atende quando você chama."
                        : "Ligue o Jarvis e grave a sua voz dizendo \"" + nome + "\".", "Ir"));
        l.add(cerebro(e));

        l.add(new Item(NOTIFICACOES, rec, "Notificações do Jarvis", e.notificacoes,
                e.notificacoes ? "Liberadas." : "Precisa delas para os avisos, o \"toque para ligar\" depois de reiniciar e o código do desbloqueio por voz.", "Liberar"));
        l.add(new Item(ALARME_EXATO, rec, "Alarmes na hora exata", e.alarmeExato,
                e.alarmeExato ? "Lembretes e alarmes tocam na hora certa." : "Sem isso o Android pode atrasar os lembretes e alarmes alguns minutos.", "Abrir"));
        l.add(new Item(TELA_CHEIA, rec, "Alarme em tela cheia", e.telaCheia,
                e.telaCheia ? "O alarme aparece por cima da tela de bloqueio." : "Sem isso o alarme só aparece como notificação, sem abrir a tela.", "Abrir"));
        l.add(new Item(LEITOR, rec, "Acesso às notificações", e.leitor,
                e.leitor ? Ela + " lê WhatsApp, e-mail e mídia." : "Para " + ela + " ler e avisar das mensagens do WhatsApp e dos e-mails.", "Abrir"));
        l.add(new Item(USO, rec, "Acesso ao uso de apps", e.uso,
                e.uso ? Ela + " sabe qual app está aberto." : "Para " + ela + " saber qual app está aberto.", "Abrir"));
        String dep = e.pareado ? (e.conectadoAdb ? "Pareada e conectada." : "Pareada; conecta sozinha quando o Wi-Fi ligar.")
                : e.shizuku ? "Usando o Shizuku por enquanto. Pareie uma vez para não depender dele."
                : "Pareie uma vez: " + ela + " religa a acessibilidade e o serviço " + (e.safira ? "sozinha" : "sozinho") + " depois de reiniciar.";
        l.add(new Item(DEPURACAO, rec, "Depuração sem fio", e.pareado, dep, "Ir"));
        l.add(new Item(TOKEN, rec, "Token do GitHub", e.temToken,
                e.temToken ? "Guardado: " + ela + " confere as atualizações " + (e.safira ? "sozinha." : "sozinho.") : "Para " + ela + " achar e instalar as versões novas " + (e.safira ? "sozinha." : "sozinho."), "Ir"));

        l.add(new Item(ARQUIVOS, opc, "Acesso aos arquivos", e.arquivos,
                e.arquivos ? Ela + " entende os áudios e as fotos do WhatsApp." : "Só para " + ela + " entender os áudios e as fotos do WhatsApp.", "Abrir"));
        boolean desb = e.temPin && e.temVozDono && !e.pinFalhou;
        String dd = desb ? "Ligado." : e.pinFalhou ? "O PIN guardado não abriu: guarde de novo."
                : !e.temPin && !e.temVozDono ? "Falta guardar o PIN e cadastrar a voz."
                : !e.temPin ? "Falta guardar o PIN." : "Falta cadastrar a voz.";
        l.add(new Item(DESBLOQUEIO, opc, "Desbloqueio por voz", desb, dd, "Ir"));
        l.add(new Item(CODIGO, opc, "Código de voz", e.codigoVoz,
                e.codigoVoz ? "Cadastrado." : "Para confirmar mensagens falando, sem tocar.", "Ir"));
        l.add(new Item(QUEM, opc, "Quem responde: " + nome, true,
                e.safira ? "A Safira, com a personalidade dela. Para o Jarvis original, troque no cartão Personalidade."
                        : "O Jarvis original, sem a personalidade da Safira. Dá para trocar no cartão Personalidade.", "Ver"));
        return l;
    }

    private static Item cerebro(Estado e) {
        String nome = e.provedor == null || e.provedor.trim().isEmpty() ? "o provedor" : e.provedor.trim();
        boolean api = !"local".equals(e.usoApi);
        boolean apiPronta = e.temUrl && (e.temChave || e.semChavePorEscolha);
        String celular = "o modelo do celular" + (e.modeloCelularRotulo == null || e.modeloCelularRotulo.trim().isEmpty() ? "" : " " + e.modeloCelularRotulo.trim());
        // o modelo do celular vem no APK desde o PR 47: ele sozinho já é um cérebro (sem internet), e a API fica de reserva
        boolean ok = api ? apiPronta || e.modeloCelular : e.modeloCelular || apiPronta;
        String d;
        if (!api) {
            if (e.modeloCelular) d = "Usando " + celular + " (funciona sem internet)" + (apiPronta ? "; " + nome + " fica de reserva." : ".");
            else if (apiPronta) d = "O modelo do celular não está baixado ou ligado: até lá, " + nome + " responde.";
            else d = "Baixe e ligue o modelo do celular no cartão Modelo do celular, ou escolha usar a API.";
        } else if (apiPronta) {
            d = "Usando " + nome + ("complexas".equals(e.usoApi) ? " nas perguntas difíceis." : " em todas as perguntas.");
        } else {
            String falta = !e.temUrl ? "Falta o endereço (URL) do provedor" : "Falta colar a chave da API de " + nome;
            d = e.modeloCelular ? falta + "; até lá, " + celular + " responde." : falta + ".";
        }
        return new Item(CEREBRO, Nivel.ESSENCIAL, "Cérebro da conversa", ok, d, "Ir");
    }

    public static int faltando(List<Item> l, Nivel n) {
        int k = 0;
        for (Item i : l) if (i.nivel == n && i.falta()) k++;
        return k;
    }

    public static int total(List<Item> l, Nivel n) {
        int k = 0;
        for (Item i : l) if (i.nivel == n) k++;
        return k;
    }

    /** Uma linha para o topo do guia. */
    public static String resumo(List<Item> l) {
        int fe = faltando(l, Nivel.ESSENCIAL), fr = faltando(l, Nivel.RECOMENDADO);
        if (fe > 0) return fe == 1 ? "Falta 1 coisa essencial." : "Faltam " + fe + " coisas essenciais.";
        if (fr > 0) return "O essencial está pronto. " + (fr == 1 ? "Falta 1 recomendada." : "Faltam " + fr + " recomendadas.");
        return "Tudo pronto.";
    }

    /** O próximo item a fazer (o primeiro que falta), ou null. */
    public static Item proximo(List<Item> l) {
        for (Item i : l) if (i.falta()) return i;
        return null;
    }

    /** Uma "impressão digital" do estado: a tela só refaz a lista quando ela muda. */
    public static String assinatura(List<Item> l) {
        StringBuilder b = new StringBuilder();
        for (Item i : l) b.append(i.id).append(i.marca()).append(i.detalhe).append('|');
        return b.toString();
    }
}
