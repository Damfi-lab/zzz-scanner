package dev.zzzscan.core;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.RSAPrivateCrtKeySpec;
import javax.crypto.Cipher;

/** Ports of crypto/xorpad.hpp, crypto/crandom.hpp and crypto/rsa.hpp. */
public final class Crypto {
    public static final int PAD_SIZE = 4096;

    /** XOR pad produced by MT19937-64. */
    public static byte[] pad(long seed, boolean bigEndian) {
        long[] mt = new long[312];
        mt[0] = seed;
        for (int i = 1; i < 312; i++) mt[i] = 6364136223846793005L * (mt[i - 1] ^ (mt[i - 1] >>> 62)) + i;
        int index = 312;
        byte[] pad = new byte[PAD_SIZE];
        for (int n = 0; n < PAD_SIZE / 8; n++) {
            if (index >= 312) {
                for (int i = 0; i < 312; i++) {
                    long x = (mt[i] & 0xFFFFFFFF80000000L) | (mt[(i + 1) % 312] & 0x7FFFFFFFL);
                    long xa = x >>> 1;
                    if ((x & 1) != 0) xa ^= 0xB5026F5AA96619E9L;
                    mt[i] = mt[(i + 156) % 312] ^ xa;
                }
                index = 0;
            }
            long y = mt[index++];
            y ^= (y >>> 29) & 0x5555555555555555L;
            y ^= (y << 17) & 0x71D67FFFEDA60000L;
            y ^= (y << 37) & 0xFFF7EEE000000000L;
            y ^= y >>> 43;
            for (int b = 0; b < 8; b++) pad[n * 8 + b] = (byte) (y >>> (8 * (bigEndian ? 7 - b : b)));
        }
        return pad;
    }

    public static byte[] xor(byte[] data, byte[] pad) {
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) out[i] = (byte) (data[i] ^ pad[i % pad.length]);
        return out;
    }

    /** First value of C# System.Random(seed).Next(int.MaxValue). */
    public static int csRandomFirst(int seed) {
        final int big = Integer.MAX_VALUE;
        int[] a = new int[56];
        int mj = 161803398 - (seed == Integer.MIN_VALUE ? big : Math.abs(seed));
        a[55] = mj;
        int mk = 1;
        for (int i = 1; i < 55; i++) {
            int ii = (21 * i) % 55;
            a[ii] = mk;
            mk = mj - mk;
            if (mk < 0) mk += big;
            mj = a[ii];
        }
        for (int k = 0; k < 4; k++) {
            for (int i = 1; i < 56; i++) {
                a[i] -= a[1 + (i + 30) % 55];
                if (a[i] < 0) a[i] += big;
            }
        }
        int ret = a[1] - a[22];
        if (ret == big) ret -= 1;
        if (ret < 0) ret += big;
        return (int) ((double) ret * (1.0 / (double) big) * (double) big);
    }

    public static long clientRandKey(long unixSeconds) {
        return clientRandKeyFromSeed((int) (unixSeconds + 62135596800L));
    }

    public static long clientRandKeyFromSeed(int seed) {
        return ((long) csRandomFirst(seed) << 32) | (seed & 0xFFFFFFFFL);
    }

    // The game client's private key, as published in crypto/key.hpp of the original project.
    static final String[] KEY = {
        "rkQoCtGS5YSrzxm89Wq3GSR/uw5AJDwGqu+tkXViZwOF8H6xgL7KPi2OVATHCoaNFLTAD5nlLSjg0pHEAqHafvXtzj4Gh8tvF2A6/8yB5ceT3Oszo9UR5d7hsI55sxb37QUpQLHYoxKs79FohJ74Z5V2LgSY+0XvbGxMHxhxHTc=",
        "AQAB",
        "dBCe3r3Aaa9YQsIwsP/XXR6LGAmgvMFh631gi62z0UpubcPj8wyfZJQw5FKeQqtk0XKlLH7iPZapTnWZJ+umuqf84RcuilwItH3yTrJw8PeIIxuKE8E+TknKni2I7SYyKpuuRbW96DC5WhHS4QNRbNwoyCQPfK0WobQItAWuWFk=",
        "59AY/wNEm513fJDXqnnz5D8VrwLnAAPPhiKAy+RsjPh1MDFt2clTQOdL7z1RWwh1fFF819bIUixDJZXie3l9zQ==",
        "wHLxcB3N2s/GJgco35bEJPQkrv184PXnJRO2cTxCR8ZTrN62oKZbzD/6j5EcZA6hUou+YjhPLsqcaFJVI2DjEw==",
        "CjugbtlpFOl9lc0bCBZ8Eq5KOcCKC/EfHw+02ctKk2qAWdFExSFjAHF1Y6k0Ry13ajZ6qVh83UvA5w7XwZWaXQ==",
        "iXUQEj6XfESPiTXv8dOkAakIUpzoB15cXNU5qKOby9xSg9UHqLNqOfcwpj7FgooYm/cIYutJU2iQUssL2JspVQ==",
        "iqKJhcUaI7xpqzi5w2H61jSxrBOpsjLGeci2IB7Gjt8gmi9NtZyS05FMzVNv9PRDDuGzv0hpezhyq43VG0QLzA==",
    };

    static BigInteger big(int i) { return new BigInteger(1, Base64.decode(KEY[i])); }

    private static PrivateKey privateKey;

    public static synchronized byte[] rsaDecrypt(byte[] block) throws Exception {
        if (privateKey == null) {
            privateKey = KeyFactory.getInstance("RSA").generatePrivate(new RSAPrivateCrtKeySpec(
                    big(0), big(1), big(2), big(3), big(4), big(5), big(6), big(7)));
        }
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.DECRYPT_MODE, privateKey);
        return c.doFinal(block);
    }
}
