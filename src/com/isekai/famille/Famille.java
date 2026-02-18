package com.isekai.famille;

public class Famille {
    public static final String FLAME = "flame";   // +5% dégâts
    public static final String FROST = "frost";   // +5% réduction dégâts
    public static final String SHADOW = "shadow"; // 1/5 crit x2
    public static final String STORM = "storm";   // +5% XP +5% OR

    public static String normalize(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase();
    }

    public static boolean isValid(String f) {
        return FLAME.equals(f) || FROST.equals(f) || SHADOW.equals(f) || STORM.equals(f);
    }

    public static String description(String f) {
        if (FLAME.equals(f)) return "🔥 Flame : +5% dégâts";
        if (FROST.equals(f)) return "❄ Frost : +5% réduction dégâts reçus";
        if (SHADOW.equals(f)) return "🌑 Shadow : 1/5 critique (x2) sur attaque basique";
        if (STORM.equals(f)) return "⚡ Storm : +5% XP et +5% OR";
        return "Aucune";
    }
}
