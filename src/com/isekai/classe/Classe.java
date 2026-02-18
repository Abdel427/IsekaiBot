package com.isekai.classe;

public class Classe {
    public static String normalize(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase();
    }

    public static boolean isValid(String c) {
        return "assassin".equals(c) || "tank".equals(c) || "healer".equals(c) || "guerrier".equals(c);
    }
}
