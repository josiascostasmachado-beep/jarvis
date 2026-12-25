package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ações no celular (abrir app, ler/tocar a tela, Wi-Fi, hora, mídia, Netflix). Porta de core/android_bridge.py,
 *  trocando o rish/Shizuku (uiautomator, input, dumpsys) pelo {@link Controle} (acessibilidade) e pelas APIs do Android. */
public final class Ponte {
    static final String TAG = "Ponte";

    public static final Map<String, String> MAPA_APPS = new LinkedHashMap<>();
    static {
        MAPA_APPS.put("instagram", "com.instagram.android");
        MAPA_APPS.put("netflix", "com.netflix.mediaclient");
        MAPA_APPS.put("whatsapp", "com.whatsapp");
        MAPA_APPS.put("youtube", "com.google.android.youtube");
        MAPA_APPS.put("chrome", "com.android.chrome");
        MAPA_APPS.put("brave", "com.brave.browser");
        MAPA_APPS.put("gmail", "com.google.android.gm");
        MAPA_APPS.put("maps", "com.google.android.apps.maps");
        MAPA_APPS.put("spotify", "com.spotify.music");
        MAPA_APPS.put("telegram", "org.telegram.messenger");
        MAPA_APPS.put("facebook", "com.facebook.katana");
        MAPA_APPS.put("tiktok", "com.zhiliaoapp.musically");
        MAPA_APPS.put("mercado livre", "com.mercadolibre");
        MAPA_APPS.put("shopee", "com.shopee.br");
        MAPA_APPS.put("claude", "com.anthropic.claude");
        MAPA_APPS.put("claude duet", "com.anthropic.claude");
    }

    static final String TELA_CARREGANDO = "Inicializando o aplicativo Netflix";
    static final String CHAVE_CONTINUAR = "netflix:continuar";
    static final String NETFLIX = "com.netflix.mediaclient";

    // medidas da Netflix em tela de 1080x2400 (escalam com a altura)
    static final double BARRA_INFERIOR_Y = 2219 / 2400.0, ALTURA_FILEIRA = 500 / 2400.0, TOPO_Y = 500 / 2400.0;

    final Controle c;
    final Ambiente amb;

    public Ponte(Controle c, Ambiente amb) { this.c = c; this.amb = amb; }

    static void dormir(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    private int px(double fracaoAltura) { return (int) Math.round(fracaoAltura * c.altura()); }

    // ------------------------------------------------------------------ bloqueio, hora
    /** Chamar antes de qualquer ação que leia ou toque a tela. Devolve o aviso, ou null se pode seguir. */
    public String recusaPorBloqueio() {
        Boolean b = amb.bloqueado();
        if (b == null) return "Não consegui verificar se o celular está bloqueado; não mexi na tela. Tenta de novo.";
        if (b) return "O celular está bloqueado, desbloqueia pra eu continuar.";
        return null;
    }

    private String semAcessibilidade() {
        return c.disponivel() ? null : "A acessibilidade do Jarvis está desligada. Ative em Ajustes > Acessibilidade > Jarvis, ou pela tela do app.";
    }

    public String horaAtual() { return "Agora são " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + "."; }

    // ------------------------------------------------------------------ apps
    /** Pacote do app pelo nome: o mapa fixo primeiro, depois o nome que aparece no lançador. */
    /** Nomes do app de configurações do sistema (o mesmo pacote no Xiaomi/HyperOS). */
    static final java.util.Set<String> CONFIGURACOES = new java.util.HashSet<>(java.util.Arrays.asList(
            "configuracao", "configuracoes", "config", "ajuste", "ajustes", "definicoes", "settings", "configuracoes do celular", "configuracoes do sistema"));

    /** Apps com ícone no lançador (o manifesto declara essa consulta em &lt;queries&gt;). Vazia se não deu para ler. */
    List<Abertura.App> appsInstalados() {
        List<Abertura.App> out = new ArrayList<>();
        try {
            PackageManager pm = amb.contexto().getPackageManager();
            Intent it = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(it, 0))
                out.add(new Abertura.App(String.valueOf(ri.loadLabel(pm)), ri.activityInfo.packageName));
        } catch (RuntimeException e) { /* sem contexto (testes) ou o sistema recusou: lista vazia */ }
        return out;
    }

    /** Pacote do app pelo nome: o mapa fixo (se estiver instalado), configurações, depois o nome mais parecido
     *  entre os apps do lançador (sem acento, erro de reconhecimento de voz, começo do nome, nome do pacote). */
    String resolverPacote(String nome) {
        String chave = nome.toLowerCase().replaceAll("^[ .!?]+|[ .!?]+$", "");
        String norm = Texto.normalizar(chave).replaceAll("^(?:o|a|os|as) ", "");
        if (CONFIGURACOES.contains(norm)) return "com.android.settings";
        List<Abertura.App> apps = appsInstalados();
        String p = MAPA_APPS.get(chave);
        if (p == null) p = MAPA_APPS.get(norm);
        if (p != null && (apps.isEmpty() || Abertura.porPacote(p, apps) != null)) return p;
        Abertura.App a = Abertura.melhorApp(chave, apps);
        return a == null ? null : a.pacote;
    }

