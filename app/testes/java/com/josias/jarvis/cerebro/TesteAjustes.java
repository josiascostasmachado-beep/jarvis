package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Teste fora do celular dos botões da aba de configurações rápidas por pedido direto ({@link Ajustes}, pedido do Jorge
 *  27/12): o que ela entende, o que é conversa, e a ordem API → shell → botão da aba (brilho e volume nunca pela aba).
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteAjustes {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String itens(String fala) {
        List<Ajustes.Item> l = Ajustes.ler(fala);
        if (l == null) return null;
        StringBuilder b = new StringBuilder();
        for (Ajustes.Item i : l) b.append(b.length() == 0 ? "" : ";").append(i.alvo).append(':').append(i.op)
                .append(i.op.equals("valor") || i.op.equals("mais") || i.op.equals("menos") ? ":" + i.valor : "")
                .append(i.extra.isEmpty() || i.extra.equals("luz") ? "" : ":" + i.extra);
        return b.toString();
    }

    /** Celular falso: estados num mapa, o que o shell recebeu, se a API e a aba funcionam. */
    static final class Falso implements Ajustes.Sistema {
        final Map<String, Boolean> estado = new HashMap<>();
        final List<String> shell = new ArrayList<>();
        final List<String> blocos = new ArrayList<>();
        boolean temShell = true, apiFunciona = true, abaFunciona = true, shellMuda = true;
        int[] vol = {5, 15}; int[] bri = {500, 2047}; String toque = "normal"; boolean toquePrecisaAcesso, temAcesso;
        @Override public Boolean ligado(String a) { return estado.get(a); }
        @Override public boolean api(String a, boolean l) {
            if (!apiFunciona || !(a.equals("lanterna") || a.equals("rotacao") || a.equals("brilho_auto") || a.equals("nao_perturbe"))) return false;
            estado.put(a, l); return true;
        }
        @Override public String shell(String c) {
            if (!temShell) return null;
            shell.add(c);
            if (c.startsWith("cmd notification allow_dnd")) temAcesso = true;
            if (shellMuda) for (Map.Entry<String, Ajustes.Alvo> e : Ajustes.ALVOS.entrySet()) {
                for (String x : e.getValue().ligar) if (x.equals(c)) estado.put(e.getKey(), true);
                for (String x : e.getValue().desligar) if (x.equals(c)) estado.put(e.getKey(), false);
            }
            if (c.startsWith("cmd media_session volume")) vol[0] = Integer.parseInt(c.replaceAll(".* ", ""));
            return "";
        }
        @Override public int bloco(String[] nomes, boolean l) {
            blocos.add(nomes[0] + "=" + l);
            if (!abaFunciona) return -1;
            String id = null;
            for (Map.Entry<String, Ajustes.Alvo> e : Ajustes.ALVOS.entrySet()) if (e.getValue().bloco.length > 0 && e.getValue().bloco[0].equals(nomes[0])) id = e.getKey();
            if (nomes[0].equals("Silencioso")) { toque = l ? "silencioso" : "normal"; return 1; }
            if (nomes[0].equals("Vibrar")) { toque = l ? "vibrar" : "normal"; return 1; }
            if (id == null) return -1;
            if (Boolean.valueOf(l).equals(estado.get(id))) return 0;
            estado.put(id, l); return 1;
        }
        @Override public int[] volume(String f) { return vol.clone(); }
        @Override public boolean volume(String f, int i) { if (!apiFunciona) return false; vol[0] = i; return true; }
        @Override public int[] brilho() { return bri.clone(); }
        @Override public boolean brilho(int v) { if (!apiFunciona) return false; bri[0] = v; return true; }
        @Override public String modoToque() { return toque; }
        @Override public boolean modoToque(String m) { if (toquePrecisaAcesso && !temAcesso) return false; toque = m; return true; }
        @Override public void esperar(long ms) { }
    }

    public static void main(String[] a) {
        // ---- o que ela entende
        String[][] casos = {
                {"desliga o bluetooth", "bluetooth:desligar"},
                {"Safira, liga o Bluetooth por favor", "bluetooth:ligar"},
                {"pode ativar os dados móveis?", "dados:ligar"},
                {"desativa o 4G", "dados:desligar"},
                {"liga o modo avião", "aviao:ligar"},
                {"tira o modo avião", "aviao:desligar"},
                {"coloca no modo avião", "aviao:ligar"},
                {"modo avião", "aviao:ligar"},
                {"liga a lanterna", "lanterna:ligar"},
                {"acende a luz", "lanterna:ligar"},
                {"apaga a luz", "lanterna:desligar"},
                {"desliga a lanterna", "lanterna:desligar"},
                {"aumenta o brilho", "brilho:mais:20"},
                {"diminui um pouco o brilho", "brilho:menos:10"},
                {"abaixa a luz", "brilho:menos:20"},
                {"brilho no máximo", "brilho:valor:100"},
                {"coloca o brilho em 50%", "brilho:valor:50"},
                {"deixa a luz da tela na metade", "brilho:valor:50"},
                {"liga o brilho automático", "brilho_auto:ligar"},
                {"desativa o brilho automático", "brilho_auto:desligar"},
                {"aumenta o volume", "volume:mais:20:musica"},
                {"abaixa o som", "volume:menos:20:musica"},
                {"volume no 50", "volume:valor:50:musica"},
                {"coloca o volume do toque no máximo", "volume:valor:100:toque"},
                {"abaixa o volume do alarme", "volume:menos:20:alarme"},
                {"muta o som", "volume:valor:0:musica"},
                {"aumenta o volume pra 80", "volume:valor:80:musica"},
                {"coloca no silencioso", "toque:modo:silencioso"},
                {"deixa no vibrar", "toque:modo:vibrar"},
                {"silencia o celular", "toque:modo:silencioso"},
                {"tira do silencioso", "toque:modo:normal"},
                {"desliga o modo silencioso", "toque:modo:normal"},
                {"modo silencioso", "toque:modo:silencioso"},
                {"ativa o não perturbe", "nao_perturbe:ligar"},
                {"desliga o não perturbe", "nao_perturbe:desligar"},
                {"liga a economia de bateria", "economia:ligar"},
                {"ativa o modo economia", "economia:ligar"},
                {"desliga a economia de energia", "economia:desligar"},
                {"liga o GPS", "localizacao:ligar"},
                {"desativa a localização", "localizacao:desligar"},
                {"liga a rotação automática", "rotacao:ligar"},
                {"desliga a rotação da tela", "rotacao:desligar"},
                {"ativa o modo escuro", "escuro:ligar"},
                {"liga o roteador", "hotspot:ligar"},
                {"desliga o ponto de acesso", "hotspot:desligar"},
                {"liga o NFC", "nfc:ligar"},
                {"desliga o wifi e o bluetooth", "wifi:desligar;bluetooth:desligar"},
                {"liga o bluetooth e desliga o wi-fi", "bluetooth:ligar;wifi:desligar"},
                {"liga o bluetooth que eu vou conectar o fone", "bluetooth:ligar"},
                {"quero que você desligue os dados móveis", "dados:desligar"},
        };
        for (String[] c : casos) {
            String r = itens(c[0]);
            confere(c[1].equals(r), "\"" + c[0] + "\" -> " + r);
        }

        // ---- conversa ou outro pedido: não mexe em nada
        String[] nao = {
                "o bluetooth do meu carro não funciona", "não desliga o bluetooth", "liga pra minha mãe", "o som tá mais alto que antes",
                "o celular tá no silencioso?", "liga a luz da sala", "toca uma música", "liga o som", "desliga o som", "abre o spotify",
                "eu desliguei o wifi ontem", "a lanterna do vizinho é forte", "volume", "liga o bluetooth e abre o spotify",
                "vai dar ruim no meu gps", "coloca o bluetooth", "tira uma foto", "apaga a mensagem", "aumenta", "me lembra de ligar o bluetooth às 8",
        };
        for (String t : nao) confere(itens(t) == null, "não é ajuste: \"" + t + "\" -> " + itens(t));

        // ---- rotas: o roteador manda para o ajuste (e o Wi-Fi sozinho continua na rota de sempre)
        confere(Router.classificar("desliga o bluetooth").nome.equals("acao:ajuste"), "rota do ajuste");
        confere(Router.classificar("liga o wifi").nome.equals("acao:toggle_wifi"), "Wi-Fi sozinho: rota de sempre");
        confere(Router.classificar("me lembra de ligar o bluetooth às 8").nome.equals("acao:lembrete"), "lembrete continua lembrete");
        confere(Router.classificar("silencia os avisos por 1 hora").nome.equals("acao:avisos"), "avisos continuam avisos");
        confere(Router.classificar("abre a configuração e liga o Bluetooth").nome.equals("acao:agente"), "abrir e fazer continua com o agente");
        confere(Ajustes.precisaDesbloqueio(Router.classificar("liga o modo avião")), "bloqueado: avião passa pelo desbloqueio");
        confere(!Ajustes.precisaDesbloqueio(Router.classificar("liga a lanterna")) && !Ajustes.precisaDesbloqueio(Router.classificar("aumenta o volume")),
                "bloqueado: lanterna e volume vão direto");

        // ---- execução: shell primeiro, confirma pelo estado
        Falso f = new Falso();
        f.estado.put("bluetooth", true);
        String r = Ajustes.executar(Ajustes.ler("desliga o bluetooth"), f, l -> "wifi");
        confere(r.equals("Pronto, Bluetooth desligado (confirmado).") && f.shell.get(0).equals("cmd bluetooth_manager disable") && f.blocos.isEmpty(),
                "Bluetooth pelo shell, sem abrir a aba: " + r + " " + f.shell);
        r = Ajustes.executar(Ajustes.ler("desliga o bluetooth"), f, l -> "wifi");
        confere(r.equals("Pronto, o Bluetooth já estava desligado.") && f.shell.size() == 1, "já estava: não manda de novo: " + r);

        // sem shell: o botão da aba
        f = new Falso(); f.temShell = false; f.estado.put("dados", false);
        r = Ajustes.executar(Ajustes.ler("liga os dados móveis"), f, l -> "wifi");
        confere(r.equals("Pronto, Dados móveis ligado (confirmado).") && f.blocos.equals(java.util.Arrays.asList("Dados móveis=true")), "sem shell, vai pela aba: " + r);
        // sem shell e sem aba: diz o que falta
        f = new Falso(); f.temShell = false; f.abaFunciona = false; f.estado.put("economia", false);
        r = Ajustes.executar(Ajustes.ler("liga a economia de bateria"), f, l -> "wifi");
        confere(r.startsWith("Não consegui ligar a Economia de bateria") && r.contains("depuração sem fio"), "sem shell nem aba: " + r);
        // shell aceita mas o Android não muda: tenta a aba
        f = new Falso(); f.shellMuda = false; f.estado.put("localizacao", true);
        r = Ajustes.executar(Ajustes.ler("desliga a localização"), f, l -> "wifi");
        confere(r.equals("Pronto, Localização desligada (confirmado).") && f.blocos.size() == 1, "comando não pegou: aba de reserva: " + r);

        // lanterna pela API; "luz" vira lanterna e ela diz qual
        f = new Falso(); f.estado.put("lanterna", false);
        r = Ajustes.executar(Ajustes.ler("acende a luz"), f, l -> "wifi");
        confere(r.equals("Pronto, Lanterna ligada (confirmado).") && f.shell.isEmpty() && f.blocos.isEmpty(), "lanterna pela API: " + r);

        // não perturbe: sem acesso ao não perturbe, o shell dá o acesso e manda
        f = new Falso(); f.apiFunciona = false; f.estado.put("nao_perturbe", false);
        r = Ajustes.executar(Ajustes.ler("ativa o não perturbe"), f, l -> "wifi");
        confere(r.contains("Não perturbe ligado (confirmado)") && f.shell.contains("cmd notification set_dnd on"), "não perturbe pelo shell: " + r);

        // volume: API, nunca pela aba
        f = new Falso();
        r = Ajustes.executar(Ajustes.ler("volume no 60"), f, l -> "wifi");
        confere(r.equals("Pronto, volume em 60% (confirmado).") && f.vol[0] == 9 && f.blocos.isEmpty(), "volume em 60% = 9 de 15: " + r);
        r = Ajustes.executar(Ajustes.ler("aumenta o volume"), f, l -> "wifi");
        confere(f.vol[0] == 12 && f.blocos.isEmpty(), "aumenta 20% (3 de 15): " + f.vol[0] + " " + r);
        r = Ajustes.executar(Ajustes.ler("volume no máximo"), f, l -> "wifi");
        confere(f.vol[0] == 15 && r.contains("100%"), "máximo: " + r);
        f = new Falso(); f.apiFunciona = false;
        r = Ajustes.executar(Ajustes.ler("volume no 0"), f, l -> "wifi");
        confere(f.shell.contains("cmd media_session volume --stream 3 --set 0") && f.blocos.isEmpty(), "volume: reserva pelo shell, sem aba: " + f.shell);

        // brilho: API (escala do Xiaomi), desliga o automático, nunca pela aba
        f = new Falso(); f.estado.put("brilho_auto", true);
        r = Ajustes.executar(Ajustes.ler("brilho no máximo"), f, l -> "wifi");
        confere(f.bri[0] == 2047 && Boolean.FALSE.equals(f.estado.get("brilho_auto")) && f.blocos.isEmpty() && r.equals("Pronto, brilho em 100%."),
                "brilho no máximo com automático desligado: " + f.bri[0] + " " + r);
        r = Ajustes.executar(Ajustes.ler("brilho em 50%"), f, l -> "wifi");
        confere(f.bri[0] > 300 && f.bri[0] < 600 && r.equals("Pronto, brilho em 50%."), "50% na curva da barra (~22% do valor): " + f.bri[0]);
        f = new Falso(); f.apiFunciona = false;
        r = Ajustes.executar(Ajustes.ler("diminui o brilho"), f, l -> "wifi");
        confere(f.shell.stream().anyMatch(x -> x.startsWith("settings put system screen_brightness ")) && f.blocos.isEmpty(), "brilho: reserva pelo shell: " + f.shell);
        confere(Ajustes.pctDoBrilho(Ajustes.brilhoDoPct(37, 2047), 2047) == 37, "curva do brilho vai e volta");

        // silencioso: sem acesso ao não perturbe, o shell dá e ela tenta de novo
        f = new Falso(); f.toquePrecisaAcesso = true;
        r = Ajustes.executar(Ajustes.ler("coloca no silencioso"), f, l -> "wifi");
        confere(r.equals("Pronto, celular no silencioso (confirmado).") && f.shell.get(0).startsWith("cmd notification allow_dnd") && f.blocos.isEmpty(), "silencioso: " + r);
        f = new Falso(); f.toquePrecisaAcesso = true; f.temShell = false;
        r = Ajustes.executar(Ajustes.ler("deixa no vibrar"), f, l -> "wifi");
        confere(r.equals("Pronto, celular no vibrar (confirmado).") && f.blocos.equals(java.util.Arrays.asList("Vibrar=true")), "vibrar pela aba sem shell: " + r);

        // vários de uma vez, com o Wi-Fi pelo caminho de sempre
        f = new Falso(); f.estado.put("bluetooth", true);
        r = Ajustes.executar(Ajustes.ler("desliga o wifi e o bluetooth"), f, l -> l ? "Wifi ligado (confirmado)." : "Wifi desligado (confirmado).");
        confere(r.equals("Wifi desligado (confirmado). Bluetooth desligado (confirmado)."), "dois de uma vez: " + r);

        // pelo cérebro: sem IA, e a bolha mostra executado
        TesteAgente.Amb amb = new TesteAgente.Amb();
        Cerebro cb = new Cerebro(amb, new TesteAgente.Celular(), null, new TesteAgente.Roteiro());
        Falso cel = new Falso(); cel.estado.put("lanterna", false);
        cb.usarSistemaAjustes(cel);
        r = cb.processar("Safira, liga a lanterna");
        confere(r.equals("Pronto, Lanterna ligada (confirmado).") && Boolean.TRUE.equals(cel.estado.get("lanterna")), "cérebro liga a lanterna direto: " + r);

        System.out.println(falhas == 0 ? "TesteAjustes: tudo certo" : "TesteAjustes: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
