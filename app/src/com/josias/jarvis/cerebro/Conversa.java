package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conversa: monta o prompt, escolhe quem responde (API ou modelo local) e fatia a fala em trechos.
 *  Porta de core/conversa.py + core/provedor.py + o stream de core/llm_client.py. */
public final class Conversa {
    private Conversa() { }

    public interface Pedacos { void pedaco(String texto); }

    static final int LIMITE_MEMORIA = 1500;  // caracteres, cerca de 500 tokens
    static final int PORTA_LOCAL = 8081;
    static final int TIMEOUT_MS = 30000;

    /** Quem respondeu a última conversa (vai para o histórico). */
    public static volatile String ultimo = "local";

    private static final Pattern FALA_DE_MENSAGENS = Pattern.compile(
            "\\b(?:whatsapp|zap|email|mensage\\w*|recado\\w*|notificac\\w*|me mandou|mandaram)\\b");

    /** Falou de música: a faixa que toca agora vai junto, lida na hora (antes ela usava a faixa que ela mesma pôs minutos
     *  antes, do histórico, e prometia conferir sem nunca conferir). */
    /** Ele fala da roupa dela (o que está vestindo, o presente, o look): a roupa de agora vai junto do pedido. */
    static final java.util.regex.Pattern FALA_DE_ROUPA = java.util.regex.Pattern.compile(
            "\\b(roupa|roupinha|vestid[oa]|vestindo|veste|vestiu|presente|look|biquini|pijama|jaqueta|camiseta|calca|jeans|tenis|lingerie|"
            + "usando|visual|modelito|combinou|ficou linda|ficou bonita)\\b");
    static final Pattern FALA_DE_MUSICA = Pattern.compile(
            "\\b(?:musica\\w*|faixa\\w*|cancao|cancoes|som|tocando|toca|tocou|ouvindo|escutando|cantor\\w*|banda|artista|playlist"
            + "|album|refrao|batida|letra)\\b");

    /** Quem lê a música agora (os testes trocam); null: {@link Midia#agora} no celular. */
    static java.util.function.Supplier<String> leitorMidia;

    static String musicaAgora() {
        if (leitorMidia != null) return leitorMidia.get();
        Context c = Armazem.contexto();
        return c == null ? null : Midia.agora(c);
    }

    public static List<JSONObject> mensagens(String pergunta) { return mensagens(pergunta, false); }

    /** Com as lembranças da Safira sobre o assunto (a pergunta e a anterior) no sistema; menos lembranças quando quem
     *  vai responder é o modelo do celular. O histórico recente vai inteiro, com a hora, e o mais antigo vai como resumo
     *  ({@link Historico}): é a memória dela da conversa. */
    public static List<JSONObject> mensagens(String pergunta, boolean complexa) { return mensagens(pergunta, complexa, null); }

    /** {@code aviso}: nota do app que vai antes da mensagem atual (por exemplo, se ela pode mexer no celular agora). */
    public static List<JSONObject> mensagens(String pergunta, boolean complexa, String aviso) {
        List<JSONObject> out = mensagensSemAviso(pergunta, complexa, false);
        return comAviso(out, aviso);
    }

    /** Põe o aviso antes do conteúdo da última mensagem (a dele). */
    static List<JSONObject> comAviso(List<JSONObject> out, String aviso) {
        if (aviso == null || aviso.isEmpty() || out.isEmpty()) return out;
        JSONObject ultima = out.get(out.size() - 1);
        try { ultima.put("content", aviso + "\n" + ultima.optString("content")); }
        catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        return out;
    }

