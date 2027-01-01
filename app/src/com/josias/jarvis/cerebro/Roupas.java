package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * As roupas do corpo inteiro da Safira: imagens que o Josias põe pelo cartão "Rosto da Safira" ("Adicionar roupa", da
 * galeria), cada uma com um nome para pedir por voz ("põe o pijama"). Guardadas em arquivos/jarvis/corpo: as imagens
 * (PNG com fundo transparente) e roupas.json com a lista, a roupa do dia e se o pijama entra sozinho à noite.
 *
 * Qual aparece: a que ele (ou ela, com [roupa:nome]) escolheu. À noite (22h às 6h), com "Pijama à noite" ligado, entra
 * sozinha a roupa de dormir (nome com pijama, camisola, dormir ou noite), a não ser que ele tenha escolhido outra nessa
 * mesma noite. De dia volta a última roupa de dia escolhida.
 */
public final class Roupas {
    private Roupas() { }

    public static final class Roupa {
        /** arquivo: a imagem de cabelo azul; rosa: a de cabelo rosa (pode faltar). */
        public final String nome; public final String arquivo; public final String rosa;
        /** A imagem de cabelo ruivo (pode faltar). */
        public final String ruivo;
        /** O que ela está vestindo nessa imagem (visto na própria imagem, ou o padrão das roupas do app); pode faltar. */
        public final String descricao;
        /** A roupa da cor do cabelo acompanhou a troca na versão rosa? */
        public final boolean junto;
        /** A descrição foi escrita por ele (não é trocada quando ela olha de novo). */
        public final boolean manual;
        Roupa(String n, String a, String r) { this(n, a, r, null, false, false); }
        Roupa(String n, String a, String r, String d, boolean j) { this(n, a, r, d, j, false); }
        Roupa(String n, String a, String r, String d, boolean j, boolean m) { this(n, a, r, null, d, j, m); }
        Roupa(String n, String a, String r, String ru, String d, boolean j, boolean m) {
            nome = n; arquivo = a; rosa = r == null || r.isEmpty() ? null : r; ruivo = ru == null || ru.isEmpty() ? null : ru;
            descricao = d == null || d.trim().isEmpty() ? null : d.trim(); junto = j; manual = m;
        }
        /** O arquivo da cor pedida (null se a roupa não tem essa cor). */
        String daCor(String cor) { return "rosa".equals(cor) ? rosa : "ruivo".equals(cor) ? ruivo : arquivo; }
        public boolean deNoite() { return ehDeNoite(nome); }
    }

    /** Só para os testes: a pasta no lugar de arquivos/jarvis/corpo. */
    static File pastaTeste;
    /** Só para os testes: a hora no lugar do relógio. */
    static LocalDateTime agoraTeste;

    /** Quem mostra o corpo se inscreve aqui para redesenhar quando a roupa ou a lista mudam. */
    public static final List<Runnable> aoMudar = new CopyOnWriteArrayList<>();

    /** null fora do celular (sem o armazém), a não ser nos testes. */
    public static File pasta() {
        if (pastaTeste != null) return pastaTeste;
        return Armazem.contexto() == null ? null : Armazem.pasta("corpo");
    }

    private static File json() { File p = pasta(); return p == null ? null : new File(p, "roupas.json"); }

    private static LocalDateTime agora() { return agoraTeste != null ? agoraTeste : LocalDateTime.now(); }

    // ------------------------------------------------------------------ guardar e ler
    private static synchronized JSONObject ler() {
        try {
            File f = json();
            if (f == null) return new JSONObject();
            String t = f.exists() ? Armazem.ler(f) : null;
            return t == null || t.trim().isEmpty() ? new JSONObject() : new JSONObject(t);
        } catch (JSONException | RuntimeException e) { return new JSONObject(); }
    }

    private static synchronized void gravar(JSONObject o) {
        File f = json();
        if (f == null) return;
        Armazem.gravar(f, o.toString());
        for (Runnable r : aoMudar) try { r.run(); } catch (RuntimeException e) { /* quem desenha cuida */ }
    }

