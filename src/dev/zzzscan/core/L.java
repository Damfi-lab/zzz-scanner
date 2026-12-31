package dev.zzzscan.core;

/** Two interface languages: Russian and English. */
public final class L {
    public static volatile boolean russian;

    public static String t(String ru, String en) {
        return russian ? ru : en;
    }
}