    /** {@code paraCelular}: monta para o modelo do celular (prompt curto) mesmo se a API foi escolhida. */
    private static List<JSONObject> mensagensSemAviso(String pergunta, boolean complexa, boolean paraCelular) {
        long agora = System.currentTimeMillis();
        List<Memoria.Troca> todas = Memoria.trocas(Historico.LER_MAX);
        String assunto = pergunta + (todas.isEmpty() ? "" : "\n" + todas.get(todas.size() - 1).pergunta);
        boolean local = Armazem.contexto() != null && (paraCelular || vaiPeloCelular(complexa));
        Historico.Resumo resumo = Historico.resumo();
        String sistema = Personalidade.sistema(assunto, local) + "\n\n" + Historico.instrucao(resumo, agora, local);
        int orcamento = local ? Historico.ORCAMENTO_LOCAL : Historico.ORCAMENTO_API;
        int falaMax = local ? Historico.FALA_MAX_LOCAL : Historico.FALA_MAX_API;
        String perfil = Memoria.perfil();
        List<Memoria.Troca> recentes = Historico.recentes(todas, resumo, orcamento - perfil.length(), falaMax);
        return mensagens(sistema, pergunta, recentes, perfil, agora, falaMax, Permissao.autorizado(todas, pergunta, agora));
    }

    /** Sistema (a personalidade Safira, o que ela sente e as regras de fala), depois as últimas trocas (até ~500 tokens), depois a
     *  pergunta com o perfil. A mesma lista vai para a API de qualquer provedor e para o modelo do celular. */
    static List<JSONObject> mensagens(String sistema, String pergunta, List<Memoria.Troca> trocas, String perfil) {
        int resto = LIMITE_MEMORIA - perfil.length();
        List<Memoria.Troca> cabem = new ArrayList<>();
        for (int i = trocas.size() - 1; i >= 0; i--) {  // as mais recentes têm prioridade
            Memoria.Troca t = trocas.get(i);
            int tamanho = t.pergunta.length() + t.resposta.length();
            if (tamanho > resto) break;
            resto -= tamanho;
            cabem.add(0, t);
        }
        return mensagens(sistema, pergunta, cabem, perfil, 0, Integer.MAX_VALUE);
    }

    /** Monta a lista com as trocas já escolhidas; com {@code agora} > 0 cada pergunta passada leva a hora e, se foi
     *  comando, o que ela fez no celular. */
    static List<JSONObject> mensagens(String sistema, String pergunta, List<Memoria.Troca> trocas, String perfil, long agora, int falaMax) {
        return mensagens(sistema, pergunta, trocas, perfil, agora, falaMax,
                Permissao.autorizado(trocas, pergunta, agora > 0 ? agora : System.currentTimeMillis()));
    }

    /** {@code autorizado}: ele deu permissão há pouco para mexer no celular ({@link Permissao}). */
    static List<JSONObject> mensagens(String sistema, String pergunta, List<Memoria.Troca> trocas, String perfil, long agora, int falaMax,
                                      boolean autorizado) {
        List<JSONObject> historico = new ArrayList<>();
        for (Memoria.Troca t : trocas) {
            historico.add(msg("user", agora > 0 ? Historico.perguntaComHora(t, agora, falaMax) : t.pergunta));
            historico.add(msg("assistant", Texto.cortar(t.resposta, falaMax)));
        }
        String atual = perfil.isEmpty() ? pergunta : "(Sobre " + Identidade.rotuloDono() + ": " + perfil + ")\n" + pergunta;
        if (FALA_DE_MENSAGENS.matcher(Texto.normalizar(pergunta)).find()) {
            String coletado = Tarefas.resumoColetas();
            if (!coletado.isEmpty()) atual = "(Últimas notificações coletadas: " + coletado + ")\n" + atual;
        }
        String anterior = trocas.isEmpty() ? "" : trocas.get(trocas.size() - 1).pergunta;
        if (FALA_DE_MUSICA.matcher(Texto.normalizar(pergunta + "\n" + anterior)).find()) {
            String musica = musicaAgora();
            if (musica != null && !musica.isEmpty()) atual = musica + "\n" + atual;
        }
        if (FALA_DE_ROUPA.matcher(Texto.normalizar(pergunta + "\n" + anterior)).find()) {  // a roupa dela: fato de agora, vence o histórico
            String roupa = Roupas.contextoAgora();
            if (!roupa.isEmpty()) atual = roupa + "\n" + atual;
        }
        if (autorizado) atual = Permissao.AVISO + "\n" + atual;
        if (Identidade.safira()) atual = atual + "\n" + Personalidade.LEMBRETE_MARCA;  // senão a Luna esquece as marcas e o laço para
        List<JSONObject> out = new ArrayList<>();
        out.add(msg("system", sistema));
        out.addAll(historico);
        out.add(msg("user", atual));
        return out;
    }