    /** Navegador padrão do celular (o que abre um link https), ou null se não houver padrão escolhido. */
    String navegadorPadrao() {
        try {
            PackageManager pm = amb.contexto().getPackageManager();
            Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.exemplo.com.br/")).addCategory(Intent.CATEGORY_BROWSABLE);
            ResolveInfo ri = pm.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri == null || ri.activityInfo == null) return null;
            String p = ri.activityInfo.packageName;
            return "android".equals(p) ? null : p;  // "android" = a tela de escolher app (não há padrão)
        } catch (RuntimeException e) { return null; }
    }

    /** Abre o que o Jorge pediu depois de "abre": um app instalado ou um site (no navegador falado ou no padrão).
     *  {mensagem, elementos da tela}; elementos null se não leu a tela (site, ou não deu certo). */
    public Object[] abrir(String nome, boolean verificarBloqueio) {
        Abertura.Pedido ped = Abertura.interpretar(nome);
        if (ped.site) return new Object[]{abrirSite(ped, verificarBloqueio, null), null};
        if (resolverPacote(nome) != null) return abrirELer(nome, verificarBloqueio);
        String site = Abertura.SITES.get(ped.nome);
        if (site != null) {  // sem o app, mas é um site conhecido: abre no navegador
            Abertura.Pedido comoSite = new Abertura.Pedido(true, ped.nome, site, "");
            return new Object[]{abrirSite(comoSite, verificarBloqueio, "Não achei o app " + ped.nome + ", por isso abri o site."), null};
        }
        return new Object[]{NAO_ACHEI + nome + ".", null};
    }

    public static final String NAO_ACHEI = "Não achei no celular nenhum app chamado ";

    /** Abre o endereço do pedido no navegador falado (ou no padrão) e confere o foco. */
    String abrirSite(Abertura.Pedido ped, boolean verificarBloqueio, String nota) {
        if (verificarBloqueio) {
            String aviso = recusaPorBloqueio();
            if (aviso != null) return aviso;
        }
        String endereco = ped.url.startsWith("https://www.google.com/search?") ? "a busca por \"" + ped.nome + "\""
                : ped.url.replaceFirst("^https://", "").replaceFirst("/$", "");
        String extra = nota == null ? "" : " " + nota;
        String pacote = null, nomeNav = "navegador";
        if (!ped.navegador.isEmpty()) {
            Abertura.App nav = Abertura.navegador(ped.navegador, appsInstalados());
            if (nav != null) { pacote = nav.pacote; nomeNav = nav.rotulo; }
            else extra += " Não achei o " + Abertura.nomeNavegador(ped.navegador) + " instalado, usei o navegador padrão.";
        }
        if (pacote == null) pacote = navegadorPadrao();
        if (!c.abrirUrl(ped.url, pacote)) return "Erro ao abrir " + endereco + ": o Android não deixou abrir o " + nomeNav + "." + extra;
        if (pacote != null && esperarFoco(pacote, 6, 500)) return "Abri " + endereco + " no " + nomeNav + " (confirmado)." + extra;
        return "Mandei abrir " + endereco + " no " + nomeNav + ", mas não consegui confirmar na tela." + extra;
    }

    private boolean esperarFoco(String pacote, int tentativas, long intervaloMs) {
        for (int i = 0; i < tentativas; i++) {
            if (c.foco().startsWith(pacote + "/")) return true;
            dormir(intervaloMs);
        }
        return c.foco().startsWith(pacote + "/");
    }

    public String abrirApp(String nome) {
        String chave = nome.toLowerCase().replaceAll("^[ .!?]+|[ .!?]+$", "");
        String pacote = resolverPacote(nome);
        if (pacote == null) return NAO_ACHEI + nome + ".";
        String aviso = recusaPorBloqueio();
        if (aviso != null) return aviso;
        aviso = semAcessibilidade();
        if (aviso != null) return aviso;
        if (!c.abrir(pacote)) return "Erro ao abrir " + chave + ": o Android não deixou iniciar o app.";
        if (esperarFoco(pacote, 6, 1000)) return chave + " aberto e confirmado na tela (" + pacote + ").";
        String foco = c.foco();
        if (!foco.isEmpty()) return "Erro ao abrir " + chave + ": a tela em foco é outra: " + foco;
        return "Não foi possível confirmar se " + chave + " abriu.";
    }

    /** Abre o app, confere o foco e lê a tela. {mensagem, elementos}; elementos null se não deu certo. */
    public Object[] abrirELer(String nome, boolean verificarBloqueio) {
        String chave = nome.toLowerCase().replaceAll("^[ .!?]+|[ .!?]+$", "");
        String pacote = resolverPacote(nome);
        if (pacote == null) return new Object[]{NAO_ACHEI + nome + ".", null};
        if (verificarBloqueio) {
            String aviso = recusaPorBloqueio();
            if (aviso != null) return new Object[]{aviso, null};
        }
        String semAc = semAcessibilidade();
        if (semAc != null) return new Object[]{semAc, null};
        String motivo = "";
        for (int tentativa = 1; tentativa <= 3; tentativa++) {
            long t0 = System.currentTimeMillis();
            if (!c.abrir(pacote)) { motivo = "o Android não deixou iniciar o app"; continue; }
            if (!esperarFoco(pacote, 6, 500)) { motivo = "foco em outra tela: " + c.foco(); continue; }
            // repete a leitura enquanto a tela estiver carregando ou sem nenhum texto (até ~8 s)
            long fim = System.currentTimeMillis() + 8000;
            List<Controle.Elemento> els = new ArrayList<>();
            while (true) {
                try { els = c.lerTela(); } catch (RuntimeException e) { els = new ArrayList<>(); }
                boolean carregando = false;
                for (Controle.Elemento e : els) if (e.texto.contains(TELA_CARREGANDO)) carregando = true;
                if (!els.isEmpty() && !carregando) break;
                if (System.currentTimeMillis() >= fim) break;
                dormir(1000);
            }
            Log.i(TAG, "abrir_e_ler tentativa " + tentativa + ": " + (System.currentTimeMillis() - t0) + " ms, " + els.size() + " elementos");
            if (els.isEmpty()) { motivo = "tela sem texto legível"; continue; }
            return new Object[]{chave + " aberto e confirmado na tela (" + pacote + ").", els};
        }
        return new Object[]{"Não foi possível abrir e ler " + chave + ": " + motivo, null};
    }

    // ------------------------------------------------------------------ Wi-Fi
    public String toggleWifi(boolean ligar) {
        String verbo = ligar ? "ligar" : "desligar";
        Context ctx = amb.contexto();
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm.isWifiEnabled() == ligar) return "Wifi " + (ligar ? "ligado" : "desligado") + " (confirmado).";
        // com shell (depuração sem fio ou Shizuku) funciona até com a tela bloqueada
        if (com.josias.jarvis.adb.DepuracaoSemFio.wifi(ctx, ligar)) {
            for (int i = 0; i < 8; i++) {
                if (wm.isWifiEnabled() == ligar) return "Wifi " + (ligar ? "ligado" : "desligado") + " (confirmado).";
                dormir(750);
            }
        }
        // o Android não deixa um app comum ligar/desligar o Wi-Fi: abre o painel do sistema e toca no interruptor
        String aviso = recusaPorBloqueio();
        if (aviso != null) return aviso;
        aviso = semAcessibilidade();
        if (aviso != null) return aviso;
        if (!c.abrirPainelWifi()) return "Não consegui abrir o painel de Wi-Fi para " + verbo + ".";
        int r = -1;
        for (int i = 0; i < 8 && r < 0; i++) {  // o painel leva um instante para aparecer
            dormir(500);
            r = c.alternarSwitch("wi-fi", ligar);
            if (r < 0) r = c.alternarSwitch("wifi", ligar);
        }
        boolean ok = false;
        for (int i = 0; i < 6 && r >= 0; i++) {
            if (wm.isWifiEnabled() == ligar) { ok = true; break; }
            dormir(1000);
        }
        c.voltar(); dormir(300);
        if (c.foco().startsWith("com.android.settings") || c.foco().contains("Panel")) c.voltar();
        if (r < 0) return "Não achei o interruptor do Wi-Fi no painel; nada foi alterado.";
        if (ok) return "Wifi " + (ligar ? "ligado" : "desligado") + " (confirmado).";
        return "Erro ao " + verbo + " o wifi: ele continua " + (wm.isWifiEnabled() ? "ligado" : "desligado") + ".";
    }

    public String controleMidia(String acao) { return Midia.controle(amb.contexto(), acao); }

    // ------------------------------------------------------------------ tela
    public List<Controle.Elemento> lerTela() {
        RuntimeException ultimo = null;
        for (int t = 1; t <= 3; t++) {
            try { return c.lerTela(); } catch (RuntimeException e) { ultimo = e; dormir(300); }
        }
        throw new RuntimeException("Não foi possível ler a tela" + (ultimo != null ? ": " + ultimo.getMessage() : ""));
    }

    static boolean telaMudou(List<Controle.Elemento> antes, List<Controle.Elemento> depois) {
        if (antes.size() != depois.size()) return true;
        for (int i = 0; i < antes.size(); i++) {
            Controle.Elemento a = antes.get(i), b = depois.get(i);
            if (!a.texto.equals(b.texto) || a.x != b.x || a.y != b.y) return true;
        }
        return false;
    }

    /** Toca uma única vez e confirma pelo efeito: foco ou conteúdo da tela mudou. */
    String tocarEConfirmar(String nome, int x, int y, List<Controle.Elemento> antes) {
        String focoAntes = c.foco();
        c.tocar(x, y);
        for (int i = 0; i < 2; i++) {
            dormir(1000);
            String depois = c.foco();
            if (!focoAntes.isEmpty() && !depois.isEmpty() && !depois.equals(focoAntes))
                return "Toque confirmado em '" + nome + "' (" + x + ", " + y + "): o foco mudou.";
            try {
                if (telaMudou(antes, lerTela())) return "Toque confirmado em '" + nome + "' (" + x + ", " + y + "): a tela mudou.";
            } catch (RuntimeException e) { /* tenta de novo */ }
        }
        return "Toque em '" + nome + "' (" + x + ", " + y + ") sem efeito confirmado.";
    }

    public String tocarPerfilEEsperar(int x, int y, String rotulo, List<Controle.Elemento> elementos) {
        String a = c.foco();
        c.tocar(x, y);
        String b = a;
        long fim = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < fim) {
            b = c.foco();
            if (b.startsWith(NETFLIX + "/") && !b.equals(a)) break;
            dormir(200);
        }
        if (!a.isEmpty() && !b.isEmpty() && !a.equals(b)) return "Toque confirmado em '" + rotulo + "' (" + x + ", " + y + "): o foco mudou.";
        try {
            if (telaMudou(elementos, lerTela())) return "Toque confirmado em '" + rotulo + "' (" + x + ", " + y + "): a tela mudou.";
        } catch (RuntimeException e) { /* sem leitura */ }
        return "Toque em '" + rotulo + "' (" + x + ", " + y + ") sem efeito confirmado.";
    }

    static final class Toque { boolean ok; String mensagem; String foco; }

    /** Toca uma vez e confirma pelo foco passar a conter "valor", sem ler a tela. "antes" roda antes do toque. */
    Toque tocarEEsperarFoco(String nome, int x, int y, List<Runnable> antes, String valor, int limiteS, String sucesso, String falha) {
        for (Runnable r : antes) r.run();
        c.tocar(x, y);
        String foco = c.foco();
        long fim = System.currentTimeMillis() + limiteS * 1000L;
        while (!foco.contains(valor) && System.currentTimeMillis() < fim) { dormir(300); foco = c.foco(); }
        Toque t = new Toque();
        t.foco = foco;
        t.ok = foco.contains(valor);
        t.mensagem = t.ok ? "Toque confirmado em '" + nome + "' (" + x + ", " + y + "): " + sucesso + "."
                : "Toque em '" + nome + "' (" + x + ", " + y + ") " + falha + ". Foco: " + (foco.isEmpty() ? "não lido" : foco) + ".";
        return t;
    }

    // confirmação da Netflix: o foco vira o player
    static JSONObject confirmaPlayer() {
        try {
            return new JSONObject().put("tipo", "foco_contem").put("valor", "PlayerActivity").put("limite", 4)
                    .put("sucesso", "player aberto").put("falha", "sem player confirmado");
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    public String tocarElemento(String busca, List<Controle.Elemento> elementos) {
        if (busca.trim().isEmpty()) return "Texto de busca vazio.";
        if (elementos == null) {
            try { elementos = lerTela(); } catch (RuntimeException e) { return "Erro: " + e.getMessage(); }
        }
        for (Controle.Elemento e : elementos)
            if (e.texto.toLowerCase().contains(busca.toLowerCase())) return tocarEConfirmar(e.texto, e.x, e.y, elementos);
        return "Elemento não encontrado: " + busca;
    }

    // ------------------------------------------------------------------ rolagem
    public boolean rolar1(String direcao) {
        int w = c.largura(), h = c.altura();
        int x = w / 2, de = (int) (h * 0.75), ate = (int) (h * 0.25);
        return "baixo".equals(direcao) ? c.deslizar(x, de, x, ate, 300) : c.deslizar(x, ate, x, de, 300);
    }

    public void rolarVarias(String direcao, int vezes) {
        for (int i = 0; i < vezes; i++) { rolar1(direcao); dormir(1000); }
    }

    /** Rola várias vezes e lê. null se a leitura falhou. */
    List<Controle.Elemento> rolarVariasELer(String direcao, int vezes) {
        rolarVarias(direcao, vezes);
        try { return lerTela(); } catch (RuntimeException e) { return null; }
    }

    /** {mudou, elementos depois} */
    Object[] rolarELer(String direcao, List<Controle.Elemento> antes) {
        List<Controle.Elemento> depois = rolarVariasELer(direcao, 1);
        if (depois == null) return new Object[]{false, new ArrayList<Controle.Elemento>()};
        return new Object[]{telaMudou(antes, depois), depois};
    }

    public String rolar(String direcao) {
        if (!direcao.equals("baixo") && !direcao.equals("cima")) return "Direção desconhecida: " + direcao;
        List<Controle.Elemento> antes;
        try { antes = lerTela(); } catch (RuntimeException e) { return "Erro: " + e.getMessage(); }
        boolean mudou = (Boolean) rolarELer(direcao, antes)[0];
        return mudou ? "Rolagem para " + direcao + " confirmada." : "Rolagem para " + direcao + " sem efeito confirmado.";
    }

    // ------------------------------------------------------------------ Netflix
    Controle.Elemento primeiroItemDaFileira(List<Controle.Elemento> els, Controle.Elemento titulo) {
        int barra = px(BARRA_INFERIOR_Y), altura = px(ALTURA_FILEIRA);
        List<Controle.Elemento> abaixo = new ArrayList<>();
        for (Controle.Elemento e : els) if (e.y > titulo.y && e.y <= titulo.y + altura) abaixo.add(e);
        abaixo.sort((a, b) -> Integer.compare(a.y, b.y));
        List<Controle.Elemento> capas = new ArrayList<>();
        for (Controle.Elemento e : abaixo) {
            if (!capas.isEmpty() && e.origem.equals("text") && e.y > capas.get(0).y + 100) break;
            if (e.origem.equals("content-desc") && e.y < barra) capas.add(e);
        }
        if (capas.isEmpty()) return null;
        Controle.Elemento melhor = null;
        for (Controle.Elemento e : capas) if (e.y - capas.get(0).y <= 60 && (melhor == null || e.x < melhor.x)) melhor = e;
        return melhor;
    }

    private static Controle.Elemento tituloContinuar(List<Controle.Elemento> els) {
        for (Controle.Elemento e : els) if (e.origem.equals("text") && e.texto.toLowerCase().startsWith("continuar assistindo")) return e;
        return null;
    }

    String tocarEEsperarPlayer(Controle.Elemento e) {
        return tocarEEsperarFoco(e.texto, e.x, e.y, new ArrayList<>(), "PlayerActivity", 4, "player aberto", "sem player confirmado").mensagem;
    }

    String buscarContinuarAssistindo(int maxRolagens) {
        dormir(1000);
        List<Controle.Elemento> els;
        try { els = lerTela(); } catch (RuntimeException e) { return "Erro: " + e.getMessage(); }
        for (int rolagens = 0; rolagens <= maxRolagens; rolagens++) {
            Controle.Elemento titulo = tituloContinuar(els);
            if (titulo != null) {
                Controle.Elemento item = primeiroItemDaFileira(els, titulo);
                if (item != null) return tocarEEsperarPlayer(item) + " Rolagens: " + rolagens + ".";
                Log.i(TAG, "busca: capas ainda não estão acima da barra inferior");
            }
            if (rolagens < maxRolagens) {
                Object[] r = rolarELer("baixo", els);
                els = castLista(r[1]);
            }
        }
        return "Fileira 'Continuar assistindo' não encontrada após " + maxRolagens + " rolagens.";
    }

    @SuppressWarnings("unchecked")
    private static List<Controle.Elemento> castLista(Object o) { return (List<Controle.Elemento>) o; }

    boolean ehTelaInicial(List<Controle.Elemento> els) {
        for (Controle.Elemento e : els) if (e.texto.equals("Para cima")) return false;
        int topo = px(TOPO_Y);
        boolean inicio = false, series = false, filmes = false;
        for (Controle.Elemento e : els) {
            if (e.y >= topo) continue;
            if (e.texto.equals("Início")) inicio = true;
            if (e.texto.equals("Séries")) series = true;
            if (e.texto.equals("Filmes")) filmes = true;
        }
        return inicio || (series && filmes);
    }

    Controle.Elemento itemContinuarAssistindo(List<Controle.Elemento> els) {
        Controle.Elemento t = tituloContinuar(els);
        return t == null ? null : primeiroItemDaFileira(els, t);
    }

    static JSONObject receitaContinuar(int rolagens, int x, int y) {
        try {
            org.json.JSONArray passos = new org.json.JSONArray()
                    .put(new JSONObject().put("acao", "esperar").put("segundos", 1))
                    .put(new JSONObject().put("acao", "rolar").put("direcao", "baixo").put("vezes", rolagens).put("pausa", 0.5))
                    .put(new JSONObject().put("acao", "esperar").put("segundos", 0.5))
                    .put(new JSONObject().put("acao", "tocar").put("x", x).put("y", y));
            return new JSONObject().put("passos", passos).put("confirmacao", confirmaPlayer());
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static final Pattern RESULTADO_BUSCA = Pattern.compile("\\((\\d+), (\\d+)\\): player aberto\\. Rolagens: (\\d+)");

    /** Busca lendo a tela. {mensagem, receita aprendida ou null} */
    Object[] buscaNormalNetflix() {
        String r = buscarContinuarAssistindo(5);
        Matcher m = RESULTADO_BUSCA.matcher(r);
        if (!(r.startsWith("Toque confirmado") && m.find())) return new Object[]{r, null};
        return new Object[]{r, receitaContinuar(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)))};
    }

    /** Toca no primeiro item de "Continuar assistindo" pela receita, aprendendo se preciso. */
    public String continuarAssistindoPeloMapa() {
        Aprendizado ap = new Aprendizado(this);
        Aprendizado.TelaBase base = new Aprendizado.TelaBase(NETFLIX, this::ehTelaInicial, this::itemContinuarAssistindo,
                "Não consegui voltar à tela inicial da Netflix; busca cancelada.");
        Object[] r = ap.executarReceita(CHAVE_CONTINUAR, this::buscaNormalNetflix, base);
        boolean ok = (Boolean) r[0];
        String mensagem = (String) r[1];
        if (ok && !mensagem.contains("Rolagens:")) {
            JSONObject receita = Mapas.carregar(CHAVE_CONTINUAR);
            int total = 0;
            org.json.JSONArray ps = receita == null ? null : receita.optJSONArray("passos");
            for (int i = 0; ps != null && i < ps.length(); i++) if ("rolar".equals(ps.optJSONObject(i).optString("acao"))) total += ps.optJSONObject(i).optInt("vezes");
            mensagem += " Rolagens: " + total + ".";
        }
        return mensagem;
    }

    // ------------------------------------------------------------------ comandos de tela por voz
    /** Botões que mandam, pagam ou apagam: o Jarvis só toca neles depois do "Confirmar" no cartão (ver {@link Confirmacao}). */
    static final java.util.regex.Pattern ENVIO = java.util.regex.Pattern.compile("\\b(?:enviar|envia|send|mandar|manda)\\b");
    /** Pagar, comprar, apagar e afins: só com o toque em "Confirmar", nunca pelo código de voz. */
    static final java.util.regex.Pattern SO_TOQUE = java.util.regex.Pattern.compile(
            "\\b(?:pagar|pague|pagamento|pix|transferir|transferencia|comprar|compre|finalizar compra|"
            + "fechar pedido|assinar|apagar|excluir|deletar|delete|remover|limpar tudo|ligar para|chamar|sair da conta|desinstalar|"
            + "lixeira|esvaziar|descartar|limpar dados|limpar armazenamento|limpar conversa|limpar historico|chamada de voz|chamada de video|videochamada|"
            + "pay|buy|remove|uninstall|erase|trash|discard)\\b");

    static boolean sensivel(String rotulo) {
        String n = Texto.normalizar(rotulo);
        return ENVIO.matcher(n).find() || SO_TOQUE.matcher(n).find();
    }

    /** Só envio (nada de pagar ou apagar no botão nem no pedido): aí o código de voz vale. */
    static boolean soEnvio(String rotulo, String alvo) {
        String n = Texto.normalizar(rotulo + " " + alvo);
        return ENVIO.matcher(n).find() && !SO_TOQUE.matcher(n).find();
    }

    /** O elemento da tela que melhor casa com o que foi dito: igual, depois começa com, depois contém. */
    static Controle.Elemento melhorElemento(String alvo, List<Controle.Elemento> elementos) {
        String a = Texto.normalizar(alvo);
        if (a.isEmpty()) return null;
        Controle.Elemento comeca = null, contem = null;
        for (Controle.Elemento e : elementos) {
            String t = Texto.normalizar(e.texto);
            if (t.equals(a)) return e;
            if (comeca == null && t.startsWith(a)) comeca = e;
            if (contem == null && t.contains(a)) contem = e;
        }
        return comeca != null ? comeca : contem;
    }

    /** Pré-condições de qualquer comando de tela: celular desbloqueado e acessibilidade ligada. */
    private String podeMexerNaTela() {
        if (Confirmacao.bloqueiaTela()) return ESPERANDO_CARTAO;
        String aviso = recusaPorBloqueio();
        return aviso != null ? aviso : semAcessibilidade();
    }

    static final String ESPERANDO_CARTAO = "Tem uma ação esperando no cartão do Jarvis: toca em Confirmar ou Cancelar antes.";

    public String tocarPorVoz(String alvo) {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        List<Controle.Elemento> els;
        try { els = lerTela(); } catch (RuntimeException e) { return "Não consegui ler a tela."; }
        Controle.Elemento e = melhorElemento(alvo, els);
        if (e == null) return "Não achei \"" + alvo + "\" na tela.";
        if (sensivel(e.texto) || sensivel(alvo)) return pedirParaTocar(e, soEnvio(e.texto, alvo));
        String r = tocarEConfirmar(e.texto, e.x, e.y, els);
        return r.startsWith("Toque confirmado") ? "Pronto, toquei em " + e.texto + "." : "Toquei em " + e.texto + ", mas a tela não mudou.";
    }

    /**
     * Botão sensível: guarda o toque e mostra o cartão. No "Confirmar", confere de novo que o celular
     * está desbloqueado, que o app em foco é o mesmo e que o mesmo botão continua no mesmo lugar.
     */
    private String pedirParaTocar(Controle.Elemento e, boolean porCodigo) {
        final String foco = c.foco(), rotulo = e.texto;
        final int x = e.x, y = e.y;
        String app = foco.contains("/") ? foco.substring(0, foco.indexOf('/')) : foco;
        String descricao = "Tocar em \"" + rotulo + "\"" + (app.isEmpty() ? "" : " no " + app) + ".";
        switch (Confirmacao.modo()) {
            case DIRETO: return Confirmacao.fazerDireto(() -> tocarConfirmado(foco, rotulo, x, y));  // pedido dele: sem cartão
            case ENSAIO: return Confirmacao.ENSAIO_PAROU + "tocar em \"" + rotulo + "\".";
            default:
        }
        Confirmacao.Pedido p = Confirmacao.pedir(descricao, porCodigo, () -> tocarConfirmado(foco, rotulo, x, y), System.currentTimeMillis());
        amb.pedirConfirmacao(p);
        String r = "Pra tocar em \"" + rotulo + "\" preciso do seu ok: toca em Confirmar no cartão do Jarvis";
        return porCodigo && CodigoVoz.ativo() && !CodigoVoz.travado() ? r + " ou fala \"código\" e a sua senha." : r + ".";
    }

    String tocarConfirmado(String foco, String rotulo, int x, int y) {
        String aviso = recusaPorBloqueio();
        if (aviso == null) aviso = semAcessibilidade();
        if (aviso != null) return aviso;
        if (!c.foco().equals(foco)) return "A tela mudou de app; não toquei em \"" + rotulo + "\".";
        List<Controle.Elemento> els;
        try { els = lerTela(); } catch (RuntimeException ex) { return "Não consegui ler a tela; não toquei em nada."; }
        Controle.Elemento achado = null;
        for (Controle.Elemento e : els)
            if (e.texto.equals(rotulo) && Math.abs(e.x - x) <= 60 && Math.abs(e.y - y) <= 60) { achado = e; break; }
        if (achado == null) return "\"" + rotulo + "\" não está mais no mesmo lugar; não toquei.";
        String r = tocarEConfirmar(achado.texto, achado.x, achado.y, els);
        return r.startsWith("Toque confirmado") ? "Pronto, toquei em " + rotulo + "." : "Toquei em " + rotulo + ", mas a tela não mudou.";
    }

    public String rolarPorVoz(String direcao) {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        String r = rolar(direcao);
        return r.contains("confirmada") ? "Pronto, rolei para " + direcao + "." : "Rolei para " + direcao + ", mas a tela não mudou.";
    }

    public String voltarPorVoz() {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        return c.voltar() ? "Pronto, voltei." : "Não consegui voltar.";
    }

    public String inicioPorVoz() {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        return c.home() ? "Pronto, na tela inicial." : "Não consegui ir para a tela inicial.";
    }

    public String digitarPorVoz(String texto) {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        // diz o que digitou, para ela (e o histórico) saberem de verdade o que foi parar no campo
        return c.digitar(texto) ? "Pronto, digitei \u201c" + Texto.cortar(texto.replaceAll("\\s+", " ").trim(), 60) + "\u201d. Não enviei nada."
                : "Não achei um campo de texto aberto para digitar.";
    }

    /** Fala os textos da tela, sem repetir, até {@code max}. */
    public String lerTelaPorVoz(int max) {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        List<Controle.Elemento> els;
        try { els = lerTela(); } catch (RuntimeException e) { return "Não consegui ler a tela."; }
        return descreverTela(els, max);
    }

    static String descreverTela(List<Controle.Elemento> els, int max) {
        java.util.LinkedHashSet<String> textos = new java.util.LinkedHashSet<>();
        for (Controle.Elemento e : els) {
            String t = e.texto.replaceAll("\\s+", " ").trim();
            if (t.length() >= 2) textos.add(t.length() > 60 ? t.substring(0, 60) + "..." : t);
        }
        if (textos.isEmpty()) return "Não tem texto que eu consiga ler nessa tela.";
        List<String> l = new ArrayList<>(textos);
        String r = "Na tela: " + String.join("; ", l.subList(0, Math.min(max, l.size()))) + ".";
        return l.size() > max ? r + " E mais " + (l.size() - max) + " itens." : r;
    }

    public String digitarTexto(String texto) {
        String semAc = semAcessibilidade();
        if (semAc != null) return semAc;
        return c.digitar(texto) ? "Texto enviado." : "Erro ou sem confirmação ao digitar: nenhum campo de texto em foco.";
    }

    // ------------------------------------------------------------------ WhatsApp pela tela (reserva da notificação)
    private static final java.util.regex.Pattern BUSCA_ZAP = java.util.regex.Pattern.compile("^(?:pesquisar|search|pesquise|pergunte a meta ai|ask meta ai)");
    private static final java.util.regex.Pattern CAMPO_MENSAGEM = java.util.regex.Pattern.compile("^(?:mensagem|message|digite uma mensagem|type a message)$");
    private static final java.util.regex.Pattern BOTAO_ENVIAR = java.util.regex.Pattern.compile("^(?:enviar|send)$");

    private List<Controle.Elemento> lerTelaOuVazio() {
        try { return lerTela(); } catch (RuntimeException e) { return new ArrayList<>(); }
    }

    private static Controle.Elemento primeiro(java.util.regex.Pattern p, List<Controle.Elemento> els) {
        for (Controle.Elemento e : els) if (p.matcher(Texto.normalizar(e.texto)).find()) return e;
        return null;
    }

    /** Estamos dentro da conversa certa? O nome no topo e o campo de mensagem embaixo. */
    boolean naConversa(String nome, List<Controle.Elemento> els) {
        String n = Texto.normalizar(nome);
        boolean topo = false, campo = false;
        for (Controle.Elemento e : els) {
            String t = Texto.normalizar(e.texto);
            if (e.y < px(0.16) && !n.isEmpty() && t.startsWith(n)) topo = true;
            if (CAMPO_MENSAGEM.matcher(t).find()) campo = true;
        }
        return topo && campo;
    }

    /**
     * Abre a conversa pela busca do WhatsApp: abre o app, volta até achar a busca, digita o nome e toca no resultado.
     * Devolve null se a conversa abriu e foi conferida, ou o motivo de ter parado (sem tocar em mais nada).
     */
    String abrirConversaWhatsApp(String pacote, String nome) {
        String aviso = podeMexerNaTela();
        if (aviso != null) return aviso;
        if (!c.abrir(pacote)) return "Não consegui abrir o WhatsApp.";
        if (!esperarFoco(pacote, 6, 500)) return "O WhatsApp não ficou na tela; parei.";
        dormir(600);
        List<Controle.Elemento> els = lerTelaOuVazio();
        if (naConversa(nome, els)) return null;  // já estava nela
        Controle.Elemento busca = primeiro(BUSCA_ZAP, els);
        for (int k = 0; k < 3 && busca == null; k++) {  // dentro de outra conversa: volta para a lista
            if (!c.foco().startsWith(pacote + "/")) return "Saí do WhatsApp sem querer; parei.";
            c.voltar();
            dormir(800);
            els = lerTelaOuVazio();
            busca = primeiro(BUSCA_ZAP, els);
        }
        if (busca == null) return "Não achei a busca do WhatsApp; não mexi em mais nada.";
        if (!c.tocar(busca.x, busca.y)) return "Não consegui tocar na busca do WhatsApp.";
        dormir(700);
        if (!c.digitar(nome)) return "Não consegui escrever o nome na busca do WhatsApp.";
        dormir(1500);
        els = lerTelaOuVazio();
        // o nome digitado aparece no próprio campo de busca: o resultado fica abaixo dele
        int abaixo = busca.y + px(0.04);
        String n = Texto.normalizar(nome);
        Controle.Elemento igual = null, comeca = null;
        for (Controle.Elemento e : els) {
            if (e.y <= abaixo) continue;
            String t = Texto.normalizar(e.texto);
            if (igual == null && t.equals(n)) igual = e;
            if (comeca == null && t.startsWith(n)) comeca = e;
        }
        Controle.Elemento alvo = igual != null ? igual : comeca;
        if (alvo == null) return "Não achei " + nome + " na busca do WhatsApp.";
        if (!c.tocar(alvo.x, alvo.y)) return "Não consegui tocar em " + alvo.texto + ".";
        dormir(1500);
        if (!naConversa(nome, lerTelaOuVazio())) return "Toquei em " + alvo.texto + ", mas não confirmei que a conversa abriu; parei.";
        return null;
    }

    /**
     * Resposta pela tela: abre a conversa, digita e prepara o toque em Enviar, que só acontece depois do Confirmar
     * no cartão (ou do código de voz). Se o Jorge cancelar, o texto fica escrito no campo, sem enviar.
     */
    public String responderPelaTela(String pacote, String nome, String texto, boolean sugerido) {
        String erro = abrirConversaWhatsApp(pacote, nome);
        if (erro != null) return erro + " Não mandei nada.";
        if (!c.digitar(texto)) return "Abri a conversa com " + nome + ", mas não consegui digitar. Não mandei nada.";
        dormir(600);
        List<Controle.Elemento> els = lerTelaOuVazio();
        Controle.Elemento enviar = primeiro(BOTAO_ENVIAR, els);
        if (enviar == null) return "Escrevi a mensagem para " + nome + ", mas não achei o botão Enviar. Ficou escrita, sem enviar.";
        final String foco = c.foco(), rotulo = enviar.texto;
        final int x = enviar.x, y = enviar.y;
        java.util.function.Supplier<String> mandar = () -> {
            String r = tocarConfirmado(foco, rotulo, x, y);
            return r.startsWith("Pronto") ? "Pronto, mandei para " + nome + " no WhatsApp." : r;
        };
        switch (Confirmacao.modo()) {
            case DIRETO: return Confirmacao.fazerDireto(mandar);
            case ENSAIO: return Confirmacao.ENSAIO_PAROU + "mandar para " + nome + " (ficou escrito, sem enviar).";
            default:
        }
        Confirmacao.Pedido p = Confirmacao.pedir("Mandar no WhatsApp para " + nome + ": \u201C" + texto + "\u201D", true, mandar, System.currentTimeMillis());
        amb.pedirConfirmacao(p);
        return (sugerido ? "Sugiro mandar para " : "Escrevi para ") + nome + ": " + texto + ". " + WhatsApp.comoConfirmar();
    }

    /** Conversa que não passou pelas notificações: abre e lê o que está na tela (sem o topo e o campo de baixo). */
    public String lerConversaNaTela(String pacote, String nome) {
        String erro = abrirConversaWhatsApp(pacote, nome);
        if (erro != null) return "Não tenho mensagens de " + nome + " nas notificações, e pela tela não deu: " + erro;
        List<Controle.Elemento> meio = new ArrayList<>();
        for (Controle.Elemento e : lerTelaOuVazio()) if (e.y > px(0.14) && e.y < px(0.88)) meio.add(e);
        String d = descreverTela(meio, 14);
        boolean temAudio = false;
        for (Controle.Elemento e : meio) if (Texto.normalizar(e.texto).matches(".*\\b(?:mensagem de voz|voice message|audio)\\b.*")) temAudio = true;
        return "Abri a conversa com " + nome + ". " + d.replaceFirst("^Na tela: ", "")
                + (temAudio ? " Os áudios que só estão na tela eu ainda não consigo ouvir." : "");
    }
}
