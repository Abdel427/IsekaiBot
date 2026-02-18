package com.isekai.guild;

public class Guild {

    public static final String GUERRIER = "Guerrier";
    public static final String SAGE = "Sage";
    public static final String CHASSEUR = "Chasseur";
    public static final String MARCHAND = "Marchand";

    public static boolean isValid(String name) {
        if (name == null) return false;
        String n = name.trim().toLowerCase();
        return n.equals("guerrier") || n.equals("sage") || n.equals("chasseur") || n.equals("marchand");
    }

    public static String normalize(String name) {
        if (name == null) return "Aucune";
        String n = name.trim().toLowerCase();
        if (n.equals("guerrier")) return GUERRIER;
        if (n.equals("sage")) return SAGE;
        if (n.equals("chasseur")) return CHASSEUR;
        if (n.equals("marchand")) return MARCHAND;
        return "Aucune";
    }

    public static String passiveDescription(String g) {
        if (g == null) return "Aucune";
        if (g.equals(GUERRIER)) return "🛡 Guerrier: bouclier + objets DEF plus forts";
        if (g.equals(SAGE)) return "✨ Sage: +2 utilisations de !special (donc 4)";
        if (g.equals(CHASSEUR)) return "🎯 Chasseur: 1/3 critique x2 sur !attack";
        if (g.equals(MARCHAND)) return "💰 Marchand: +10 XP après victoire";
        return "Aucune";
    }
}