    static JSONObject msg(String papel, String conteudo) {
        try { return new JSONObject().put("role", papel).put("content", conteudo); }
        catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    // ---------------------------------------------------------------- fatiar em trechos falados
    private static final Pattern FIM_DE_FRASE = Pattern.compile("[.!?…]+[\"')\\]]*\\s+|\\n+");
    private static final Pattern PAUSA = Pattern.compile("[,;:]\\s+");  // só no primeiro trecho
    private static final int MINIMO_PRIMEIRO = 8;

    /** Junta os pedaços do streaming e entrega cada trecho assim que fecha. */
    public static final class Fatiador {
        private final StringBuilder acumulado = new StringBuilder();
        private boolean primeiro = true;
        private final Pedacos saida;

        public Fatiador(Pedacos saida) { this.saida = saida; }

        public void add(String pedaco) {
            acumulado.append(pedaco);
            int fim;
            while ((fim = corte(acumulado.toString(), primeiro)) >= 0) {
                String trecho = acumulado.substring(0, fim).trim();
                acumulado.delete(0, fim);
                if (!trecho.isEmpty()) { primeiro = false; saida.pedaco(trecho); }
            }
        }

        public void fim() {
            String resto = acumulado.toString().trim();
            acumulado.setLength(0);
            if (!resto.isEmpty()) saida.pedaco(resto);
        }
    }

    /** Posição onde o trecho já pode ser falado, ou -1. */
    static int corte(String texto, boolean primeiro) {
        int melhor = -1;
        Matcher m = FIM_DE_FRASE.matcher(texto);
        while (m.find()) if (m.end() > 3 && (melhor < 0 || m.end() < melhor)) melhor = m.end();
        if (primeiro) {
            Matcher p = PAUSA.matcher(texto);
            while (p.find()) if (p.start() >= MINIMO_PRIMEIRO && (melhor < 0 || p.end() < melhor)) melhor = p.end();
        }
        return melhor;
    }

    // ---------------------------------------------------------------- quem responde
    private static SharedPreferences prefs() {
        return Armazem.contexto().getSharedPreferences("api", Context.MODE_PRIVATE);
    }

    /** Streaming da resposta: da API escolhida no app ou do modelo local (também quando a API falha).
     *  As marcas ([afeto:+1], [conheci], [mentira], [influencia:±coisa]) saem do texto antes da fala e mudam o que a Safira sente por Josias.
     *  Devolve o pedido da marca [tela:...] (ela vai mexer no celular), ou null. */
    public static String stream(List<JSONObject> mensagens, boolean complexa, Pedacos saida) {
        return stream(mensagens, complexa, saida, () -> caberNoCelular(mensagens, 120));
    }

    /** A conversa: monta as mensagens da pergunta e responde. Se a API falhar e o modelo do celular responder, ele
     *  recebe as mensagens montadas para ele (prompt e histórico curtos), e não as da API, que não cabem no contexto dele. */
    public static String stream(String pergunta, boolean complexa, String aviso, Pedacos saida) {
        boolean jaCurtas = Armazem.contexto() == null || vaiPeloCelular(complexa);
        List<JSONObject> m = mensagens(pergunta, complexa, aviso);
        return stream(m, complexa, saida, jaCurtas ? () -> caberNoCelular(m, 120)
                : () -> caberNoCelular(comAviso(mensagensSemAviso(pergunta, complexa, true), aviso), 120));
    }

    private static String stream(List<JSONObject> mensagens, boolean complexa, Pedacos saida,
                                 java.util.function.Supplier<List<JSONObject>> paraCelular) {
        Personalidade.Filtro filtro = new Personalidade.Filtro(saida);
        responder(mensagens, complexa, filtro, paraCelular);
        filtro.fim();
        // a intimidade sobe por conhecer quando ela guarda uma lembrança nova (Lembrancas), não pela marca [conheci]
        if (filtro.marcou()) Personalidade.viver(Personalidade.pergunta(mensagens), filtro.delta(), false, filtro.mentira(), filtro.influencias());
        else if (filtro.tela() == null) Personalidade.semMarca();
        return filtro.tela();
    }

    /** A conversa vai pela API (e não pelo modelo do celular)? */
    static boolean usaApi(boolean complexa) {
        SharedPreferences a = prefs();
        String uso = a.getString("uso", "local");
        boolean temApi = Provedor.de(a).pronto();  // basta a URL: chave e modelo podem ficar vazios
        boolean quer = temApi && ("nuvem".equals(uso) || ("complexas".equals(uso) && complexa));
        return quer || (temApi && !celular.disponivel());  // sem modelo no celular, a API responde mesmo no modo "local"
    }

    /** Quem vai responder agora é o modelo do celular (modo "local" ou a API caiu há pouco)? */
    static boolean vaiPeloCelular(boolean complexa) {
        return !usaApi(complexa) || (QUEDA.ativa(Provedor.de(prefs()).url, relogio.getAsLong()) && celular.disponivel());
    }

    // ---------------------------------------------------------------- modelo do celular
    /** O modelo do celular (os testes trocam por um falso). */
    interface Celular {
        boolean disponivel();
        boolean tentar(List<JSONObject> mensagens, int maxTokens, double temperatura, Pedacos saida);
        /** O erro do último pedido ("" se deu certo). */
        default String erro() { return LlmLocal.ultimoErro; }
    }

    static Celular celular = new Celular() {
        public boolean disponivel() { return LlmLocal.disponivel(); }
        public boolean tentar(List<JSONObject> m, int max, double t, Pedacos s) { return LlmLocal.tentar(m, max, t, s); }
    };

    // ---------------------------------------------------------------- cancelar
    /** A conexão aberta agora por cada thread (a da API ou a do celular). Chave fraca: thread que acabou sai sozinha. */
    private static final java.util.Map<Thread, HttpURLConnection> ABERTAS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    static void abriu(HttpURLConnection c) { ABERTAS.put(Thread.currentThread(), c); }

    static void fechou(HttpURLConnection c) { ABERTAS.remove(Thread.currentThread(), c); }

    /** Quem esperava desistiu (45 s sem resposta, fala cortada, "para" ou prazo do agente): fecha a conexão daquela thread
     *  e a marca como interrompida. Assim a Luna ou o modelo do celular não ficam presos num pedido que ninguém vai ouvir,
     *  e a falha do fechamento não conta como a API fora do ar. */
    public static void cancelar(Thread t) {
        if (t == null) return;
        t.interrupt();
        HttpURLConnection c = ABERTAS.remove(t);
        if (c != null) try { c.disconnect(); } catch (RuntimeException e) { /* já fechada */ }
    }

    /** A thread atual foi cancelada? */
    static boolean cancelada() { return Thread.currentThread().isInterrupted(); }

    /** Log do Android (fora do celular, nos testes, vai para a saída de erro). */
    static void log(String m) { try { android.util.Log.i("Conversa", m); } catch (Throwable t) { System.err.println("Conversa: " + m); } }

    /** Relógio da queda (os testes avançam). */
    static java.util.function.LongSupplier relogio = System::currentTimeMillis;

    /** Caracteres por token, por baixo, no português (Qwen): para estimar o que cabe no contexto do celular. */
    static final double CARACTERES_POR_TOKEN = 2.8;  // medido com o tokenizador do Qwen: o prompt da Safira dá 3,2

    /** Tokens que a pergunta ao celular pode ter, por mais que caiba: prompt maior demora demais para o celular ler. */
    static final int ORCAMENTO_CELULAR_TOKENS = 1800;

    /** Quantos caracteres cabem no pedido ao celular deixando {@code maxTokens} para a resposta. */
    static int limiteCelular(int maxTokens, double fator) {
        int tokens = Math.min(ModeloLocal.CONTEXTO - maxTokens - 96, ORCAMENTO_CELULAR_TOKENS);
        return (int) (tokens * fator * CARACTERES_POR_TOKEN);
    }

    /** O que cabe no contexto do modelo do celular ({@link ModeloLocal#CONTEXTO} tokens) deixando lugar para a resposta:
     *  mensagens montadas para a API passam disso e o llama-server recusa. Tira primeiro as trocas mais antigas; se ainda
     *  não couber, corta o meio do sistema (fica o começo, a personalidade, e o fim, as regras de fala); por último o
     *  começo da pergunta. Não muda a lista recebida. */
    static List<JSONObject> caberNoCelular(List<JSONObject> mensagens, int maxTokens) { return caberNoCelular(mensagens, maxTokens, 1.0); }

    /** {@code fator} < 1: corta mais (segunda tentativa, quando o servidor disse que não coube). */
    static List<JSONObject> caberNoCelular(List<JSONObject> mensagens, int maxTokens, double fator) {
        int limite = limiteCelular(maxTokens, fator);
        int total = 0;
        for (JSONObject m : mensagens) total += m.optString("content").length();
        if (total <= limite || mensagens.isEmpty()) return mensagens;
        List<JSONObject> out = new ArrayList<>(mensagens);
        int inicio = "system".equals(out.get(0).optString("role")) ? 1 : 0;
        while (total > limite && out.size() - inicio > 1) total -= out.remove(inicio).optString("content").length();
        if (total > limite && inicio == 1) {
            String sis = out.get(0).optString("content");
            int fica = Math.max(800, sis.length() - (total - limite)), fim = Math.min(700, fica / 2);
            if (fica < sis.length()) {
                String novo = sis.substring(0, fica - fim - 1) + "\n" + sis.substring(sis.length() - fim);
                total += novo.length() - sis.length();
                out.set(0, msg("system", novo));
            }
        }
        if (total > limite) {
            String ult = out.get(out.size() - 1).optString("content");
            int fica = Math.max(200, ult.length() - (total - limite));
            if (fica < ult.length()) out.set(out.size() - 1, msg(out.get(out.size() - 1).optString("role"), ult.substring(ult.length() - fica)));
        }
        return out;
    }

    // ---------------------------------------------------------------- API fora do ar
    /** A API caiu (sem rede, tempo esgotado, erro 5xx ou limite 429)? Por alguns minutos a conversa vai direto ao
     *  modelo do celular, sem esperar a API falhar de novo a cada pergunta. Erro de configuração (chave errada, 4xx)
     *  não conta: ali o modelo do celular responde, mas a API é tentada de novo na próxima. */
    static final class Queda {
        static final long PRIMEIRA_MS = 2 * 60_000L, MAXIMA_MS = 10 * 60_000L, MINIMA_429_MS = 30_000L;
        private String url = "";
        private long ate = 0;
        private int seguidas = 0;
        private boolean avisou = false;

        synchronized boolean ativa(String u, long agora) { return u != null && u.equals(url) && agora < ate; }

        synchronized void falhou(String u, String falha, long agora) {
            if (u == null || !contaComoQueda(falha)) return;
            if (!u.equals(url)) { url = u; seguidas = 0; avisou = false; }
            seguidas++;
            long d = Math.min(MAXIMA_MS, PRIMEIRA_MS << Math.min(seguidas - 1, 3));  // 2, 4, 8 e depois 10 min
            int espera = Provedor.segundosDeEspera(falha);
            if (falha.startsWith("HTTP 429")) d = Math.max(MINIMA_429_MS, espera * 1000L);  // limite por minuto: o tempo que ela pediu
            ate = agora + d;
        }

        synchronized void deuCerto(String u) { if (u != null && u.equals(url)) { ate = 0; seguidas = 0; avisou = false; } }

        synchronized void limpar() { url = ""; ate = 0; seguidas = 0; avisou = false; }

        /** Avisar agora que ela vai pelo modelo do celular? Só a primeira vez, até a API voltar a responder. */
        synchronized boolean avisar(String u) {
            if (u == null) return false;
            if (!u.equals(url)) { url = u; ate = 0; seguidas = 0; avisou = false; }
            if (avisou) return false;
            avisou = true;
            return true;
        }
    }

    static final Queda QUEDA = new Queda();

    /** API trocada ou salva de novo na tela: tenta ela já na próxima pergunta. */
    public static void esquecerQueda() { QUEDA.limpar(); }

    /** Falha que mostra a API fora do ar (e não um erro de configuração ou uma resposta cortada). */
    static boolean contaComoQueda(String falha) {
        if (falha == null || Provedor.ehParcial(falha) || Provedor.ehFiltro(falha) || falha.startsWith("a resposta veio sem texto")) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^HTTP (\\d{3})").matcher(falha);
        if (m.find()) { int c = Integer.parseInt(m.group(1)); return c >= 500 || c == 429 || c == 408; }
        return !falha.startsWith("endereço da API inválido");  // sem rede, servidor fora, tempo esgotado
    }

    /** Pular a API agora: ela caiu há pouco e o modelo do celular pode responder no lugar. */
    static boolean pularApi(Provedor api) {
        if (!QUEDA.ativa(api.url, relogio.getAsLong()) || !celular.disponivel()) return false;
        log("API " + api.rotulo() + " fora do ar há pouco: direto ao modelo do celular");
        return true;
    }

    /** Anota o resultado de um pedido à API (para saber se ela caiu). */
    static void anotar(Provedor api, String falha) {
        if (falha == null) QUEDA.deuCerto(api.url);
        else QUEDA.falhou(api.url, falha, relogio.getAsLong());
    }

    private static void responder(List<JSONObject> mensagens, boolean complexa, Pedacos saida,
                                  java.util.function.Supplier<List<JSONObject>> paraCelular) {
        responder(Provedor.de(prefs()), usaApi(complexa), mensagens, paraCelular, saida);
    }

    /** Quando o provedor barrou pelo filtro dele: quem barrou, o sinal que ele mandou e o texto da recusa, se veio. */
    static String avisoFiltro(Provedor api, String falha) {
        String r = api.rotulo();
        String quem = r.isEmpty() || r.contains("://") ? "a API" : "a " + r;
        String detalhe = falha.substring(falha.indexOf(Provedor.FILTRO) + Provedor.FILTRO.length()).trim();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\(([^)]*)\\)(?::\\s*\"(.*)\")?$", java.util.regex.Pattern.DOTALL).matcher(detalhe);
        boolean achou = m.find();
        String sinal = achou ? m.group(1) : "", texto = achou && m.group(2) != null ? m.group(2) : "";
        return (Provedor.ehParcial(falha) ? " (cortado) " : "") + "Quem barrou foi " + quem + ", pelo filtro de conteúdo dela, não o app"
                + (sinal.isEmpty() ? "" : " (sinal: " + sinal + ")") + "." + (texto.isEmpty() ? "" : " Resposta dela: \"" + texto + "\"");
    }

