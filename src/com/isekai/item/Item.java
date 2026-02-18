package com.isekai.item;

import java.util.Random;

public class Item {
    public enum Type { HEAL, DEF, ATK }

    private String name;
    private Type type;
    private int value;
    private String rarity;

    public Item() {}

    public Item(String name, Type type, int value, String rarity) {
        this.name = name;
        this.type = type;
        this.value = value;
        this.rarity = rarity;
    }

    public String getName() { return name; }
    public Type getType() { return type; }
    public int getValue() { return value; }
    public String getRarity() { return rarity; }

    public String display() {
        return "🎁 [" + rarity + "] " + name + " (+" + value + " " + type + ")";
    }

    public static Item randomDrop() {
        Random r = new Random();
        int roll = r.nextInt(100);

        if (roll < 55) return new Item("Potion Soin", Type.HEAL, 25, "Commun");
        if (roll < 80) return new Item("Potion Grande", Type.HEAL, 60, "Rare");
        if (roll < 93) return new Item("Rune Shield", Type.DEF, 120, "Épique");     // 120 => +12 DEF temp
        if (roll < 99) return new Item("Poison", Type.ATK, 20, "Légendaire");
        return new Item("Relique Ancienne", Type.ATK, 35, "Mythique");
    }
}
