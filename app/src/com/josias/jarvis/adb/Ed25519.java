package com.josias.jarvis.adb;

import java.math.BigInteger;

/** Aritmética mínima da curva edwards25519 (a mesma do Ed25519), só para o SPAKE2 do pareamento do ADB.
 *  Coordenadas estendidas (X:Y:Z:T) com BigInteger: lento comparado ao C, mas o pareamento faz só umas poucas
 *  multiplicações escalares, uma vez na vida. A soma usada (add-2008-hwcd-3) é completa, então serve também para dobrar. */
final class Ed25519 {
    static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    /** Ordem do subgrupo primo. */
    static final BigInteger L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
    static final BigInteger D = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger D2 = D.shiftLeft(1).mod(P);
    private static final BigInteger SQRT_M1 = BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);

    static final class Ponto {
        final BigInteger x, y, z, t;
        Ponto(BigInteger x, BigInteger y, BigInteger z, BigInteger t) { this.x = x; this.y = y; this.z = z; this.t = t; }
    }

    static final Ponto ZERO = new Ponto(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);
    /** Ponto base B (y = 4/5, x par). */
    static final Ponto BASE;
    static {
        BigInteger y = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P);
        BigInteger x = recuperarX(y, 0);
        BASE = new Ponto(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private Ed25519() { }

    /** x a partir de y e do bit de sinal; null se y não está na curva. */
    static BigInteger recuperarX(BigInteger y, int sinal) {
        BigInteger yy = y.multiply(y).mod(P);
        BigInteger u = yy.subtract(BigInteger.ONE).mod(P);
        BigInteger v = D.multiply(yy).add(BigInteger.ONE).mod(P);
        // x = u v^3 (u v^7)^((p-5)/8)
        BigInteger v3 = v.modPow(BigInteger.valueOf(3), P);
        BigInteger v7 = v3.multiply(v3).multiply(v).mod(P);
        BigInteger x = u.multiply(v3).multiply(u.multiply(v7).mod(P).modPow(P.subtract(BigInteger.valueOf(5)).shiftRight(3), P)).mod(P);
        BigInteger vxx = v.multiply(x).multiply(x).mod(P);
        if (!vxx.equals(u)) {
            if (vxx.equals(u.negate().mod(P))) x = x.multiply(SQRT_M1).mod(P);
            else return null;
        }
        if (x.testBit(0) != (sinal == 1)) x = P.subtract(x).mod(P);
        return x;
    }

    static Ponto somar(Ponto a, Ponto b) {
        BigInteger A = a.y.subtract(a.x).multiply(b.y.subtract(b.x)).mod(P);
        BigInteger B = a.y.add(a.x).multiply(b.y.add(b.x)).mod(P);
        BigInteger C = a.t.multiply(D2).multiply(b.t).mod(P);
        BigInteger Dd = a.z.shiftLeft(1).multiply(b.z).mod(P);
        BigInteger E = B.subtract(A), F = Dd.subtract(C), G = Dd.add(C), H = B.add(A);
        return new Ponto(E.multiply(F).mod(P), G.multiply(H).mod(P), F.multiply(G).mod(P), E.multiply(H).mod(P));
    }

    static Ponto negar(Ponto a) { return new Ponto(P.subtract(a.x).mod(P), a.y, a.z, P.subtract(a.t).mod(P)); }

    /** k·a, com k inteiro não negativo de qualquer tamanho (sem reduzir módulo L: os pontos M e N podem ter
     *  componente de ordem pequena, e o BoringSSL multiplica pelo número inteiro). */
    static Ponto multiplicar(Ponto a, BigInteger k) {
        Ponto r = ZERO;
        for (int i = k.bitLength() - 1; i >= 0; i--) {
            r = somar(r, r);
            if (k.testBit(i)) r = somar(r, a);
        }
        return r;
    }

    static boolean iguais(Ponto a, Ponto b) {
        return a.x.multiply(b.z).subtract(b.x.multiply(a.z)).mod(P).signum() == 0
                && a.y.multiply(b.z).subtract(b.y.multiply(a.z)).mod(P).signum() == 0;
    }

    /** 32 bytes: y em little-endian, com o bit mais alto = paridade de x. */
    static byte[] codificar(Ponto a) {
        BigInteger zi = a.z.modInverse(P);
        BigInteger x = a.x.multiply(zi).mod(P), y = a.y.multiply(zi).mod(P);
        byte[] out = paraLE(y, 32);
        if (x.testBit(0)) out[31] |= (byte) 0x80;
        return out;
    }

    /** Decodifica como o x25519_ge_frombytes_vartime do BoringSSL; null se o ponto não está na curva. */
    static Ponto decodificar(byte[] s) {
        if (s == null || s.length != 32) return null;
        byte[] c = s.clone();
        int sinal = (c[31] >> 7) & 1;
        c[31] &= 0x7f;
        BigInteger y = deLE(c).mod(P);
        BigInteger x = recuperarX(y, sinal);
        if (x == null) return null;
        return new Ponto(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    static BigInteger deLE(byte[] b) {
        byte[] be = new byte[b.length + 1];
        for (int i = 0; i < b.length; i++) be[be.length - 1 - i] = b[i];
        return new BigInteger(be);
    }

    static byte[] paraLE(BigInteger v, int n) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[n];
        for (int i = 0; i < be.length && i < n; i++) out[i] = be[be.length - 1 - i];
        return out;
    }
}