    /** O que ela diz uma vez quando a API não respondeu e o modelo do celular vai no lugar. */
    static String avisoReserva(Provedor api, String falha) {
        String r = api.rotulo();
        String quem = r.isEmpty() || r.contains("://") ? "A API" : "A " + r;
        if (falha != null && falha.startsWith("HTTP 429")) return quem + " pediu um tempo, então vou pelo modelo do celular. ";
        if (falha == null || contaComoQueda(falha)) return quem + " não respondeu, então vou pelo modelo do celular. ";
        return quem + " deu erro, então vou pelo modelo do celular. ";
    }

    static void responder(Provedor api, boolean querApi, List<JSONObject> mensagens,
                          java.util.function.Supplier<List<JSONObject>> paraCelular, Pedacos saida) {
        String erroApi = null, falhaApi = null;
        boolean pulou = querApi && pularApi(api);
        if (querApi && !pulou) {
            String falha = api.conversar(mensagens, 1024, 0.7, saida);
            if (falha != null && cancelada()) return;  // ninguém espera mais: nem anota queda nem vai ao celular
            anotar(api, falha);
            if (falha == null) { ultimo = "api:" + api.rotulo(); return; }
            if (Provedor.ehFiltro(falha)) {  // barrado pelo próprio provedor: o app não filtra nada, então diz de onde veio
                ultimo = "api:" + api.rotulo();
                log("API " + api.rotulo() + ": " + falha);
                saida.pedaco(avisoFiltro(api, falha));
                return;
            }
            if (Provedor.ehParcial(falha)) {  // o texto já saiu pela metade: não troca de modelo (repetiria) e avisa que está cortado
                ultimo = "api:" + api.rotulo();
                log("API " + api.rotulo() + ": " + falha);
                saida.pedaco(" (resposta incompleta)");
                return;
            }
            falhaApi = falha;
            erroApi = "Erro da API " + api.rotulo() + ": " + falha;
        }
        if (cancelada()) return;
        if (celular.disponivel()) {
            ultimo = "1_5b";
            // o aviso sai junto do primeiro pedaço do celular (se ele também falhar, não diz que vai por ele)
            String aviso = pulou || erroApi != null ? avisoReserva(api, falhaApi) : null;
            boolean[] primeiro = {true};
            Pedacos comAviso = aviso == null ? saida : t -> {
                if (primeiro[0]) { primeiro[0] = false; if (QUEDA.avisar(api.url)) saida.pedaco(aviso); }
                saida.pedaco(t);
            };
            List<JSONObject> curtas = paraCelular.get();
            boolean ok = celular.tentar(curtas, 120, 0.7, comAviso);
            if (!ok && !cancelada() && LlmLocal.estourouContexto(celular.erro())) {  // não coube: corta pela metade e tenta de novo
                log("modelo do celular: o pedido não coube (" + celular.erro() + "); tentando mais curto");
                ok = celular.tentar(caberNoCelular(curtas, 120, 0.5), 120, 0.7, comAviso);
            }
            if (!ok && !cancelada())
                saida.pedaco((erroApi != null ? "A API não respondeu e não consegui falar com o modelo do celular: "
                        : "Não consegui falar com o modelo do celular: ") + LlmLocal.motivo(celular.erro()) + ".");
            return;
        }
        ultimo = "erro";
        int espera = erroApi == null || !erroApi.contains("HTTP 429") ? 0 : Provedor.segundosDeEspera(erroApi.substring(erroApi.indexOf("HTTP 429")));
        saida.pedaco(espera > 0 ? "A API pediu um tempo: chegou no limite de pedidos por minuto. Me pergunta de novo daqui a " + Math.max(espera, 10) + " segundos." :
                erroApi != null ? "Não consegui falar com a API." :
                ModeloLocal.avisoSemResposta() != null ? ModeloLocal.avisoSemResposta() :
                "Escolha uma API ou baixe o modelo do celular na tela do Jarvis para eu conseguir conversar.");
    }