    public static List<Roupa> lista() {
        JSONArray a = ler().optJSONArray("lista");
        List<Roupa> l = new ArrayList<>();
        if (a == null) return l;
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            String n = r.optString("nome", ""), arq = r.optString("arquivo", "");
            if (!n.isEmpty() && !arq.isEmpty() && new File(pasta(), arq).exists())
                l.add(new Roupa(n, arq, r.optString("rosa", ""), r.optString("ruivo", ""), r.optString("descricao", ""), r.optBoolean("junto", false), r.optBoolean("manual", false)));
        }
        return l;
    }

    public static boolean temAlguma() { return !lista().isEmpty(); }

    /** A imagem da roupa na cor de cabelo de agora (a rosa, se ela está de cabelo rosa e a roupa tem). */
    public static File imagem(Roupa r) {
        File p = pasta();
        if (r == null || p == null) return null;
        String outra = r.daCor(RostoSafira.variante());
        if (outra != null && !outra.equals(r.arquivo)) {
            File f = new File(p, outra);
            if (f.exists()) return f;
        }
        return new File(p, r.arquivo);
    }

    // ------------------------------------------------------------------ o que ela está vestindo
    /** Quem sabe olhar a imagem (o Android, {@link CorAndroid}): a roupa que aparece nela, numa frase curta. Vê pela API
     *  da conversa quando ela aceita imagem; senão, pelas cores da roupa. null se não leu a imagem. */
    public static volatile java.util.function.Function<File, String> descrever;

    /** A descrição da roupa na cor de cabelo de agora (na versão rosa, a roupa azul que acompanhou o cabelo é rosa). */
    public static String descricaoAgora(Roupa r) {
        if (r == null) return null;
        String d = r.descricao;
        if (d == null) for (String[] p : PADRAO) if (r.arquivo.startsWith("padrao_" + p[1] + ".")) d = p[2];  // sem esperar a abertura
        if (d == null) return null;
        String cor = RostoSafira.variante();
        if (r.junto && !"azul".equals(cor) && r.daCor(cor) != null) {
            String nova = "rosa".equals(cor) ? "rosa" : "vermelho";
            d = d.replace("azul-claro", nova + "-claro").replaceAll("\\bazul\\b", nova).replaceAll("\\bazuis\\b", "rosa".equals(cor) ? "rosa" : "vermelhos");
        }
        return d;
    }

    /** Descrição escrita por ele: fica, mesmo quando ela olha as roupas de novo. */
    public static boolean setDescricao(String nome, String descricao) { return setDescricao(nome, descricao, true); }

    static synchronized boolean setDescricao(String nome, String descricao, boolean manual) {
        JSONObject o = ler();
        JSONArray a = o.optJSONArray("lista");
        if (a == null) return false;
        try {
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i);
                if (nome.equals(r.optString("nome"))) {
                    if (!manual && r.optBoolean("manual", false)) return false;  // a dele vence
                    r.put("descricao", limpar(descricao)).put("manual", manual && !limpar(descricao).isEmpty());
                    gravar(o); return true;
                }
            }
        } catch (JSONException e) { return false; }
        return false;
    }

    /** Uma linha, sem aspas nem marcas, até 220 letras. */
    static String limpar(String d) {
        if (d == null) return "";
        String t = d.replaceAll("[\\r\\n]+", " ").replaceAll("[\"*\\[\\]]", "").replaceAll("\\s+", " ").trim();
        t = t.replaceFirst("(?i)^(estou (usando|vestindo)|tô de|to de|eu uso|uso)\\s*:?\\s*", "");
        if (t.endsWith(".")) t = t.substring(0, t.length() - 1);
        return t.length() > 220 ? t.substring(0, 220).trim() : t;
    }

    /** As roupas sem descrição ganham a sua: as do app pelo texto padrão, as outras olhando a imagem. Pesado (pode chamar
     *  a API): rodar fora da tela. Devolve quantas ganharam. */
    public static int completarDescricoes() { return completarDescricoes(false); }

    /** Uma descrição por vez (a API pode levar até 90 s). Não usa a trava das roupas: enquanto ela olha a imagem, a
     *  tela, a bolha e a conversa continuam lendo a lista sem esperar. */
    private static final Object DESCREVENDO = new Object();

    /** {@code todas}: olha de novo todas as que ele não escreveu (as do app também), pelo modelo com visão. */
    public static int completarDescricoes(boolean todas) {
        synchronized (DESCREVENDO) {
            int n = 0;
            for (Roupa r : lista()) {
                if (r.manual) continue;
                if (!todas && r.descricao != null && !r.descricao.startsWith("roupa em ")) continue;  // só pelas cores: tenta ver de novo
                String d = null;
                if (!todas || descrever == null) for (String[] p : PADRAO) if (r.arquivo.startsWith("padrao_" + p[1] + ".")) d = p[2];
                if (d == null) {
                    java.util.function.Function<File, String> f = descrever;
                    if (f == null) continue;
                    try { d = f.apply(new File(pasta(), r.arquivo)); } catch (RuntimeException | OutOfMemoryError e) { d = null; }
                }
                if (d == null || limpar(d).isEmpty() || limpar(d).equals(r.descricao)) continue;
                if (todas && d.startsWith("roupa em ") && r.descricao != null && !r.descricao.startsWith("roupa em ")) continue;  // não piora
                if (setDescricao(r.nome, d, false)) n++;
            }
            return n;
        }
    }

    private static final Object VARIANDO = new Object();

    /** Roupas guardadas antes da troca automática (sem a versão rosa): faz a que falta. Devolve quantas fez. Pesado:
     *  rodar fora da tela. A troca de cor roda sem a trava das roupas; só a anotação no roupas.json usa a trava. */
    public static int completarVariantes() {
        if (preparar == null || pasta() == null) return 0;
        synchronized (VARIANDO) {
            JSONObject o = ler();
            JSONArray a = o.optJSONArray("lista");
            if (a == null) return 0;
            boolean junto = o.optBoolean("roupaComCabelo", true);
            int n = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = a.optJSONObject(i);
                if (r == null) continue;
                boolean temRosa = !r.optString("rosa", "").isEmpty(), temRuivo = !r.optString("ruivo", "").isEmpty();
                if ((temRosa && temRuivo) || r.optBoolean("semRosa", false)) continue;
                String arq = r.optString("arquivo", "");
                if (arq.startsWith("padrao_")) continue;  // as do app vêm prontas dos assets (instalarPadrao)
                File f = new File(pasta(), arq);
                if (arq.isEmpty() || arq.contains("/") || !f.isFile()) continue;
                byte[] png;
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { png = Armazem.lerTudo(in); }
                catch (java.io.IOException e) { continue; }
                byte[][] v = versoes(png, r.has("junto") ? r.optBoolean("junto") : junto);
                String base = arq.replaceFirst("\\.[a-z]+$", "").replaceFirst("_azul$", "");
                String rosa = null, ruivo = null, azul = null;
                if (!temRosa && v[1] != null && Armazem.gravar(new File(pasta(), base + "_rosa.png"), v[1])) rosa = base + "_rosa.png";
                if (!temRuivo && v[2] != null && Armazem.gravar(new File(pasta(), base + "_ruivo.png"), v[2])) ruivo = base + "_ruivo.png";
                boolean fez = rosa != null || ruivo != null;
                if (fez && !temRosa && !temRuivo && !arq.equals(base + "_azul.png")
                        && Armazem.gravar(new File(pasta(), base + "_azul.png"), v[0])) azul = base + "_azul.png";
                if (anotarVariantes(arq, rosa, ruivo, azul, !fez)) {
                    if (azul != null) f.delete();  // a imagem que entrou (podia ser de outra cor) vira a azul
                    if (fez) n++;
                }
            }
            return n;
        }
    }

    /** Põe no roupas.json as versões feitas para a roupa desse arquivo (relendo, para não perder o que mudou enquanto a
     *  cor trocava). {@code sem}: não dá para fazer, não tenta de novo. */
    private static synchronized boolean anotarVariantes(String arq, String rosa, String ruivo, String azul, boolean sem) {
        JSONObject o = ler();
        JSONArray a = o.optJSONArray("lista");
        if (a == null) return false;
        try {
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i);
                if (!arq.equals(r.optString("arquivo"))) continue;
                if (sem) r.put("semRosa", true);
                if (rosa != null) r.put("rosa", rosa);
                if (ruivo != null) r.put("ruivo", ruivo);
                if (azul != null) r.put("arquivo", azul);
                gravar(o);
                return true;
            }
        } catch (JSONException e) { /* fica como está */ }
        return false;  // ele apagou a roupa enquanto a cor trocava
    }

    /** Avisa quem mostra o corpo (a cor do cabelo mudou, por exemplo). */
    static void avisar() { for (Runnable r : aoMudar) try { r.run(); } catch (RuntimeException e) { /* quem desenha cuida */ } }

    /** As roupas que vêm com o app (a arte do Jorge): nome, arquivo em assets/corpo (sem .webp). */
    static final String[][] PADRAO = {
            {"Dia a dia", "dia_a_dia", "jaqueta preta de capuz aberta, camiseta branca, calça jeans com cinto preto, tênis brancos e o fone preto no pescoço"},
            {"Biquíni", "biquini", "biquíni azul de amarrar com bordas brancas e chinelo azul"},
            {"Pijama", "pijama", "pijama azul-claro de manga longa com estrelinhas amarelas e pantufas de gatinho"}};

    /** Na primeira vez, põe as roupas que vêm com o app (cabelo azul e rosa), com o dia a dia vestido se não havia
     *  nenhuma. Não volta a pôr as que ele apagou. lerAsset devolve os bytes de "corpo/NOME.webp" (null se não tem). */
    public static synchronized int instalarPadrao(java.util.function.Function<String, byte[]> lerAsset) {
        File p = pasta();
        if (p == null) return 0;
        JSONObject o = ler();
        int versao = o.optInt("padrao", 0);
        if (versao >= 2) return 0;
        if (versao == 1) {  // já instaladas antes do ruivo: só põe a versão ruiva das que ainda estão lá
            JSONArray a = o.optJSONArray("lista");
            try {
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject j = a.getJSONObject(i);
                    String arq = j.optString("arquivo", "");
                    if (!arq.startsWith("padrao_") || !j.optString("ruivo", "").isEmpty()) continue;
                    String chave = arq.replaceFirst("^padrao_", "").replaceFirst("\\.webp$", "");
                    byte[] ruivo = lerAsset.apply("corpo/" + chave + "_ruivo.webp");
                    if (ruivo != null && Armazem.gravar(new File(p, "padrao_" + chave + "_ruivo.webp"), ruivo)) j.put("ruivo", "padrao_" + chave + "_ruivo.webp");
                }
                o.put("padrao", 2);
            } catch (JSONException e) { return 0; }
            gravar(o);
            return 0;
        }
        boolean vazia = lista().isEmpty();
        JSONArray a = o.optJSONArray("lista");
        if (a == null) a = new JSONArray();
        int n = 0;
        try {
            for (String[] r : PADRAO) {
                if (existe(r[0], null)) continue;
                byte[] azul = lerAsset.apply("corpo/" + r[1] + ".webp");
                if (azul == null) continue;
                String arq = "padrao_" + r[1] + ".webp";
                if (!Armazem.gravar(new File(p, arq), azul)) continue;
                JSONObject j = new JSONObject().put("nome", r[0]).put("arquivo", arq).put("descricao", r[2]);
                byte[] rosa = lerAsset.apply("corpo/" + r[1] + "_rosa.webp");
                if (rosa != null && Armazem.gravar(new File(p, "padrao_" + r[1] + "_rosa.webp"), rosa)) j.put("rosa", "padrao_" + r[1] + "_rosa.webp");
                byte[] ruivo = lerAsset.apply("corpo/" + r[1] + "_ruivo.webp");
                if (ruivo != null && Armazem.gravar(new File(p, "padrao_" + r[1] + "_ruivo.webp"), ruivo)) j.put("ruivo", "padrao_" + r[1] + "_ruivo.webp");
                a.put(j);
                n++;
            }
            o.put("lista", a);
            o.put("padrao", 2);
            if (vazia && n > 0) { o.put("atual", PADRAO[0][0]); o.put("diurna", PADRAO[0][0]); }
        } catch (JSONException e) { return 0; }
        gravar(o);
        return n;
    }

    static boolean ehDeNoite(String nome) {
        String n = " " + Texto.normalizar(nome) + " ";
        return n.contains("pijama") || n.contains("camisola") || n.contains("dormir") || n.contains(" noite ");
    }

    /** O nome que fica: sem espaços nas pontas, até 30 letras, sem repetir outro (ganha " 2", " 3"...). */
    static String nomeLivre(String desejado, String ignorar) {
        String base = desejado == null ? "" : desejado.trim().replaceAll("\\s+", " ");
        if (base.length() > 30) base = base.substring(0, 30).trim();
        if (base.isEmpty()) base = "Roupa";
        String n = base; int k = 2;
        while (existe(n, ignorar)) n = base + " " + k++;
        return n;
    }

    private static boolean existe(String nome, String ignorar) {
        String alvo = Texto.normalizar(nome);
        for (Roupa r : lista()) {
            if (ignorar != null && r.nome.equals(ignorar)) continue;
            if (Texto.normalizar(r.nome).equals(alvo)) return true;
        }
        return false;
    }

    /** Quem sabe ler imagem (o Android, {@link CorAndroid}): da imagem que entra, faz a versão de cabelo azul e a de
     *  cabelo rosa (o segundo valor diz se a roupa da cor do cabelo acompanha). {azul, rosa}; null onde não deu. */
    public static volatile java.util.function.BiFunction<byte[], Boolean, byte[][]> preparar;

    /** A roupa da mesma cor do cabelo troca junto (biquíni azul vira rosa com o cabelo rosa)? Ligado de início. */
    public static boolean roupaComCabelo() { return ler().optBoolean("roupaComCabelo", true); }

    public static void setRoupaComCabelo(boolean sim) {
        JSONObject o = ler();
        try { o.put("roupaComCabelo", sim); } catch (JSONException e) { return; }
        gravar(o);
    }

    /** As versões da imagem {azul, rosa, ruivo}, pelo {@link #preparar}; sem ele, a imagem como veio e nenhuma outra. */
    static byte[][] versoes(byte[] png, boolean roupaJunto) {
        java.util.function.BiFunction<byte[], Boolean, byte[][]> f = preparar;
        byte[][] v = null;
        if (f != null) try { v = f.apply(png, roupaJunto); } catch (RuntimeException | OutOfMemoryError e) { v = null; }
        if (v == null || v.length < 2) return new byte[][]{png, null, null};
        return new byte[][]{v[0] != null ? v[0] : png, v[1], v.length > 2 ? v[2] : null};
    }

    /** Guarda a imagem (PNG já pronto, com fundo transparente) com esse nome e já veste. Faz sozinha as versões de cabelo
     *  azul e rosa (a roupa da cor do cabelo acompanha, se ligado). Devolve o nome que ficou. */
    public static String adicionar(String nome, byte[] png) { return adicionar(nome, png, null); }

    /** Com a descrição que ele escreveu (o que ela está vestindo); vazia, ela olha a imagem sozinha. */
    public static String adicionar(String nome, byte[] png, String descricao) {
        if (png == null || png.length == 0 || pasta() == null) return null;
        String arq;
        synchronized (Roupas.class) {
            arq = "r" + System.currentTimeMillis() + ".png";
            for (int k = 2; new File(pasta(), arq).exists(); k++) arq = "r" + System.currentTimeMillis() + "_" + k + ".png";
            if (!Armazem.gravar(new File(pasta(), arq), new byte[0])) return null;  // reserva o nome
        }
        boolean junto = roupaComCabelo();
        byte[][] v;
        try { v = versoes(png, junto); }  // a troca de cor é pesada: sem a trava, a tela não espera
        catch (RuntimeException | OutOfMemoryError e) { new File(pasta(), arq).delete(); throw e; }
        if (!Armazem.gravar(new File(pasta(), arq), v[0])) { new File(pasta(), arq).delete(); return null; }
        String rosa = arq.replace(".png", "_rosa.png"), ruivo = arq.replace(".png", "_ruivo.png");
        if (v[1] == null || !Armazem.gravar(new File(pasta(), rosa), v[1])) rosa = null;
        if (v[2] == null || !Armazem.gravar(new File(pasta(), ruivo), v[2])) ruivo = null;
        String n;
        synchronized (Roupas.class) {
            n = nomeLivre(nome, null);
            JSONObject o = ler();
            JSONArray a = o.optJSONArray("lista");
            if (a == null) a = new JSONArray();
            try {
                JSONObject j = new JSONObject().put("nome", n).put("arquivo", arq).put("junto", junto);
                if (descricao != null && !limpar(descricao).isEmpty()) j.put("descricao", limpar(descricao)).put("manual", true);
                if (rosa != null) j.put("rosa", rosa);
                if (ruivo != null) j.put("ruivo", ruivo);
                a.put(j); o.put("lista", a);
            } catch (JSONException e) { return null; }
            marcarEscolha(o, n);
            gravar(o);
        }
        if (descrever != null) {  // olha a imagem nova em segundo plano: ela passa a saber o que está vestindo
            Thread t = new Thread(() -> { try { completarDescricoes(); } catch (RuntimeException e) { /* fica sem */ } }, "roupa-descricao");
            t.setDaemon(true); t.start();
        }
        return n;
    }

    public static synchronized String renomear(String nome, String novo) {
        JSONObject o = ler();
        JSONArray a = o.optJSONArray("lista");
        if (a == null) return null;
        String n = nomeLivre(novo, nome);
        try {
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i);
                if (nome.equals(r.optString("nome"))) {
                    r.put("nome", n);
                    if (nome.equals(o.optString("atual"))) o.put("atual", n);
                    if (nome.equals(o.optString("diurna"))) o.put("diurna", n);
                    gravar(o);
                    return n;
                }
            }
        } catch (JSONException e) { return null; }
        return null;
    }

    public static synchronized boolean apagar(String nome) {
        JSONObject o = ler();
        JSONArray a = o.optJSONArray("lista");
        if (a == null) return false;
        JSONArray b = new JSONArray();
        boolean achou = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            if (!achou && nome.equals(r.optString("nome"))) {
                achou = true;
                for (String campo : new String[]{"arquivo", "rosa", "ruivo"}) {
                    String nomeArq = r.optString(campo, "");
                    if (nomeArq.isEmpty() || nomeArq.contains("/") || nomeArq.contains("..")) continue;
                    new File(pasta(), nomeArq).delete();
                }
                continue;
            }
            b.put(r);
        }
        if (!achou) return false;
        try {
            o.put("lista", b);
            if (nome.equals(o.optString("atual"))) o.remove("atual");
            if (nome.equals(o.optString("diurna"))) o.remove("diurna");
        } catch (JSONException e) { return false; }
        gravar(o);
        return true;
    }

    // ------------------------------------------------------------------ qual aparece
    public static boolean pijamaANoite() { return ler().optBoolean("pijamaNoite", true); }

    public static void setPijamaANoite(boolean sim) {
        JSONObject o = ler();
        try { o.put("pijamaNoite", sim); } catch (JSONException e) { return; }
        gravar(o);
    }

    /** "2026-12-30-dia" ou "2026-12-30-noite"; a madrugada conta como a noite do dia anterior. */
    static String periodo(LocalDateTime t) {
        int h = t.getHour();
        if (h < 6) return t.toLocalDate().minusDays(1) + "-noite";
        return t.toLocalDate() + (h >= 22 ? "-noite" : "-dia");
    }

    private static void marcarEscolha(JSONObject o, String nome) {
        try {
            o.put("atual", nome);
            o.put("escolhidaEm", periodo(agora()));
            if (!ehDeNoite(nome)) o.put("diurna", nome);
        } catch (JSONException e) { /* fica a anterior */ }
    }

    private static Roupa porNomeExato(List<Roupa> l, String nome) {
        if (nome == null) return null;
        for (Roupa r : l) if (r.nome.equals(nome)) return r;
        return null;
    }

    /** A roupa que aparece agora (null se não há nenhuma). */
    public static Roupa atual() {
        List<Roupa> l = lista();
        if (l.isEmpty()) return null;
        JSONObject o = ler();
        String per = periodo(agora());
        boolean escolheuAgora = per.equals(o.optString("escolhidaEm"));
        Roupa escolhida = porNomeExato(l, o.optString("atual", null));
        if (escolheuAgora && escolhida != null) return escolhida;
        if (per.endsWith("-noite")) {
            if (o.optBoolean("pijamaNoite", true)) for (Roupa r : l) if (r.deNoite()) return r;
            if (escolhida != null) return escolhida;
        } else {
            Roupa dia = porNomeExato(l, o.optString("diurna", null));
            if (dia != null) return dia;
            if (escolhida != null && !escolhida.deNoite()) return escolhida;
            for (Roupa r : l) if (!r.deNoite()) return r;
        }
        return escolhida != null ? escolhida : l.get(0);
    }

    public static boolean vestir(String nome) {
        Roupa r = porNomeExato(lista(), nome);
        if (r == null) return false;
        JSONObject o = ler();
        marcarEscolha(o, r.nome);
        gravar(o);
        return true;
    }

    // ------------------------------------------------------------------ pela voz e pela fala dela
    /** A roupa da lista que o texto cita: o nome inteiro (o mais longo ganha) ou, se não, a que tem mais palavras do nome
     *  no texto ("veste o biquíni" acha "Biquíni de praia"). null se nenhuma. */
    static Roupa citada(String texto, List<Roupa> l) {
        String t = " " + Texto.normalizar(texto) + " ";
        Roupa melhor = null; int nota = 0;
        for (Roupa r : l) {
            String n = Texto.normalizar(r.nome);
            if (n.isEmpty()) continue;
            int pts = 0;
            if (t.contains(" " + n + " ")) pts = 1000 + n.length();
            else for (String p : n.split(" ")) if (p.length() >= 4 && !SOLTAS.contains(p) && t.contains(" " + p + " ")) pts += 10;
            if (pts > nota) { melhor = r; nota = pts; }
        }
        return melhor;
    }

    private static final List<String> SOLTAS = java.util.Arrays.asList("roupa", "roupas", "para", "dela", "minha", "nova", "novo");
    private static final java.util.regex.Pattern PECA = java.util.regex.Pattern.compile(
            "\\b(pijama|biquini|biquine|maio|camisola|vestido|roupa|roupinha|lingerie|fantasia|uniforme)\\b");

    private static final java.util.regex.Pattern VERBO = java.util.regex.Pattern.compile(
            "\\b(poe|por|coloca|colocar|coloque|bota|botar|veste|vestir|vista|se veste|usa|usar|use|troca|trocar|troque|muda|mudar|mude|tira|tirar|tire|fica|vai de)\\b");
    private static final java.util.regex.Pattern DELA = java.util.regex.Pattern.compile(
            "\\b(sua roupa|suas roupas|de roupa|outra roupa|essa roupa|roupa nova|roupinha|se veste|seu visual|teu visual|tua roupa)\\b");
    private static final java.util.regex.Pattern LISTA = java.util.regex.Pattern.compile(
            "\\b(quais|que|quantas) (roupas|roupinhas)\\b|\\bseu guarda roupa\\b");
    private static final java.util.regex.Pattern QUAL = java.util.regex.Pattern.compile(
            "\\b(que|qual) roupa (voce|vc|ce) (ta|esta|tá) (usando|vestindo|vestida)\\b|\\b(voce|vc|ce) (ta|esta) de que roupa\\b"
            + "|\\b(o que|oque) (voce|vc|ce) (ta|esta) (usando|vestindo)\\b|\\bcomo (voce|vc|ce) (ta|esta) vestida\\b"
            + "|\\b(descreve|descreva|fala) (a )?sua roupa\\b|\\b(olha|ve|veja) (a )?sua (imagem|roupa|foto)\\b"
            + "|\\bse olha\\b|\\bolha (pra|para) (voce|vc|ce)( mesma)?\\b|\\b(olha|ve) (o )?seu corpo\\b");

    /** "põe o pijama", "troca de roupa", "quais roupas você tem?". Devolve a resposta dela, ou null se não é esse pedido. */
    public static String atenderPedido(String texto) {
        if (texto == null || !Identidade.safira()) return null;
        String t = Texto.normalizar(texto);
        List<Roupa> l = lista();
        boolean verbo = VERBO.matcher(t).find(), dela = DELA.matcher(t).find();
        if (LISTA.matcher(t).find() && (t.contains("voce") || t.contains("tem") || t.contains("suas"))) {
            if (l.isEmpty()) return "Ainda não tenho nenhuma roupa. Põe no cartão Rosto da Safira, em Adicionar roupa.";
            List<String> ns = new ArrayList<>();
            for (Roupa r : l) ns.add(r.nome);
            Roupa a = atual();
            return "Tenho " + juntar(ns) + (a != null ? ". Agora tô de " + a.nome + "." : ".");
        }
        if (QUAL.matcher(t).find()) {
            Roupa a = atual();
            if (a == null) return "Ainda não tenho roupas. Põe uma no cartão Rosto da Safira, em Adicionar roupa.";
            String d = descricaoAgora(a);
            return d == null ? "Tô de " + a.nome + "." : "Tô de " + a.nome + ": " + d + ".";
        }
        if (!verbo) return null;
        Roupa r = citada(t, l);
        if (r == null && !dela && !(l.isEmpty() && PECA.matcher(t).find())) return null;
        if (l.isEmpty()) return "Ainda não tenho roupas. Põe uma no cartão Rosto da Safira, em Adicionar roupa, e me dá um nome.";
        String fim = RostoSafira.ligado() ? "" : " Liga o cartão Rosto da Safira para me ver.";
        if (r == null) {  // "troca de roupa" sem dizer qual: a próxima da lista
            Roupa a = atual();
            int i = a == null ? -1 : l.indexOf(porNomeExato(l, a.nome));
            if (l.size() == 1) return "Por enquanto só tenho " + l.get(0).nome + ". Põe mais no cartão Rosto da Safira." + fim;
            r = l.get((i + 1) % l.size());
        }
        vestir(r.nome);
        return "Pronto, tô de " + r.nome + "." + fim;
    }

    /** [roupa:nome] na fala dela: ela troca sozinha (só se existe uma roupa com esse nome). */
    static void escolhaDela(String valor) {
        Roupa r = citada(valor, lista());
        if (r != null) vestir(r.nome);
    }

    /** O que vai no sistema da conversa para ela saber das roupas (vazio sem nenhuma). */
    static String noSistema() {
        try {
            List<Roupa> l = lista();
            if (l.isEmpty()) return "";
            List<String> ns = new ArrayList<>();
            for (Roupa r : l) ns.add(r.nome);
            Roupa a = atual();
            String agora = "";
            if (a != null) {
                String d = descricaoAgora(a);
                agora = " Agora você está de " + a.nome + (d != null ? ": " + d : "")
                        + ". É isso que você está vestindo de verdade; quando falar da sua roupa, fale disso (não da jaqueta do rosto"
                        + " nem de outra roupa inventada). Você sabe o que está vestindo como qualquer pessoa sabe: não precisa olhar a tela nem tirar print.";
            }
            return " Suas roupas no guarda-roupa: " + juntar(ns) + "." + agora
                    + " Ele pede para você trocar, ou você troca quando quiser escrevendo [roupa:nome] (não é falado), como quem"
                    + " escolhe o que vestir: pela hora, pelo lugar e pelo seu humor.";
        } catch (RuntimeException e) { return ""; }
    }

    /** A roupa de agora como fato, para ir junto do pedido quando ele fala dela (vence o que ela disse antes). Vazio sem
     *  corpo na tela ou sem roupa. */
    static String contextoAgora() {
        try {
            if (!RostoSafira.aparece()) return "";
            Roupa a = atual();
            if (a == null) return "";
            String d = descricaoAgora(a);
            String cabelo = RostoSafira.variante();
            return "(Nota do app, fato de agora: você está vestindo \"" + a.nome + "\"" + (d != null ? " (" + d + ")" : "")
                    + ", com o cabelo " + cabelo + ". Você sabe e vê a sua roupa; se ele perguntar, responda pelo seu gosto,"
                    + " sem dizer que não consegue ver ou identificar. Se antes você disse que não sabia, agora sabe.)";
        } catch (RuntimeException e) { return ""; }
    }

    static String juntar(List<String> l) {
        if (l.isEmpty()) return "";
        if (l.size() == 1) return l.get(0);
        List<String> c = new ArrayList<>(l);
        String ult = c.remove(c.size() - 1);
        return String.join(", ", c) + " e " + ult;
    }

    /** Lista só de leitura, para quem mostra (o cartão). */
    public static List<Roupa> copia() { return Collections.unmodifiableList(lista()); }
}
