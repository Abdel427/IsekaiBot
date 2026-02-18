package com.isekai.gamestate;

public class ShopEntry {

    public int slot;
    public String name;
    public String rarity;
    public int price;

    public ShopEntry(int slot, String name, String rarity, int price) {
        this.slot = slot;
        this.name = name;
        this.rarity = rarity;
        this.price = price;
    }

    @Override
    public String toString() {
        return "Slot " + slot + " | " + name + " (" + rarity + ") - " + price + " gold";
    }
}

