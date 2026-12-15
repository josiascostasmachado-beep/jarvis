package com.josias.jarvis.adb;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.SecureRandom;

/** SPAKE2 sobre edwards25519, igual ao do BoringSSL (crypto/curve25519/spake25519.cc), que é o que o adbd usa no
 *  pareamento por código. O cliente do ADB é "alice"; o celular (Configurações) é "bob". */
final class Spake2 {
    /** Pontos M e N do BoringSSL (gerados de "edwards25519 point generation seed (M/N)"). */
    static final byte[] M = hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e");
    static final byte[] N = hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778");
    private static final Ed25519.Ponto PM = Ed25519.decodificar(M), PN = Ed25519.decodificar(N);

    private final boolean alice;
    private final byte[] meuNome, nomeDele;
    private BigInteger privada, escalarSenha;
    private byte[] hashSenha, minhaMsg;

    Spake2(boolean alice, byte[] meuNome, byte[] nomeDele) { this.alice = alice; this.meuNome = meuNome; this.nomeDele = nomeDele; }

    /** Primeira mensagem (32 bytes). */
    byte[] gerar(byte[] senha, SecureRandom rnd) throws Exception {
        byte[] tmp = new byte[64];
        rnd.nextBytes(tmp);
        privada = Ed25519.deLE(tmp).mod(Ed25519.L).shiftLeft(3);   // vezes 8, o cofator
        Ed25519.Ponto p = Ed25519.multiplicar(Ed25519.BASE, privada);

        hashSenha = MessageDigest.getInstance("SHA-512").digest(senha);
        BigInteger h = Ed25519.deLE(hashSenha).mod(Ed25519.L);
        // o "password scalar hack" do BoringSSL: soma múltiplos de L até h ficar múltiplo de 8
        if (h.testBit(0)) h = h.add(Ed25519.L);
        if (h.testBit(1)) h = h.add(Ed25519.L.shiftLeft(1));
        if (h.testBit(2)) h = h.add(Ed25519.L.shiftLeft(2));
        escalarSenha = h;

        Ed25519.Ponto mascara = Ed25519.multiplicar(alice ? PM : PN, h);
        minhaMsg = Ed25519.codificar(Ed25519.somar(p, mascara));
        return minhaMsg.clone();
    }

    /** Processa a mensagem do outro lado e devolve a chave combinada (64 bytes); erro se a mensagem não for um ponto. */
    byte[] processar(byte[] dele) throws Exception {
        Ed25519.Ponto q = Ed25519.decodificar(dele);
        if (q == null) throw new IllegalArgumentException("mensagem SPAKE2 inválida");
        Ed25519.Ponto mascaraDele = Ed25519.multiplicar(alice ? PN : PM, escalarSenha);
        Ed25519.Ponto k = Ed25519.multiplicar(Ed25519.somar(q, Ed25519.negar(mascaraDele)), privada);
        MessageDigest sha = MessageDigest.getInstance("SHA-512");
        if (alice) {
            comTamanho(sha, meuNome); comTamanho(sha, nomeDele); comTamanho(sha, minhaMsg); comTamanho(sha, dele);
        } else {
            comTamanho(sha, nomeDele); comTamanho(sha, meuNome); comTamanho(sha, dele); comTamanho(sha, minhaMsg);
        }
        comTamanho(sha, Ed25519.codificar(k));
        comTamanho(sha, hashSenha);
        return sha.digest();
    }

    private static void comTamanho(MessageDigest sha, byte[] d) {
        long n = d.length;
        for (int i = 0; i < 8; i++) { sha.update((byte) (n & 0xff)); n >>>= 8; }
        sha.update(d);
    }

    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