    /** Só para os testes: responde no lugar da API. */
    static java.util.function.Function<List<JSONObject>, String> apiTeste;

    /** Resposta inteira (sem falar em trechos), para resumos e rascunhos. Usa a API da conversa e, se ela falhar,
     *  o modelo do celular. null se nenhum dos dois respondeu. */
    public static String completar(List<JSONObject> mensagens, int maxTokens) {
        if (apiTeste != null) return apiTeste.apply(mensagens);
        if (Armazem.contexto() == null) return null;
        Provedor api = Provedor.de(prefs());
        StringBuilder sb = new StringBuilder();
        if (api.pronto() && !pularApi(api)) {
            String falha = api.conversar(mensagens, maxTokens, 0.3, sb::append);
            if (falha != null && cancelada()) return null;
            anotar(api, falha);
            if (falha == null && sb.toString().trim().length() > 0) return sb.toString().trim();
            sb.setLength(0);
        }
        if (celular.disponivel() && celular.tentar(caberNoCelular(mensagens, maxTokens), maxTokens, 0.3, sb::append) && sb.toString().trim().length() > 0)
            return sb.toString().trim();
        return null;
    }

    /** Quanto um pedido de fundo (lembranças, resumo) espera a API ficar livre antes de desistir. */
    static final long FUNDO_ESPERA_MS = 30_000L;

