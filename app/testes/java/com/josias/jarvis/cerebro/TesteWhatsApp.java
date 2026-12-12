package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Teste fora do celular do WhatsApp: pedidos por voz, achar a conversa, responder (notificação e tela) sempre com
 *  confirmação, áudio/foto achados pela hora e pela duração, e o resumo do que importa.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteWhatsApp {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String rota(String frase) {
        Router.Rota r = Router.classificar(frase);
        return r.nome + (r.parametros.isEmpty() ? "" : " " + new java.util.TreeMap<>(r.parametros));
    }

    static JSONObject msg(String conversa, boolean grupo, String remetente, String texto, long quando) throws Exception {
        return new JSONObject().put("fonte", "whatsapp").put("app", "com.whatsapp").put("app_nome", "WhatsApp").put("key", "k|" + conversa)
                .put("conversa", conversa).put("grupo", grupo).put("remetente", remetente).put("texto", texto).put("quando", quando);
    }

    /** Ogg mínimo: só a última página importa para a duração (granule / 48000). */
    static void oggFalso(File f, double segundos, long mtime) throws Exception {
        f.getParentFile().mkdirs();
        byte[] b = new byte[200];
        byte[] pag = {'O', 'g', 'g', 'S', 0, 4};
        System.arraycopy(pag, 0, b, 120, pag.length);
        long g = Math.round(segundos * 48000);
        for (int k = 0; k < 8; k++) b[126 + k] = (byte) (g >>> (8 * k));
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
        f.setLastModified(mtime);
    }

    /** Canal falso de resposta pela notificação. */
    static final class CanalFalso implements Notificacoes.Resposta {
        List<String> enviados = new ArrayList<>();
        java.util.Set<String> naBarra = new java.util.HashSet<>();
        public boolean pode(String pacote, String conversa) { return naBarra.contains(conversa); }
        public String enviar(String pacote, String conversa, String texto) { enviados.add(conversa + ": " + texto); return "Pronto, mandei para " + conversa + " no WhatsApp."; }
    }

    /** WhatsApp de mentira na tela: lista com a busca, resultado da busca, conversa com campo e botão Enviar. */
    static final class ZapFalso implements Controle {
        String estado = "lista";
        String busca = "", campo = "";
        List<String> feito = new ArrayList<>();
        public boolean disponivel() { return true; }
        public List<Controle.Elemento> lerTela() {
            List<Controle.Elemento> l = new ArrayList<>();
            switch (estado) {
                case "lista":
                    l.add(new Controle.Elemento("Pergunte à Meta AI ou pesquise", 540, 300, "text"));
                    l.add(new Controle.Elemento("Família", 300, 600, "text"));
                    break;
                case "busca":
                    l.add(new Controle.Elemento(busca.isEmpty() ? "Pesquisar..." : busca, 540, 300, "text"));
                    if (busca.equalsIgnoreCase("Carla Souza")) l.add(new Controle.Elemento("Carla Souza", 300, 600, "text"));
                    break;
                case "conversa":
                    l.add(new Controle.Elemento("Carla Souza", 300, 150, "text"));
                    l.add(new Controle.Elemento("oi, tudo certo pra amanhã?", 400, 1200, "text"));
                    l.add(new Controle.Elemento(campo.isEmpty() ? "Mensagem" : campo, 400, 2250, "text"));
                    if (!campo.isEmpty()) l.add(new Controle.Elemento("Enviar", 1000, 2250, "content-desc"));
                    break;
                default:
            }
            return l;
        }
        public String foco() { return "com.whatsapp/com.whatsapp.HomeActivity"; }
        public boolean tocar(int x, int y) {
            feito.add("tocar " + x + "," + y + " em " + estado);
            if (estado.equals("lista") && y == 300) estado = "busca";
            else if (estado.equals("busca") && y == 600) estado = "conversa";
            else if (estado.equals("conversa") && x == 1000) { feito.add("ENVIADO " + campo); campo = ""; }
            return true;
        }
        public boolean deslizar(int x1, int y1, int x2, int y2, int ms) { return true; }
        public boolean voltar() { feito.add("voltar"); estado = "lista"; return true; }
        public boolean home() { return true; }
        public boolean digitar(String texto) {
            feito.add("digitar " + texto);
            if (estado.equals("busca")) busca += texto; else if (estado.equals("conversa")) campo += texto; else return false;
            return true;
        }
        public boolean abrir(String pacote) { feito.add("abrir " + pacote); return true; }
        public boolean abrirPainelWifi() { return true; }
        public int alternarSwitch(String contem, boolean ligar) { return -1; }
        public int largura() { return 1080; }
        public int altura() { return 2400; }
    }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("zap").toFile();
        Caixa.dirTeste = new File(dir, "coletas");
        MidiaWhatsApp.raizTeste = new File(dir, "sdcard");
        MidiaWhatsApp.reiniciar();
        final Map<String, String> guarda = new HashMap<>();
        CodigoVoz.usar(new CodigoVoz.Guarda() {
            public String ler(String k) { return guarda.get(k); }
            public void gravar(String k, String v) { if (v == null) guarda.remove(k); else guarda.put(k, v); }
        });

        long agora = System.currentTimeMillis();
        long t0 = agora - 30 * 60_000L;
        Caixa.registrar(msg("João Pereira", false, "João Pereira", "Vai dar pra vir amanhã às 8?", t0));
        Caixa.registrar(msg("João Pedro", false, "João Pedro", "Fechado então", t0 + 1000));
        Caixa.registrar(msg("Família", true, "Mãe", "🎤 Mensagem de voz (0:12)", t0 + 60_000));
        Caixa.registrar(msg("Família", true, "Tia Rosa", "📷 olha o orçamento", t0 + 120_000));
        Caixa.registrar(msg("Carla Souza", false, "Carla Souza", "Bom dia!", t0 + 180_000));

        System.out.println("== pedidos por voz");
        confere(rota("responde o João Pereira que eu chego às 8").equals("acao:whatsapp {alvo=joao pereira, op=responder, texto=Eu chego às 8}"),
                "responder com texto: " + rota("responde o João Pereira que eu chego às 8"));
        confere(rota("manda uma mensagem pro João Pereira no WhatsApp dizendo que já estou saindo").equals(
                "acao:whatsapp {alvo=joao pereira, op=responder, texto=Já estou saindo}"), "mandar mensagem: " + rota("manda uma mensagem pro João Pereira no WhatsApp dizendo que já estou saindo"));
        confere(rota("manda um zap pra Carla: chego em 10 minutos").equals("acao:whatsapp {alvo=carla, op=responder, texto=Chego em 10 minutos}"),
                "zap com dois pontos: " + rota("manda um zap pra Carla: chego em 10 minutos"));
        confere(rota("responde o grupo da família que eu levo o bolo").equals("acao:whatsapp {alvo=grupo da familia, op=responder, texto=Eu levo o bolo}"),
                "grupo: " + rota("responde o grupo da família que eu levo o bolo"));
        confere(rota("responde a Carla").equals("acao:whatsapp {alvo=carla, op=responder}"), "sem texto (rascunho): " + rota("responde a Carla"));
        confere(rota("responde").equals("acao:whatsapp {alvo=, op=responder}"), "só responde: a última conversa");
        confere(rota("lê a conversa do João Pereira").equals("acao:whatsapp {alvo=joao pereira, op=conversa}"), "ler conversa: " + rota("lê a conversa do João Pereira"));
        confere(rota("o que a Carla mandou").equals("acao:whatsapp {alvo=carla, op=conversa}"), "o que X mandou (conhecida): " + rota("o que a Carla mandou"));
        confere(rota("o que ele falou no áudio").startsWith("acao:whatsapp"), "o que ele falou no áudio");
        confere(!rota("o que o presidente disse").startsWith("acao:whatsapp"), "o que o presidente disse vai para a conversa: " + rota("o que o presidente disse"));
        confere(!rota("o que você disse").startsWith("acao:whatsapp"), "o que você disse vai para a conversa");
        confere(!rota("manda um e-mail pro chefe dizendo que atraso").startsWith("acao:whatsapp"), "e-mail não é WhatsApp");
        confere(!rota("manda o relatório").startsWith("acao:whatsapp"), "manda sem falar de mensagem não é WhatsApp");
        confere(rota("cria uma tarefa de responder o João").equals("acao:tarefa"), "tarefa continua tarefa: " + rota("cria uma tarefa de responder o João"));
        confere(rota("toca em Enviar").startsWith("acao:tela"), "toca em Enviar continua tela");
        confere(rota("o que chegou no WhatsApp").equals("acao:tarefa"), "resumo do WhatsApp continua na caixa");
        confere(rota("escreve aqui oi tudo bem").startsWith("acao:tela"), "escreve aqui continua digitar");

        System.out.println("== achar a conversa");
        WhatsApp.Alvo al = WhatsApp.resolver("joao");
        confere(al.nome == null && al.duvida.size() == 2, "dois Joões: pergunta qual " + al.duvida);
        confere("João Pereira".equals(WhatsApp.resolver("joao pereira").nome), "nome inteiro resolve");
        confere("Família".equals(WhatsApp.resolver("grupo da familia").nome), "grupo da família");
        confere("Carla Souza".equals(WhatsApp.resolver("").nome), "vazio = última que mandou");
        TesteTela.AmbFalso amb = new TesteTela.AmbFalso();
        ZapFalso zap = new ZapFalso();
        Cerebro cer = new Cerebro(amb, zap);
        String r = cer.processar("responde o João que eu chego às 8");
        confere(r.startsWith("Achei mais de uma conversa") && Confirmacao.pendente(System.currentTimeMillis()) == null, "ambíguo: pergunta e não pede envio: " + r);

        System.out.println("== responder pela notificação");
        CanalFalso canal = new CanalFalso();
        canal.naBarra.add("João Pereira");
        Notificacoes.definirResposta(canal);
        r = cer.processar("responde o João Pereira que eu chego às 8");
        confere(r.startsWith("Vou mandar para João Pereira: Eu chego às 8") && canal.enviados.isEmpty(), "pede confirmação antes: " + r);
        confere(amb.cartao != null && amb.cartao.porCodigo && amb.cartao.descricao.contains("Eu chego às 8"), "cartão mostra o texto e aceita código");
        r = cer.processar("sim");
        confere(r.equals(Cerebro.SO_NO_CARTAO) && canal.enviados.isEmpty(), "\"sim\" por voz não envia");
        r = cer.confirmarPeloCartao(amb.cartao.id);
        confere(canal.enviados.equals(Arrays.asList("João Pereira: Eu chego às 8")), "Confirmar envia o texto exato: " + r);
        CodigoVoz.definir("Abacaxi Azul");
        cer.processar("manda mensagem pro João Pereira: tô saindo");
        r = cer.processar("código abacaxi azul");
        confere(canal.enviados.size() == 2 && canal.enviados.get(1).equals("João Pereira: Tô saindo"), "código de voz também envia: " + r);
        cer.processar("responde o João Pereira que não vou");
        r = cer.processar("cancela");
        confere(canal.enviados.size() == 2 && r.startsWith("Cancelado"), "cancela não envia");

        System.out.println("== rascunho pela API");
        Conversa.apiTeste = ms -> ms.get(0).optString("content").contains("respostas de WhatsApp") ? "\"Vou sim, chego às 8!\"" : null;
        r = cer.processar("responde o João Pereira");
        confere(r.startsWith("Sugiro mandar para João Pereira: Vou sim, chego às 8!"), "rascunho falado antes: " + r);
        cer.confirmarPeloCartao(amb.cartao.id);
        confere(canal.enviados.get(2).equals("João Pereira: Vou sim, chego às 8!"), "rascunho só sai no Confirmar");
        String prompt[] = {""};
        Conversa.apiTeste = ms -> { prompt[0] = ms.get(1).optString("content"); return null; };
        r = cer.processar("responde o João Pereira");
        confere(r.startsWith("Não consegui escrever") && prompt[0].contains("Vai dar pra vir amanhã às 8?"), "API falhou: pede o texto: " + r);

        System.out.println("== responder pela tela (sem notificação na barra)");
        Conversa.apiTeste = null;
        r = cer.processar("manda mensagem pra Carla Souza: chego em 10 minutos");
        confere(r.startsWith("Escrevi para Carla Souza: Chego em 10 minutos") && !zap.feito.toString().contains("ENVIADO"), "abriu, digitou e esperou: " + r + " " + zap.feito);
        confere(zap.feito.contains("digitar Carla Souza") && zap.feito.contains("digitar Chego em 10 minutos"), "buscou e digitou");
        r = cer.processar("toca em Família");
        confere(r.equals(Ponte.ESPERANDO_CARTAO), "com cartão aberto, não mexe na tela");
        r = cer.confirmarPeloCartao(amb.cartao.id);
        confere(zap.feito.contains("ENVIADO Chego em 10 minutos") && r.startsWith("Pronto, mandei para Carla Souza"), "Confirmar toca em Enviar: " + r);
        zap.estado = "lista";
        r = cer.processar("manda mensagem pro Desconhecido: oi");
        confere(r.startsWith("Não achei Desconhecido na busca") && Confirmacao.pendente(System.currentTimeMillis()) == null, "conversa não achada: para sem enviar: " + r);
        amb.bloqueado = true;
        r = cer.processar("manda mensagem pra Carla Souza: oi");
        confere(r.contains("bloqueado") && Confirmacao.pendente(System.currentTimeMillis()) == null, "celular bloqueado: nada pela tela");
        amb.bloqueado = false;

        System.out.println("== áudios e fotos");
        File vozes = new File(MidiaWhatsApp.raizTeste, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202650");
        File certo = new File(vozes, "PTT-20261212-WA0003.opus");
        oggFalso(new File(vozes, "PTT-20261212-WA0002.opus"), 31, t0 + 62_000);  // mesma hora, outra duração
        oggFalso(certo, 12.2, t0 + 70_000);
        File fotos = new File(MidiaWhatsApp.raizTeste, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images");
        File foto = new File(fotos, "IMG-20261212-WA0005.jpg");
        oggFalso(foto, 0, t0 + 125_000);
        oggFalso(new File(fotos, "Sent/IMG-20261212-WA0006.jpg"), 0, t0 + 121_000);  // mandada pelo Jorge: fora
        confere(Math.abs(MidiaWhatsApp.duracaoOgg(certo) - 12.2) < 0.01, "duração do Ogg pela última página");
        confere(MidiaWhatsApp.duracaoDita("🎤 Mensagem de voz (1:05)") == 65, "duração dita na notificação");
        confere(MidiaWhatsApp.legenda("📷 olha o orçamento").equals("olha o orçamento") && MidiaWhatsApp.legenda("📷 Foto").isEmpty(), "legenda da foto");
        List<String> entendidos = new ArrayList<>();
        MidiaWhatsApp.ia = new MidiaWhatsApp.Ia() {
            public String transcrever(File f) { entendidos.add(f.getName()); return "Filho, o almoço de domingo é às 13h na casa da vó."; }
            public String descrever(File f, String legenda) { entendidos.add(f.getName() + "|" + legenda); return "Orçamento da reforma: total de R$ 4.300."; }
        };
        List<JSONObject> zapTodos = Caixa.ler("whatsapp", 100);
        int faltam = MidiaWhatsApp.entenderPendentes(zapTodos, 10_000);
        confere(faltam == 0 && entendidos.equals(Arrays.asList("IMG-20261212-WA0005.jpg|olha o orçamento", "PTT-20261212-WA0003.opus")),
                "acha o áudio pela duração e a foto fora de Sent: " + entendidos);
        JSONObject audio = null;
        for (JSONObject i : zapTodos) if (i.optString("texto").contains("Mensagem de voz")) audio = i;
        confere(Caixa.textoDe(audio).startsWith("[áudio] Filho, o almoço"), "texto do áudio na caixa: " + Caixa.textoDe(audio));
        MidiaWhatsApp.entenderPendentes(zapTodos, 10_000);
        confere(entendidos.size() == 2, "não manda o mesmo arquivo duas vezes");
        MidiaWhatsApp.reiniciar();
        confere(MidiaWhatsApp.anotacao(audio.optString("id")) != null, "anotação fica salva no arquivo");

        System.out.println("== o que importa");
        String[] enviado = {""};
        Conversa.apiTeste = ms -> { enviado[0] = ms.get(1).optString("content"); return "Sua mãe mandou áudio: almoço domingo às 13h na vó. A tia Rosa mandou o orçamento da reforma, R$ 4.300."; };
        r = Caixa.resumo("grupos", agora);
        confere(r.startsWith("Sua mãe mandou áudio") && enviado[0].contains("[áudio] Filho, o almoço") && enviado[0].contains("[foto] Orçamento da reforma"),
                "resumo dos grupos pela API, com áudio e foto: " + r);
        confere(!enviado[0].contains("João Pedro"), "grupos: só mensagens de grupo");
        Conversa.apiTeste = null;
        r = Caixa.resumo("whatsapp", agora);
        confere(r.contains("Carla Souza: Bom dia") && r.contains("[foto] Orçamento da reforma"), "sem API: resumo por regras, com a foto entendida: " + r);
        Caixa.registrar(msg("Família", true, "Mãe", "🎤 Mensagem de voz (0:12)", agora + 500));
        r = Caixa.resumo("grupos", agora + 2000);
        confere(r.contains("Mensagem de voz"), "sem API e sem arquivo: fala que é áudio: " + r);

        System.out.println("== ler a conversa");
        r = cer.processar("lê a conversa da família");
        confere(r.startsWith("Família:") && r.contains("Mãe: [áudio] Filho, o almoço") && r.contains("Tia Rosa: [foto] Orçamento"), "conversa com áudio e foto: " + r);
        Notificacoes.definirResposta(null);
        MidiaWhatsApp.ia = null;

        System.out.println(falhas == 0 ? "TUDO OK (whatsapp)" : falhas + " FALHA(S) (whatsapp)");
        if (falhas > 0) System.exit(1);
    }
}
