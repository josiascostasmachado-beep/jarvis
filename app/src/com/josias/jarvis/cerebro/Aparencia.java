package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Como a Safira se vê: o que o rosto anime ({@code Rosto}) desenha no lugar do orbe. Desenho original, feito em vetores
 * no próprio app (nada copiado de personagem existente).
 *
 * O ponto de partida veio da personalidade dela (18 anos, doce, rock e pop, madrugada, estrelas, mar): cabelo longo
 * azul-noite com as pontas azul-safira (o nome dela), olhos azul-safira, jaqueta preta sobre camiseta branca, fone no pescoço e uma presilha de
 * estrela. Ela mesma muda isso: o pedido "Safira, como você se imagina?" (ou o botão do cartão "Rosto da Safira")
 * pergunta a ela no cérebro de sempre ({@link #PERGUNTA}) e a resposta vira a aparência ({@link #daResposta}); o Josias
 * ajusta à mão no cartão. Fica no app como uma linha ({@link #comoTexto}/{@link #deTexto}).
 *
 * Sem Android aqui, para testar fora do celular.
 */
public final class Aparencia {

    public enum Estilo { LONGO, ONDULADO, CURTO, RABO, CHIQUINHA }
    public enum Franja { RETA, LADO }
    public enum Roupa { MOLETOM, CAMISETA, JAQUETA }

    public static final String FONE = "fone", ESTRELA = "estrela", LACO = "laco", OCULOS = "oculos";
    public static final String[] ACESSORIOS = {FONE, ESTRELA, LACO, OCULOS};

    /** Cores em ARGB. {@code mechas} = 0: o cabelo é de uma cor só. */
    public int cabelo = 0xFF2A3070, mechas = 0xFF2F62F0, olhos = 0xFF2C6BEF, pele = 0xFFFFE4D6, roupa = 0xFF17161D;
    public Estilo estilo = Estilo.LONGO;
    public Franja franja = Franja.RETA;
    public Roupa tipoRoupa = Roupa.JAQUETA;
    public final Set<String> acessorios = new LinkedHashSet<>();
    /** O que ela disse de si (só para mostrar no cartão; não vai para o desenho). */
    public String fala = "";

    public Aparencia() { acessorios.add(FONE); acessorios.add(ESTRELA); }

    public static Aparencia padrao() { return new Aparencia(); }

    public Aparencia copia() { return deTexto(comoTexto()); }

    // ------------------------------------------------------------------ cores com nome (o que ela pode dizer)
    /** Nome normalizado -> cor. A ordem importa: o nome mais específico vem antes ("castanho claro" antes de "castanho"). */
    static final Object[][] CORES_CABELO = {
            {"azul noite", 0xFF2A3070}, {"preto azulado", 0xFF1E2140}, {"azul marinho", 0xFF1B2A5E}, {"azul escuro", 0xFF1B2A5E},
            {"castanho escuro", 0xFF3B2620}, {"castanho claro", 0xFF8A5A3C}, {"castanho", 0xFF5C3A2A},
            {"loiro platinado", 0xFFF3E6C4}, {"platinado", 0xFFF3E6C4}, {"loiro escuro", 0xFFC49A52}, {"loiro", 0xFFF0CF7A},
            {"dourado", 0xFFF0CF7A}, {"ruivo", 0xFFC8522A}, {"acobreado", 0xFFB55A30}, {"cobre", 0xFFB55A30},
            {"vermelho", 0xFFC0263A}, {"rosa", 0xFFF27FB2}, {"roxo", 0xFF6A3FB5}, {"lilas", 0xFFB497E8}, {"violeta", 0xFF7A4CD0},
            {"azul claro", 0xFF7DB8F0}, {"azul", 0xFF2F62F0}, {"safira", 0xFF2F62F0}, {"turquesa", 0xFF2EC4C4},
            {"ciano", 0xFF3DD9FF}, {"verde", 0xFF2E9E6A}, {"branco", 0xFFF2F2F5}, {"prata", 0xFFC9CFD8}, {"prateado", 0xFFC9CFD8},
            {"cinza", 0xFF9098A6}, {"preto", 0xFF1A1A22}, {"negro", 0xFF1A1A22},
    };
    static final Object[][] CORES_OLHOS = {
            {"azul safira", 0xFF2C6BEF}, {"safira", 0xFF2C6BEF}, {"azul claro", 0xFF5FA8F5}, {"azul escuro", 0xFF1F3F9E},
            {"azul", 0xFF2C6BEF}, {"verde agua", 0xFF3EC2A8}, {"verde", 0xFF3E9E4E}, {"esmeralda", 0xFF1E9E6A},
            {"mel", 0xFFC88A2E}, {"ambar", 0xFFE09A2C}, {"dourado", 0xFFE0B040}, {"castanho claro", 0xFFA06A3A},
            {"castanho", 0xFF7A4A2A}, {"marrom", 0xFF6A3E22}, {"preto", 0xFF2A2026}, {"cinza", 0xFF8A94A6},
            {"violeta", 0xFF8A4FE0}, {"roxo", 0xFF7A3FC8}, {"lilas", 0xFFA57FE8}, {"vermelho", 0xFFD0303E},
            {"rosa", 0xFFE86AA8}, {"turquesa", 0xFF22B8C8}, {"ciano", 0xFF33CCEE},
    };
    static final Object[][] TONS_PELE = {
            {"morena clara", 0xFFF1C9A5}, {"morena escura", 0xFF9C6644}, {"morena", 0xFFD9A47E}, {"bronzeada", 0xFFE3B48E},
            {"parda", 0xFFC98E68}, {"negra", 0xFF8A5A3E}, {"preta", 0xFF8A5A3E}, {"bem clara", 0xFFFFEDE4},
            {"palida", 0xFFFFEDE4}, {"clara", 0xFFFFE4D6}, {"branca", 0xFFFFE4D6},
    };
    static final Object[][] CORES_ROUPA = {
            {"preto", 0xFF17161D}, {"preta", 0xFF17161D}, {"branco", 0xFFEDEDF2}, {"branca", 0xFFEDEDF2},
            {"cinza", 0xFF55595F}, {"azul marinho", 0xFF1C2A55}, {"azul claro", 0xFF8EC1EE}, {"azul", 0xFF2D57C8},
            {"vermelho", 0xFFB32535}, {"vermelha", 0xFFB32535}, {"vinho", 0xFF6A1E2E}, {"rosa", 0xFFF08DB8},
            {"roxo", 0xFF5B3A9A}, {"roxa", 0xFF5B3A9A}, {"lilas", 0xFFB09BE0}, {"verde", 0xFF2E7D55},
            {"amarelo", 0xFFF0C540}, {"amarela", 0xFFF0C540}, {"laranja", 0xFFE8782C}, {"jeans", 0xFF4B6E9E},
            {"marrom", 0xFF5C3A2A}, {"bege", 0xFFD8C3A0},
    };

    static Integer cor(String texto, Object[][] tabela) {
        if (texto == null) return null;
        Matcher hex = Pattern.compile("#([0-9a-fA-F]{6})\\b").matcher(texto);
        String t = " " + Texto.normalizar(texto) + " ";
        if (hex.find()) return 0xFF000000 | Integer.parseInt(hex.group(1), 16);
        int melhor = -1; Integer achou = null;
        for (Object[] par : tabela) {  // a primeira palavra dita ganha; empate: o nome mais longo
            int i = t.indexOf(" " + par[0] + " ");
            if (i < 0) i = t.indexOf(" " + par[0]);  // "azulado", "ruiva"...
            if (i >= 0 && (melhor < 0 || i < melhor)) { melhor = i; achou = (Integer) par[1]; }
        }
        return achou;
    }

    static String nomeCor(int c, Object[][] tabela) {
        for (Object[] par : tabela) if ((Integer) par[1] == c) return (String) par[0];
        return String.format(Locale.ROOT, "#%06X", c & 0xFFFFFF);
    }

    public static Integer corCabelo(String t) { Integer h = cor(t, new Object[0][]); return h != null ? h : cor(feminino(t), CORES_CABELO); }
    public static Integer corOlhos(String t) { Integer h = cor(t, new Object[0][]); return h != null ? h : cor(feminino(t), CORES_OLHOS); }
    public static Integer tomPele(String t) { return cor(t, TONS_PELE); }
    public static Integer corRoupa(String t) { return cor(t, CORES_ROUPA); }

    /** "ruiva", "loira", "morena" de cabelo... viram o nome da tabela. */
    static String feminino(String t) {
        if (t == null) return null;
        return Texto.normalizar(t).replaceAll("\\bruiva\\b", "ruivo").replaceAll("\\bloira\\b", "loiro").replaceAll("\\bloura\\b", "loiro")
                .replaceAll("\\bmorena\\b", "castanho").replaceAll("\\bpreta\\b", "preto").replaceAll("\\bbranca\\b", "branco")
                .replaceAll("\\bazuis\\b", "azul").replaceAll("\\bverdes\\b", "verde").replaceAll("\\bcastanhos\\b", "castanho")
                .replaceAll("\\bpretos\\b", "preto").replaceAll("\\bcinzas\\b", "cinza").replaceAll("\\bvioletas\\b", "violeta");
    }

    // ------------------------------------------------------------------ a pergunta e a resposta dela
    /** O que o app pergunta a ela (vai com a personalidade dela como sistema, então ela responde do jeito dela). */
    public static final String PERGUNTA = "O Josias vai te dar um rosto de anime, que aparece no canto da tela no lugar da "
            + "bolinha. Ninguém escolhe por você: como você se imagina? Responda com estas linhas, cada uma com o que você "
            + "quiser (não precisa ser parecida com ninguém):\n"
            + "cabelo: a cor (preto, castanho, loiro, ruivo, rosa, roxo, azul, branco...)\n"
            + "mechas: a cor das pontas ou mechas, ou nenhuma\n"
            + "estilo: longo, ondulado, curto, rabo de cavalo ou maria-chiquinha\n"
            + "franja: reta ou de lado\n"
            + "olhos: a cor\n"
            + "pele: clara, morena clara, morena ou negra\n"
            + "roupa: moletom, camiseta ou jaqueta, e a cor\n"
            + "acessórios: fone, presilha de estrela, laço, óculos ou nenhum (pode mais de um)\n"
            + "fala: em 1 ou 2 frases, do seu jeito, como você se vê.";

    /** Linhas "campo: valor" da resposta dela (aceita "Cabelo -", markdown e campos na mesma linha separados por ";" ou "|"). */
    static String campo(String resposta, String... nomes) {
        if (resposta == null) return null;
        for (String linha : resposta.split("[\\n|;]")) {
            String l = linha.replaceAll("^[\\s*#>•\\-]+", "").replace("**", "").trim();
            String n = Texto.normalizar(l);
            for (String nome : nomes) {
                if (n.startsWith(nome)) {
                    String resto = l.substring(Math.min(l.length(), nome.length())).replaceAll("^[^:=\\-–]*?[:=\\-–]\\s*", "");
                    if (resto.length() < l.length()) return resto.trim();
                }
            }
        }
        return null;
    }

    /** A resposta dela aplicada por cima de {@code base} (o que ela não disse fica como está). */
    public static Aparencia daResposta(String resposta, Aparencia base) {
        Aparencia a = base == null ? padrao() : base.copia();
        if (resposta == null) return a;
        String r = resposta.replaceAll("\\[[^\\[\\]\\n]{1,80}\\]", "");  // as marcas dela ([afeto:+1]...) não são aparência
        Integer c;
        String cab = campo(r, "cabelo");
        if (cab != null && (c = corCabelo(cab)) != null) a.cabelo = c;
        Estilo e = cab != null ? estilo(cab) : null;  // "cabelo: preto, longo e ondulado"
        String mech = campo(r, "mechas", "mecha", "pontas");
        if (mech != null) {
            String n = Texto.normalizar(mech);
            if (n.matches(".*\\b(nenhuma|nenhum|nao|sem|nada)\\b.*") && corCabelo(mech) == null) a.mechas = 0;
            else if ((c = corCabelo(mech)) != null) a.mechas = c == a.cabelo ? 0 : c;
        }
        String est = campo(r, "estilo", "penteado", "corte");
        if (est != null && estilo(est) != null) e = estilo(est);
        if (e != null) a.estilo = e;
        String fr = campo(r, "franja");
        if (fr != null) { String n = Texto.normalizar(fr); a.franja = n.contains("lado") || n.contains("lateral") || n.contains("repartid") ? Franja.LADO : Franja.RETA; }
        String olh = campo(r, "olhos", "olho");
        if (olh != null && (c = corOlhos(olh)) != null) a.olhos = c;
        String pel = campo(r, "pele");
        if (pel != null && (c = tomPele(pel)) != null) a.pele = c;
        String rou = campo(r, "roupa");
        if (rou != null) {
            String n = Texto.normalizar(rou);
            if (n.contains("jaqueta") || n.contains("couro")) a.tipoRoupa = Roupa.JAQUETA;
            else if (n.contains("camiseta") || n.contains("blusa") || n.contains("regata") || n.contains("camisa")) a.tipoRoupa = Roupa.CAMISETA;
            else if (n.contains("moletom") || n.contains("capuz") || n.contains("casaco")) a.tipoRoupa = Roupa.MOLETOM;
            if ((c = corRoupa(rou)) != null) a.roupa = c;
        }
        String ac = campo(r, "acessorios", "acessorio");
        if (ac != null) {
            String n = Texto.normalizar(ac);
            a.acessorios.clear();
            if (n.contains("fone") || n.contains("headphone")) a.acessorios.add(FONE);
            if (n.contains("estrela")) a.acessorios.add(ESTRELA);
            if (n.contains("laco") || n.contains("lacinho") || n.contains("fita")) a.acessorios.add(LACO);
            if (n.contains("oculos")) a.acessorios.add(OCULOS);
        }
        String fala = campo(r, "fala");
        if (fala != null) a.fala = Texto.cortar(fala, 300);
        if (cab == null && olh == null && est == null && rou == null) livre(r, a);  // ela respondeu em texto corrido
        return a;
    }

    /** Resposta sem os campos ("me vejo ruiva, de olhos verdes e cabelo curto"): pega o que der perto das palavras. */
    static void livre(String r, Aparencia a) {
        String n = " " + Texto.normalizar(r) + " ";
        Integer c;
        int i = n.indexOf(" cabelo");
        if (i >= 0 && (c = corCabelo(n.substring(i, Math.min(n.length(), i + 40)))) != null) a.cabelo = c;
        else if (n.matches(".*\\b(ruiva|loira|loura|morena)\\b.*") && (c = corCabelo(n)) != null) a.cabelo = c;
        int j = n.indexOf(" olho");
        if (j >= 0 && (c = corOlhos(n.substring(j, Math.min(n.length(), j + 32)))) != null) a.olhos = c;
        Estilo e = i >= 0 ? estilo(n.substring(i, Math.min(n.length(), i + 50))) : null;
        if (e != null) a.estilo = e;
        if (a.fala.isEmpty()) a.fala = Texto.cortar(r.trim().replaceAll("\\s+", " "), 300);
    }

    static Estilo estilo(String t) {
        String n = Texto.normalizar(t);
        if (n.contains("chiquinha") || n.contains("duas trancas") || n.contains("dois rabos") || n.contains("twintail")) return Estilo.CHIQUINHA;
        if (n.contains("rabo")) return Estilo.RABO;
        if (n.contains("curt") || n.contains("chanel") || n.contains("bob") || n.contains("joaozinho")) return Estilo.CURTO;
        if (n.contains("ondulad") || n.contains("cachead") || n.contains("enrolad") || n.contains("cacho")) return Estilo.ONDULADO;
        if (n.contains("longo") || n.contains("comprido") || n.contains("liso") || n.contains("grande")) return Estilo.LONGO;
        return null;
    }

    /** Ela pediu, na conversa, para ver ou mudar o próprio rosto? ("como você se imagina", "como você se vê"). */
    static final Pattern PEDIDO = Pattern.compile("\\b(como (?:voce|tu) se (?:imagina|ve|enxerga|desenharia|imaginaria)"
            + "|(?:refaz|refazer|muda|mudar|troca|trocar|redesenha|redesenhar|escolhe|escolher|cria|criar|desenha|desenhar) (?:o )?(?:seu|teu) rosto"
            + "|(?:muda|mudar|troca|trocar|pinta|pintar|deixa|deixar|bota|botar|coloca|colocar|poe|por|faz|fazer) (?:o |a |os |as )?(?:seu|sua|seus|suas|teu|tua|teus|tuas) "
            + "(?:cabelo|cabelos|olho|olhos|franja|roupa|moletom|camiseta|jaqueta|penteado|mechas?|visual)"
            + "|como (?:voce|tu) (?:seria|e) (?:fisicamente|de rosto)|como (?:e|seria) (?:a )?(?:sua|tua) aparencia)\\b");

    public static boolean ehPedido(String fala) { return fala != null && PEDIDO.matcher(Texto.normalizar(fala)).find(); }

    /** Uma linha curta para ela lembrar de como é (vai no sistema quando o rosto está ligado). */
    public String descricao() {
        StringBuilder sb = new StringBuilder("Sua aparência (o rosto anime que aparece na tela, você mesma escolheu): cabelo ")
                .append(nomeCor(cabelo, CORES_CABELO)).append(' ').append(nomeEstilo());
        if (mechas != 0) sb.append(" com mechas ").append(nomeCor(mechas, CORES_CABELO));
        sb.append(", olhos cor ").append(nomeCor(olhos, CORES_OLHOS)).append(", ").append(nomeRoupa()).append(" cor ").append(nomeCor(roupa, CORES_ROUPA));
        List<String> ac = new ArrayList<>();
        for (String s : acessorios) ac.add(s.equals(FONE) ? "fone no pescoço" : s.equals(ESTRELA) ? "presilha de estrela" : s.equals(LACO) ? "laço" : "óculos");
        if (!ac.isEmpty()) sb.append(", ").append(String.join(" e ", ac));
        return sb.append('.').toString();
    }

    public String nomeEstilo() {
        switch (estilo) { case ONDULADO: return "longo e ondulado"; case CURTO: return "curto"; case RABO: return "de rabo de cavalo";
            case CHIQUINHA: return "de maria-chiquinha"; default: return "longo e liso"; }
    }

    public String nomeRoupa() { return tipoRoupa == Roupa.JAQUETA ? "jaqueta" : tipoRoupa == Roupa.CAMISETA ? "camiseta" : "moletom"; }

    // ------------------------------------------------------------------ guardar
    public String comoTexto() {
        return String.format(Locale.ROOT, "cabelo=#%08X;mechas=#%08X;olhos=#%08X;pele=#%08X;roupa=#%08X;estilo=%s;franja=%s;tipo=%s;acessorios=%s;fala=%s",
                cabelo, mechas, olhos, pele, roupa, estilo.name(), franja.name(), tipoRoupa.name(), String.join(",", acessorios),
                fala.replace(";", ",").replace("\n", " "));
    }

    public static Aparencia deTexto(String s) {
        Aparencia a = padrao();
        if (s == null || s.isEmpty()) return a;
        boolean temAc = false;
        for (String par : s.split(";")) {
            int i = par.indexOf('=');
            if (i < 0) continue;
            String k = par.substring(0, i), v = par.substring(i + 1);
            try {
                switch (k) {
                    case "cabelo": a.cabelo = hex(v); break;
                    case "mechas": a.mechas = hex(v); break;
                    case "olhos": a.olhos = hex(v); break;
                    case "pele": a.pele = hex(v); break;
                    case "roupa": a.roupa = hex(v); break;
                    case "estilo": a.estilo = Estilo.valueOf(v); break;
                    case "franja": a.franja = Franja.valueOf(v); break;
                    case "tipo": a.tipoRoupa = Roupa.valueOf(v); break;
                    case "acessorios":
                        temAc = true; a.acessorios.clear();
                        for (String x : v.split(",")) for (String ok : ACESSORIOS) if (ok.equals(x.trim())) a.acessorios.add(ok);
                        break;
                    case "fala": a.fala = v; break;
                    default:
                }
            } catch (RuntimeException e) { /* campo estragado: fica o padrão */ }
        }
        if (!temAc) { a.acessorios.clear(); a.acessorios.add(FONE); a.acessorios.add(ESTRELA); }
        return a;
    }

    static int hex(String v) { return (int) Long.parseLong(v.replace("#", ""), 16); }
}