    /** Pedido de fundo (guardar lembranças, resumir o histórico): nunca disputa a API com a conversa ou o agente de
     *  tela. Espera não haver outro pedido no ar (até {@link #FUNDO_ESPERA_MS}); com a API fora do ar ou no limite, não
     *  pede nada (nem ao celular, que tem uma vaga só e é da conversa). null se não pediu ou não deu. */
    public static String completarDeFundo(List<JSONObject> mensagens, int maxTokens) {
        if (apiTeste != null) return apiTeste.apply(mensagens);
        if (Armazem.contexto() == null) return null;
        Provedor api = Provedor.de(prefs());
        if (!api.pronto()) return null;
        long fim = System.currentTimeMillis() + FUNDO_ESPERA_MS;
        while (Provedor.EM_VOO.get() > 0) {
            if (System.currentTimeMillis() > fim) return null;
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        if (QUEDA.ativa(api.url, relogio.getAsLong())) return null;
        StringBuilder sb = new StringBuilder();
        String falha = api.conversar(mensagens, maxTokens, 0.3, sb::append);
        if (falha != null && cancelada()) return null;
        anotar(api, falha);
        return falha == null && sb.toString().trim().length() > 0 ? sb.toString().trim() : null;
    }

    /** Espera máxima (s) que o agente de tela aceita quando a API pede um tempo (HTTP 429); mais que isso, desiste. */
    static final int ESPERA_429_MAX = 20;

    /** Uma pergunta do agente à API: se ela responder 429 (limite por minuto), espera o que ela pediu (até
     *  {@link #ESPERA_429_MAX} s) e tenta mais uma vez. null se não deu. */
    static String completarComEspera(Provedor api, List<JSONObject> mensagens, double temperatura) {
        for (int tentativa = 0; tentativa < 2; tentativa++) {
            StringBuilder sb = new StringBuilder();
            String falha = api.conversar(mensagens, 400, temperatura, sb::append);
            if (falha != null && cancelada()) return null;
            if (falha == null || !falha.startsWith("HTTP 429")) anotar(api, falha);  // 429 aqui: ela espera e tenta de novo
            if (falha == null && sb.toString().trim().length() > 0) return sb.toString().trim();
            int espera = Provedor.segundosDeEspera(falha);
            log("agente: API " + api.rotulo() + ": " + Texto.cortar(String.valueOf(falha), 120));
            if (espera <= 0 || espera > ESPERA_429_MAX || tentativa == 1) { if (espera > 0) anotar(api, falha); return null; }
            try { Thread.sleep(espera * 1000L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        return null;
    }

    /** O modelo do agente de tela: sistema + um pedido (com a imagem da tela, se vier). Usa a API da conversa;
     *  sem imagem, o modelo do celular responde se a API falhar. Com imagem só vale a API (e só nos formatos
     *  OpenAI e Anthropic). null se ninguém respondeu. */
    public static String completarAgente(String sistema, String usuario, String imagemJpegB64) {
        List<JSONObject> mensagens = new ArrayList<>();
        mensagens.add(msg("system", sistema));
        if (imagemJpegB64 == null) {
            mensagens.add(msg("user", usuario));
            if (apiTeste != null) return apiTeste.apply(mensagens);
            if (Armazem.contexto() == null) return null;
            Provedor api = Provedor.de(prefs());
            if (api.pronto() && !pularApi(api)) {
                String r = completarComEspera(api, mensagens, 0.3);
                if (r != null) return r;
            }
            StringBuilder sb = new StringBuilder();
            return celular.disponivel() && celular.tentar(caberNoCelular(mensagens, 400), 400, 0.3, sb::append) && sb.toString().trim().length() > 0 ? sb.toString().trim() : null;
        }
        if (apiTeste != null) { mensagens.add(msg("user", usuario)); return apiTeste.apply(mensagens); }
        if (Armazem.contexto() == null) return null;
        Provedor api = Provedor.de(prefs());
        if (!api.pronto()) return null;
        try {
            mensagens.add(new JSONObject().put("role", "user").put("content", partesComImagem(api, usuario, imagemJpegB64)));
        } catch (org.json.JSONException e) { return null; }
        if (mensagens.get(1).opt("content") == null) return null;
        return completarComEspera(api, mensagens, 0.2);
    }

    /** O conteúdo "texto + imagem" no formato do provedor; null se o formato não aceita imagem. */
    static JSONArray partesComImagem(Provedor api, String texto, String jpegB64) throws org.json.JSONException {
        int f = Provedor.formato(Provedor.enderecoChat(api.url));
        JSONArray partes = new JSONArray();
        if (f == Provedor.OPENAI) {
            partes.put(new JSONObject().put("type", "text").put("text", texto));
            partes.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + jpegB64)));
            return partes;
        }
        if (f == Provedor.ANTHROPIC) {
            partes.put(new JSONObject().put("type", "image").put("source",
                    new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", jpegB64)));
            partes.put(new JSONObject().put("type", "text").put("text", texto));
            return partes;
        }
        return null;
    }
}
