package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Memórias de execução (pedido do Jorge 26/12): os caminhos que a Safira sabe fazer, num lugar só, para o cartão do app e
 * para os pedidos por voz ("Safira, cria um caminho...", "muda o passo 2 da playlist de rock para...", "apaga o caminho X").
 *
 * Junta as duas memórias que já existiam: os padrões ({@link Padroes}: os prontos, os da autoanálise e os do Jorge, que
 * rodam sem IA) e os caminhos que o agente de tela aprendeu ({@link Caminhos}). O que o Jorge cria ou edita vira padrão
 * dele ({@link Padroes#ORIGEM_JORGE}), que vale por cima: roda antes do agente, a autoanálise não troca nem recria um que
 * ele editou ou apagou. Editar um caminho aprendido o transforma num padrão dele (e o aprendido sai da lista).
 *
 * Os passos são escritos um por linha, num jeito simples que serve também para a voz:
 * "abre o app Brave", "site music.youtube.com no Brave", "esperar rock", "tocar Biblioteca", "digitar furadeira",
 * "enter", "rolar baixo", "voltar", "tela inicial". "talvez" no começo = pode faltar; "(espera 15s)" no fim = quanto
 * esperar; "(só se eu falar: toca, ouvir)" no fim = só roda se o pedido tiver uma dessas palavras.
 */
public final class MemoriaExecucao {
    private MemoriaExecucao() { }

    public static final String ORIGEM_APRENDIDO = "aprendido";
    static final int MAX_PASSOS = 30;
    static final String PRONTO_JORGE = "Pronto, fiz do jeito que você me ensinou.";

    /** Explicação curta do jeito de escrever os passos (cartão e respostas de erro). */
    public static final String AJUDA = "Um passo por linha: abre o app Brave · site music.youtube.com no Brave · esperar rock · tocar Biblioteca · "
            + "digitar furadeira · enter · rolar baixo · voltar · tela inicial. \"talvez\" no começo = pode faltar. "
            + "\"(espera 15s)\" no fim = quanto esperar. \"(só se eu falar: toca, ouvir)\" = só com essas palavras no pedido.";

    // ------------------------------------------------------------------ itens do cartão
    public static final class Item {
        /** "p:id" (padrão) ou "c:pedido" (caminho aprendido pelo agente). */
        public final String chave, nome, gatilhos, origem;
        public final List<String> passos;
        public final int usos;
        /** Pronto que o Jorge editou: dá para voltar ao original. */
        public final boolean temOriginal;
        Item(String chave, String nome, String gatilhos, String origem, List<String> passos, int usos, boolean temOriginal) {
            this.chave = chave; this.nome = nome; this.gatilhos = gatilhos; this.origem = origem; this.passos = passos;
            this.usos = usos; this.temOriginal = temOriginal;
        }
        public String origemTexto() {
            switch (origem) {
                case Padroes.ORIGEM_FIXO: return "veio pronto";
                case Padroes.ORIGEM_AUTO: return "autoanálise";
                case Padroes.ORIGEM_JORGE: return temOriginal ? "você editou" : "você";
                default: return "aprendido";
            }
        }
        public boolean padrao() { return chave.startsWith("p:"); }
        /** Passos numerados, em uma linha (para falar). */
        public String roteiro() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < passos.size(); i++) sb.append(i == 0 ? "" : "; ").append(i + 1).append(". ").append(passos.get(i));
            return sb.toString();
        }
    }

    /** Os do Jorge, os da autoanálise, os prontos e, por último, os aprendidos pelo agente. */
    public static List<Item> todos() {
        List<Item> out = new ArrayList<>();
        for (Padroes.Padrao p : Padroes.todos()) out.add(item(p));
        for (Caminhos.Caminho c : Caminhos.todos()) out.add(item(c));
        return out;
    }

    public static Item item(String chave) {
        if (chave == null) return null;
        for (Item i : todos()) if (i.chave.equals(chave)) return i;
        return null;
    }

    static Item item(Padroes.Padrao p) {
        List<String> g = new ArrayList<>();
        for (Set<String> s : p.gatilhos) g.add(String.join(" ", new TreeSet<>(s)));
        List<String> ls = new ArrayList<>();
        for (Padroes.Passo s : p.passos) ls.add(linha(s));
        return new Item("p:" + p.id, p.nome, String.join(", ", g), p.origem, ls, 0, p.doJorge() && Padroes.embutido(p.id) != null);
    }

    static Item item(Caminhos.Caminho c) {
        List<String> ls = new ArrayList<>();
        for (Caminhos.Passo s : c.passos) ls.add(linha(s));
        return new Item("c:" + c.pedido, c.pedido, String.join(" ", new TreeSet<>(Padroes.palavras(c.pedido))), ORIGEM_APRENDIDO, ls, c.usos, false);
    }

    // ------------------------------------------------------------------ passo <-> linha
    /** O passo de um padrão escrito do jeito que o cartão mostra e a voz entende. */
    static String linha(Padroes.Passo s) {
        String b;
        switch (s.acao) {
            case "url": b = "site " + s.valor.replaceFirst("^https?://", "") + (s.alvo.isEmpty() ? "" : " no " + s.alvo); break;
            case "app": b = "abre o app " + s.alvo; break;
            case "esperar": b = "esperar " + s.alvo.replace("|", " ou "); break;
            case "tocar": b = "tocar " + s.alvo.replace("|", " ou "); break;
            case "digitar": b = "digitar " + s.valor; break;
            case "enter": b = "enter"; break;
            case "rolar": b = "rolar " + (s.valor.isEmpty() ? "baixo" : s.valor); break;
            case "voltar": b = "voltar"; break;
            case "inicio": b = "tela inicial"; break;
            default: b = "(" + s.acao + ")";
        }
        if (s.opcional) b = "talvez " + b;
        if (s.ms > 0) b += " (espera " + Math.max(1, Math.round(s.ms / 1000.0)) + "s)";
        if (!s.se.isEmpty()) b += " (só se eu falar: " + s.se.replace("|", ", ") + ")";
        return b;
    }

    /** O passo de um caminho aprendido. O que só a IA faz fica entre parênteses (não dá para salvar como passo fixo). */
    static String linha(Caminhos.Passo s) {
        switch (s.acao) {
            case Acao.ABRIR_APP: return "abre o app " + s.app;
            case Acao.TOCAR: return s.texto.isEmpty() ? "(tocar no campo de texto)" : "tocar " + s.texto;
            case Acao.SEGURAR: return "(segurar " + s.texto + ")";
            case Acao.DIGITAR:
                if (s.lacuna) return "(digitar o que o pedido diz)";
                return s.digitado.isEmpty() ? "(digitar o texto)" : "digitar " + s.digitado;
            case Acao.ENTER: return "enter";
            case Acao.ROLAR: return "rolar " + (s.direcao.isEmpty() ? "baixo" : s.direcao);
            case Acao.VOLTAR: return "voltar";
            case Acao.INICIO: return "tela inicial";
            default: return "(o modelo decide olhando a tela)";
        }
    }

    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern NUMERO_INICIO = Pattern.compile("^\\s*(?:passo\\s+)?\\d+\\s*[.):\\-]\\s*", CI);
    private static final Pattern SE_FIM = Pattern.compile("\\s*\\(\\s*s[oó] se (?:eu )?(?:falar|disser|pedir)\\s*:?\\s*([^)]*)\\)\\s*$", CI);
    private static final Pattern ESPERA_FIM = Pattern.compile("\\s*\\(\\s*(?:espera|esperar|até|ate)\\s+(\\d+)\\s*(?:s|seg\\w*)\\s*\\)\\s*$", CI);
    private static final Pattern TALVEZ = Pattern.compile("^(?:talvez|se der|se tiver|opcional)[\\s,:]+", CI);
    private static final Pattern P_ENTER = Pattern.compile("^(?:(?:aperta|aperte|apertar|da|dar|tecla)\\s+(?:o\\s+|um\\s+)?)?enter$");
    private static final Pattern P_VOLTAR = Pattern.compile("^(?:volta|volte|voltar)(?:\\s+(?:uma tela|pra tras|para tras|atras))?$");
    private static final Pattern P_INICIO = Pattern.compile("^(?:(?:vai|va|ir|volta|voltar)\\s+(?:pra|para|pro)\\s+(?:a\\s+)?)?(?:tela inicial|inicio|home)$");
    private static final Pattern P_ROLAR = Pattern.compile("^(?:rola|role|rolar|desliza|deslize|deslizar)(?:\\s+(?:a\\s+tela\\s+)?(?:pra|para|pro)?\\s*(baixo|cima))?$|^(desce|desca|descer)(?:\\s+a\\s+tela)?$|^(sobe|suba|subir)(?:\\s+a\\s+tela)?$");
    private static final Pattern P_SITE = Pattern.compile("^(?:site|(?:abre|abra|abrir|abri)\\s+(?:o\\s+)?site|(?:entra|entre|entrar|vai|va|ir)\\s+(?:no|na|em|pro|pra)\\s+(?:site\\s+)?)\\s*");
    private static final Pattern P_APP = Pattern.compile("^(?:app|aplicativo|(?:abre|abra|abrir|abri)(?:\\s+(?:o|a))?(?:\\s+(?:app|aplicativo))?)\\s+");
    private static final Pattern P_ESPERAR = Pattern.compile("^(?:espera|espere|esperar|aguarda|aguarde|aguardar)\\s+(?:(?:ate\\s+)?aparecer\\s+|(?:o|a)\\s+)?");
    private static final Pattern P_TOCAR = Pattern.compile("^(?:toca|toque|tocar|clica|clique|clicar|aperta|aperte|apertar|seleciona|selecione|selecionar|escolhe|escolha|escolher)\\s+(?:(?:em|no|na|nos|nas|o|a)\\s+)?");
    private static final Pattern P_DIGITAR = Pattern.compile("^(?:digita|digite|digitar|escreve|escreva|escrever)\\s+");
    private static final Pattern NO_NAVEGADOR = Pattern.compile("^(.+?)\\s+(?:no|na|pelo|pela|em)\\s+(?:o\\s+)?(\\S.*)$");

    /** Entende uma linha (do cartão ou falada). null se não é um passo que dá para fazer sem IA. */
    static Padroes.Passo passo(String linha) {
        if (linha == null) return null;
        String l = NUMERO_INICIO.matcher(linha.trim()).replaceFirst("").trim();
        l = l.replaceAll("^[\"'“”]+|[\\s.;,\"'“”]+$", "").trim();
        if (l.isEmpty() || l.startsWith("(")) return null;
        String se = "";
        long ms = 0;
        for (int k = 0; k < 2; k++) {
            Matcher m = SE_FIM.matcher(l);
            if (m.find()) {
                List<String> ws = new ArrayList<>();
                for (String w : m.group(1).split("\\s*(?:,|\\||\\bou\\b)\\s*")) { String n = Texto.normalizar(w); if (!n.isEmpty()) ws.add(n); }
                se = String.join("|", ws); l = l.substring(0, m.start()).trim();
            }
            m = ESPERA_FIM.matcher(l);
            if (m.find()) { ms = Math.min(120, Long.parseLong(m.group(1))) * 1000; l = l.substring(0, m.start()).trim(); }
        }
        boolean opcional = false;
        Matcher t = TALVEZ.matcher(l);
        if (t.find()) { opcional = true; l = l.substring(t.end()).trim(); }
        if (l.isEmpty()) return null;
        // os verbos casam sem acento e em minúsculas; o resto (texto, endereço) vem da linha original quando dá
        String n = Texto.semAcento(l).replaceAll("\\s+", " ").trim();
        boolean mesmoTamanho = n.length() == l.length();
        String acao = null, alvo = "", valor = "";
        Matcher m;
        if (P_ENTER.matcher(n).matches()) acao = "enter";
        else if (P_VOLTAR.matcher(n).matches()) acao = "voltar";
        else if (P_INICIO.matcher(n).matches()) acao = "inicio";
        else if ((m = P_ROLAR.matcher(n)).matches()) { acao = "rolar"; valor = m.group(3) != null || "cima".equals(m.group(1)) ? "cima" : "baixo"; }
        else if ((m = P_SITE.matcher(n)).find() && m.end() < n.length()) {
            String[] u = site(resto(l, n, m.end(), mesmoTamanho));
            if (u == null) return null;
            acao = "url"; valor = u[0]; alvo = u[1];
        } else if ((m = P_DIGITAR.matcher(n)).find()) {
            acao = "digitar"; valor = resto(l, n, m.end(), mesmoTamanho).replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
            if (valor.isEmpty() || valor.startsWith("(")) return null;
        } else if ((m = P_ESPERAR.matcher(n)).find()) {
            acao = "esperar"; alvo = alternativas(resto(l, n, m.end(), mesmoTamanho));
        } else if ((m = P_TOCAR.matcher(n)).find()) {
            acao = "tocar"; alvo = alternativas(resto(l, n, m.end(), mesmoTamanho));
        } else if ((m = P_APP.matcher(n)).find()) {
            String r = resto(l, n, m.end(), mesmoTamanho).trim();
            String[] u = site(r);  // "abre music.youtube.com" ou "abre o YouTube Music no Brave": é site
            if (u != null) { acao = "url"; valor = u[0]; alvo = u[1]; }
            else { acao = "app"; alvo = r.replaceAll("^(?:o|a)\\s+", ""); }
        }
        if (acao == null) return null;
        if (("esperar".equals(acao) || "tocar".equals(acao) || "app".equals(acao)) && alvo.trim().isEmpty()) return null;
        return new Padroes.Passo(acao, alvo, valor, opcional, se, ms);
    }

    private static String resto(String original, String normal, int fim, boolean mesmoTamanho) {
        return (mesmoTamanho ? original.substring(fim) : normal.substring(fim)).trim();
    }

    /** "rock ou Rock Clássico" -> "rock|Rock Clássico". */
    private static String alternativas(String s) {
        List<String> out = new ArrayList<>();
        for (String a : s.split("\\s*\\|\\s*|\\s+ou\\s+")) {
            a = a.replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
            if (!a.isEmpty()) out.add(a);
        }
        return String.join("|", out);
    }

    /** {endereço, navegador} se o texto é um site ("music.youtube.com no Brave", "o YouTube Music no Brave"); senão null. */
    static String[] site(String s) {
        if (s == null) return null;
        s = s.trim().replaceAll("^(?:o|a)\\s+", "");
        String nav = "", end = s;
        Matcher m = NO_NAVEGADOR.matcher(s);
        if (m.matches() && Abertura.NAVEGADORES.containsKey(Texto.normalizar(m.group(2)))) { end = m.group(1).trim(); nav = m.group(2).trim(); }
        String e = end.toLowerCase(Locale.ROOT).replaceAll("\\s+ponto\\s+", ".").replaceAll("\\s+barra\\s+", "/");
        if (Caminhos.ENDERECO.matcher(e).matches()) return new String[]{e.matches("^https?://.*") ? e : "https://" + e, nav};
        String conhecido = Abertura.SITES.get(Texto.normalizar(end));
        if (conhecido != null && !nav.isEmpty()) return new String[]{conhecido, nav};
        return null;
    }

    // ------------------------------------------------------------------ salvar, apagar
    /** Gatilhos escritos ("playlist rock, lista rock"): cada um vira o conjunto de palavras que o pedido tem que ter. */
    static List<Set<String>> gatilhos(String texto) {
        List<Set<String>> out = new ArrayList<>();
        if (texto == null) return out;
        for (String g : texto.split("\\s*(?:[,;\\n]|\\bou\\b)\\s*")) {
            Set<String> s = Padroes.palavras(g);
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    /**
     * Salva o caminho do cartão: {@code chave} null = novo; de um padrão = troca ele; de um caminho aprendido = vira padrão do
     * Jorge e o aprendido sai. Devolve null se salvou, ou o que está errado.
     */
    public static String salvar(String chave, String nome, String gatilhos, String passos) {
        List<String> linhas = new ArrayList<>();
        for (String l : (passos == null ? "" : passos).split("\\r?\\n")) if (!l.trim().isEmpty()) linhas.add(l.trim());
        List<Padroes.Passo> ps = new ArrayList<>();
        for (int i = 0; i < linhas.size(); i++) {
            Padroes.Passo p = passo(linhas.get(i));
            if (p == null) return linhas.get(i).trim().startsWith("(")
                    ? "O passo " + (i + 1) + " " + linhas.get(i) + " só a IA faz, porque muda a cada vez. Troque por um passo fixo ou tire a linha."
                    : "Não entendi o passo " + (i + 1) + ": \"" + linhas.get(i) + "\". " + AJUDA;
            ps.add(p);
        }
        return salvar(chave, nome, gatilhos(gatilhos), ps);
    }

    static String salvar(String chave, String nome, List<Set<String>> gs, List<Padroes.Passo> ps) {
        nome = nome == null ? "" : nome.trim();
        if (gs.isEmpty()) gs = gatilhos(nome);
        if (nome.isEmpty() && !gs.isEmpty()) nome = String.join(" ", new TreeSet<>(gs.get(0)));
        if (nome.isEmpty()) return "Dê um nome ao caminho (por exemplo: playlist de rock).";
        if (gs.isEmpty()) return "O gatilho precisa de palavras que digam o objetivo, como \"playlist rock\".";
        if (ps.isEmpty()) return "Ponha pelo menos um passo. " + AJUDA;
        if (ps.size() > MAX_PASSOS) return "No máximo " + MAX_PASSOS + " passos.";
        Padroes.Padrao velho = null;
        String pedidoAprendido = null;
        if (chave != null && chave.startsWith("p:")) {
            String id = chave.substring(2);
            for (Padroes.Padrao p : Padroes.todos()) if (p.id.equals(id)) { velho = p; break; }
            if (velho == null) velho = Padroes.embutido(id);
        } else if (chave != null && chave.startsWith("c:")) pedidoAprendido = chave.substring(2);
        String id = velho != null ? velho.id : novoId(gs.get(0));
        for (Padroes.Padrao p : Padroes.todos()) {
            if (p.id.equals(id)) continue;
            for (Set<String> g : gs) if (p.gatilhos.contains(g))
                return "O gatilho \"" + String.join(" ", new TreeSet<>(g)) + "\" já é do caminho " + p.nome + ". Mude esse ou use outras palavras.";
        }
        String conferir = velho == null ? "" : velho.conferir;
        if (!conferir.isEmpty() && !menciona(ps, conferir)) conferir = "";  // mudou o destino: a conferência antiga não vale mais
        String pronto = velho == null ? PRONTO_JORGE : velho.pronto;
        Padroes.Padrao novo = new Padroes.Padrao(id, nome, conferir, pronto, true);
        novo.gatilhos.addAll(gs);
        novo.passos.addAll(ps);
        if (!Padroes.guardarDoJorge(novo)) return "Não consegui guardar.";
        if (pedidoAprendido != null) Caminhos.apagar(pedidoAprendido);
        return null;
    }

    private static boolean menciona(List<Padroes.Passo> ps, String conferir) {
        String c = Texto.normalizar(conferir);
        for (Padroes.Passo p : ps)
            for (String a : (p.alvo + "|" + p.valor).split("\\|")) if (!a.isEmpty() && Texto.normalizar(a).contains(c)) return true;
        return false;
    }

    static String novoId(Set<String> gatilho) {
        String base = ("jorge_" + String.join("_", new TreeSet<>(gatilho))).replaceAll("[^a-z0-9_]", "");
        if (base.length() > 50) base = base.substring(0, 50);
        Set<String> ids = new HashSet<>();
        for (Padroes.Padrao p : Padroes.todos()) ids.add(p.id);
        String id = base;
        for (int i = 2; ids.contains(id); i++) id = base + "_" + i;
        return id;
    }

    /** Apaga do cartão ou por voz. Um padrão apagado não volta pela autoanálise (nem o pronto). */
    public static boolean apagar(String chave) {
        if (chave == null) return false;
        if (chave.startsWith("p:")) return Padroes.apagar(chave.substring(2));
        if (chave.startsWith("c:")) return Caminhos.apagar(chave.substring(2));
        return false;
    }

    /** "Trazer os prontos": os que vieram prontos e foram apagados voltam como vieram. Devolve quantos voltaram. */
    public static int restaurarProntos() {
        int n = 0;
        Set<String> ap = Padroes.apagados();
        for (Padroes.Padrao p : Padroes.embutidos()) if (ap.contains(p.id) && Padroes.restaurar(p.id)) n++;
        return n;
    }

    /** Pronto que o Jorge editou ou apagou: volta como veio. */
    public static boolean restaurar(String chave) { return chave != null && chave.startsWith("p:") && Padroes.restaurar(chave.substring(2)); }

    // ------------------------------------------------------------------ por voz
    private static final Set<String> NAO_NOME = new HashSet<>(Arrays.asList("caminho", "caminhos", "padrao", "padroes", "jeito", "passo", "passos"));

    /** O item que a fala nomeia ("playlist de rock"): todas as palavras dela estão no nome ou nos gatilhos. */
    static Item acharPorNome(String falado) {
        Set<String> w = Padroes.palavras(falado);
        w.removeAll(NAO_NOME);
        if (w.isEmpty()) return null;
        Item melhor = null;
        double nota = 0;
        for (Item i : todos()) {
            Set<String> iw = Padroes.palavras(i.nome + " " + i.gatilhos);
            if (!iw.containsAll(w)) continue;
            double n = w.size() / (double) iw.size();
            if (n > nota) { nota = n; melhor = i; }
        }
        return melhor;
    }

    private static final String NUM = "(\\d+|um|uma|dois|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|primeiro|segundo|terceiro|quarto|quinto|sexto|setimo|oitavo|nono|decimo|ultimo)";
    private static final String PASSO_N = "(?:o\\s+)?(?:passo\\s+(?:numero\\s+)?" + NUM + "|" + NUM + "\\s+passo)";
    private static final String DE = "\\s+(?:(?:d|n)[aoe]s?\\s+)?(?:caminho\\s+)?(?:(?:d|n)[aoe]s?\\s+)?";
    private static final Pattern NOME_INICIO = Pattern.compile("^(?:" + Cerebro.NOMES + "[\\s,]+)+");
    private static final Pattern CORTESIA = Pattern.compile("^(?:(?:por favor|ei|oi|amor|ai)[\\s,]+)+|[\\s,]+(?:por favor|pfv)$");
    static final Pattern LISTAR = Pattern.compile("^(?:(?:quais|que)\\s+(?:sao\\s+)?(?:os\\s+)?(?:caminhos|padroes)|(?:lista|liste|fala|me fala|mostra|me mostra|diz|me diz)\\s+(?:os\\s+|seus\\s+|todos os\\s+)?(?:caminhos|padroes))\\b");
    static final Pattern LER = Pattern.compile("^(?:como (?:e|eh|esta|ta|fica)|le|leia|me fala|me diz|fala)\\s+(?:o\\s+)?(?:caminho|padrao)\\s+(?:(?:d|n)[aoe]s?\\s+|pra\\s+|para\\s+)?(.+)$");
    static final Pattern APAGAR = Pattern.compile("^(?:apaga|apague|apagar|exclui|exclua|remove|remova|deleta|delete|esquece|esqueca|tira|tire)\\s+(?:o\\s+|esse\\s+)?(?:caminho|padrao)\\s+(?:(?:d|n)[aoe]s?\\s+|pra\\s+|para\\s+)?(.+)$");
    static final Pattern TIRAR_PASSO = Pattern.compile("^(?:tira|tire|tirar|remove|remova|apaga|apague|exclui|exclua)\\s+" + PASSO_N + DE + "(.+)$");
    static final Pattern MUDAR_PASSO = Pattern.compile("^(?:muda|mude|mudar|troca|troque|trocar|altera|altere|alterar|substitui|substitua|corrige|corrija)\\s+" + PASSO_N + DE + "(.+)$");
    static final Pattern MUDAR_GATILHO = Pattern.compile("^(?:muda|mude|troca|troque|altera|altere)\\s+o\\s+gatilho" + DE + "(.+)$");
    static final Pattern ACRESCENTAR = Pattern.compile("^(?:acrescenta|acrescente|adiciona|adicione|coloca|coloque|poe|bota|inclui|inclua|junta)\\s+(?:um\\s+|mais\\s+um\\s+|o\\s+)?(?:passo\\s+)?(?:(?:no|ao|pro|na)\\s+(?:fim\\s+d[oa]\\s+)?)caminho\\s+(?:(?:d|n)[aoe]s?\\s+)?(.+)$");
    static final Pattern ACRESCENTAR_NO = Pattern.compile("^(?:n[oa]|pro)\\s+caminho\\s+(?:(?:d|n)[aoe]s?\\s+)?(.+?)[\\s,]+(?:acrescenta|acrescente|adiciona|adicione|coloca|coloque|poe|bota|inclui|inclua)\\s+(?:o\\s+passo\\s+|um\\s+passo\\s+|mais\\s+um\\s+passo\\s+)?(.+)$");
    static final Pattern CRIAR = Pattern.compile("^(?:cria|crie|criar|faz|faca|guarda|guarde|grava|grave|salva|salve|aprende|aprenda|ensina|anota|anote)\\s+(?:(?:um|o|esse|este|novo)\\s+)*caminho\\s+(.+)$");
    /** Separadores dos passos falados: vírgula, "depois", "e depois", "aí" e "e" antes de um verbo de passo. */
    private static final Pattern SEP = Pattern.compile("\\s*(?:[,;]|\\.(?=\\s)|\\s(?:e\\s+)?(?:depois|entao|ai)\\s|\\se\\s(?=(?:abr|entr|toc|toque|clic|apert|digit|escrev|esper|aguard|rol|desc|sob|volt|vai|site|app|selecion|escolh|talvez)))\\s*");
    private static final Pattern NOME_LIGA = Pattern.compile("^(?:chamado|chamada|com o nome|com nome|de nome|que se chama)\\s+|[\\s,:]+(?:que e|e assim|assim|fazendo|que faz)?[\\s,:]*$");

    static int numero(String s) {
        if (s == null) return -1;
        if (s.matches("\\d+")) return Integer.parseInt(s);
        List<String> a = Arrays.asList("", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez");
        List<String> b = Arrays.asList("", "primeiro", "segundo", "terceiro", "quarto", "quinto", "sexto", "setimo", "oitavo", "nono", "decimo");
        if ("uma".equals(s)) return 1;
        if ("duas".equals(s)) return 2;
        if ("ultimo".equals(s)) return Integer.MAX_VALUE;
        int i = a.indexOf(s);
        return i > 0 ? i : b.indexOf(s);
    }

    /** Pedidos por voz que mexem nas memórias de execução. null se a fala não é um deles. */
    public static String comando(String fala) {
        if (fala == null) return null;
        String t = Texto.semAcento(fala).replaceAll("[!?\"“”]", " ").replaceAll("\\s+", " ").trim();
        t = NOME_INICIO.matcher(t).replaceFirst("");
        t = CORTESIA.matcher(t).replaceAll("").replaceAll("[\\s.,]+$", "").trim();
        Matcher m;
        if (LISTAR.matcher(t).find()) return listar();
        if ((m = LER.matcher(t)).matches()) {
            Item i = acharPorNome(m.group(1));
            return i == null ? naoAchei(m.group(1)) : i.nome + ": " + (i.passos.isEmpty() ? "sem passos." : i.roteiro() + ".");
        }
        if ((m = APAGAR.matcher(t)).matches()) {
            Item i = acharPorNome(m.group(1));
            if (i == null) return naoAchei(m.group(1));
            return apagar(i.chave) ? "Pronto, apaguei o caminho " + i.nome + "." : "Não consegui apagar o caminho " + i.nome + ".";
        }
        if ((m = TIRAR_PASSO.matcher(t)).matches()) {
            int n = numero(m.group(1) != null ? m.group(1) : m.group(2));
            Item i = acharPorNome(m.group(3));
            if (i == null) return naoAchei(m.group(3));
            int k = indice(n, i);
            if (k < 0) return "O caminho " + i.nome + " tem " + i.passos.size() + (i.passos.size() == 1 ? " passo." : " passos.");
            if (i.passos.size() == 1) return "Esse é o único passo do caminho " + i.nome + ". Se quiser, peça para apagar o caminho.";
            List<String> ls = new ArrayList<>(i.passos);
            String tirado = ls.remove(k);
            String erro = salvar(i.chave, i.nome, i.gatilhos, String.join("\n", ls));
            return erro != null ? erro : "Pronto, tirei o passo " + (k + 1) + " (" + tirado + ") do caminho " + i.nome + ".";
        }
        if ((m = MUDAR_GATILHO.matcher(t)).matches()) {
            String[] partes = separarPara(m.group(1), false);
            if (partes == null) return "Diga assim: muda o gatilho do caminho X para Y.";
            Item i = acharPorNome(partes[0]);
            String erro = salvar(i.chave, i.nome, partes[1], String.join("\n", i.passos));
            return erro != null ? erro : "Pronto, agora o caminho " + i.nome + " roda quando você falar \"" + partes[1] + "\".";
        }
        if ((m = MUDAR_PASSO.matcher(t)).matches()) {
            int n = numero(m.group(1) != null ? m.group(1) : m.group(2));
            String[] partes = separarPara(m.group(3), true);
            if (partes == null) {
                Item i = acharPorNome(m.group(3).replaceAll("\\s+(?:para|pra|por)\\s+.*$", ""));
                return i == null ? naoAchei(m.group(3)) : "Não entendi o passo novo. " + AJUDA;
            }
            Item i = acharPorNome(partes[0]);
            int k = indice(n, i);
            if (k < 0) return "O caminho " + i.nome + " tem " + i.passos.size() + (i.passos.size() == 1 ? " passo." : " passos.");
            List<String> ls = new ArrayList<>(i.passos);
            String novo = linha(passo(partes[1]));
            ls.set(k, novo);
            String erro = salvar(i.chave, i.nome, i.gatilhos, String.join("\n", ls));
            return erro != null ? erro : "Pronto, no caminho " + i.nome + " o passo " + (k + 1) + " agora é: " + novo + ".";
        }
        String[] add = null;
        if ((m = ACRESCENTAR_NO.matcher(t)).matches()) add = new String[]{m.group(1), m.group(2)};
        else if ((m = ACRESCENTAR.matcher(t)).matches()) add = separarInicio(m.group(1));
        if (add != null || ACRESCENTAR.matcher(t).matches()) {
            if (add == null) return "Diga assim: acrescenta no caminho X: toca em Y.";
            Item i = acharPorNome(add[0]);
            if (i == null) return naoAchei(add[0]);
            List<String> novos = passosFalados(add[1]);
            if (novos == null) return "Não entendi o passo novo. " + AJUDA;
            List<String> ls = new ArrayList<>(i.passos);
            ls.addAll(novos);
            String erro = salvar(i.chave, i.nome, i.gatilhos, String.join("\n", ls));
            return erro != null ? erro : "Pronto, acrescentei no fim do caminho " + i.nome + ": " + String.join("; ", novos) + ".";
        }
        if ((m = CRIAR.matcher(t)).matches()) return criar(m.group(1));
        return null;
    }

    /** Índice (0...) do passo n do item; -1 se não tem. */
    private static int indice(int n, Item i) {
        if (i == null || i.passos.isEmpty()) return -1;
        if (n == Integer.MAX_VALUE) return i.passos.size() - 1;
        return n >= 1 && n <= i.passos.size() ? n - 1 : -1;
    }

    /** "playlist de rock para toca em favoritos" -> {item, passo}; a primeira divisão em que o começo é um caminho e (se
     *  {@code passoDepois}) o fim é um passo. */
    private static String[] separarPara(String s, boolean passoDepois) {
        Matcher m = Pattern.compile("\\s+(?:para|pra|por)\\s+").matcher(s);
        while (m.find()) {
            String a = s.substring(0, m.start()).trim(), b = s.substring(m.end()).trim();
            if (b.isEmpty() || acharPorNome(a) == null) continue;
            if (passoDepois && passo(b) == null) continue;
            return new String[]{a, b};
        }
        return null;
    }

    /** "playlist de rock toca em favoritos" -> {"playlist de rock", "toca em favoritos"}: o menor começo que é um caminho
     *  e deixa passos que dá para entender. */
    private static String[] separarInicio(String s) {
        int i = s.indexOf(':');
        if (i > 0) return new String[]{s.substring(0, i).trim(), s.substring(i + 1).trim()};
        String[] w = s.split("\\s+");
        for (int k = 1; k < w.length; k++) {
            String a = String.join(" ", Arrays.copyOfRange(w, 0, k)), b = String.join(" ", Arrays.copyOfRange(w, k, w.length));
            if (acharPorNome(a) != null && passosFalados(b) != null) return new String[]{a, b};
        }
        return null;
    }

    /** Passos ditos numa frase só ("abre o app Brave, depois toca em Biblioteca e toca em rock"); null se algum não deu. */
    static List<String> passosFalados(String s) {
        List<String> out = new ArrayList<>();
        for (String seg : SEP.split(" " + s.trim() + " ")) {
            seg = seg.trim().replaceFirst("^(?:e\\s+)?(?:depois|entao|ai|tambem|e)\\s+", "").trim();
            if (seg.isEmpty()) continue;
            Padroes.Passo p = passo(seg);
            if (p == null) return null;
            out.add(linha(p));
        }
        return out.isEmpty() ? null : out;
    }

    /** "cria um caminho abrir meu banco: abre o app Nubank, toca em Pix" (com ou sem os dois-pontos). */
    private static String criar(String s) {
        s = NOME_LIGA.matcher(s.trim()).replaceFirst("").trim();
        String nome = null;
        List<String> ls = null;
        int dp = s.indexOf(':');
        if (dp > 0) { nome = s.substring(0, dp).trim(); ls = passosFalados(s.substring(dp + 1)); }
        else {
            String[] w = s.split("\\s+");
            for (int k = 1; k < w.length && ls == null; k++) {
                String b = String.join(" ", Arrays.copyOfRange(w, k, w.length));
                List<String> x = passosFalados(b);
                if (x != null) { nome = String.join(" ", Arrays.copyOfRange(w, 0, k)); ls = x; }
            }
        }
        if (nome != null) nome = NOME_LIGA.matcher(nome).replaceAll("").replaceAll("^(?:pras|pros|pra|pro|para|de|do|da|dos|das)\\s+", "").trim();
        if (ls == null || nome == null || nome.isEmpty()) {
            if (s.split("\\s+").length < 3) return null;  // "guarda esse caminho aí": é o ensinar passo a passo, não daqui
            return "Não entendi os passos. Diga o nome e os passos, assim: cria um caminho abrir o banco: abre o app Nubank, depois toca em Pix.";
        }
        Item existente = null;
        Set<String> g = Padroes.palavras(nome);
        for (Item i : todos()) if (i.padrao() && gatilhos(i.gatilhos).contains(g)) { existente = i; break; }
        String erro = salvar(existente == null ? null : existente.chave, existente == null ? maiuscula(nome) : existente.nome,
                existente == null ? nome : existente.gatilhos, String.join("\n", ls));
        if (erro != null) return erro;
        return (existente == null ? "Pronto, guardei o caminho " + maiuscula(nome) : "Pronto, troquei o caminho " + existente.nome)
                + " com " + ls.size() + (ls.size() == 1 ? " passo" : " passos") + ". É só pedir que eu faço desse jeito.";
    }

    private static String maiuscula(String s) { return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1); }

    private static String listar() {
        List<Item> l = todos();
        if (l.isEmpty()) return "Ainda não tenho nenhum caminho guardado.";
        StringBuilder sb = new StringBuilder("Tenho " + l.size() + (l.size() == 1 ? " caminho: " : " caminhos: "));
        for (int i = 0; i < l.size() && i < 8; i++) sb.append(i == 0 ? "" : "; ").append(l.get(i).nome).append(" (").append(l.get(i).origemTexto()).append(")");
        if (l.size() > 8) sb.append("; e mais ").append(l.size() - 8).append(" no cartão Memórias de execução");
        return sb.append('.').toString();
    }

    private static String naoAchei(String nome) {
        List<Item> l = todos();
        StringBuilder sb = new StringBuilder("Não achei o caminho \"" + nome.trim() + "\".");
        if (!l.isEmpty()) {
            sb.append(" Tenho: ");
            for (int i = 0; i < l.size() && i < 5; i++) sb.append(i == 0 ? "" : "; ").append(l.get(i).nome);
            sb.append('.');
        }
        return sb.toString();
    }
}
