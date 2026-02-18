package com.isekai.player;

import com.isekai.famille.Famille;
import com.isekai.item.Item;

import java.util.ArrayList;
import java.util.List;

public class Player {

    private String id;
    private String name;
    private String classe;

    private int level;
    private int xp;

    private int maxHp;
    private int hp;

    private int attack;
    private int defense;

    // bouclier permanent %
    private int shieldPercent;

    // buffs temporaires combat
    private int tempShieldPercent;
    private int tempAttackBonus;
    private int tempDefenseBonus;

    private int specialsUsed;

    // MMO
    private int gold;
    private int seasonPoints;

    private int pvpWins;
    private int pvpLosses;

    private String bestDonjon;

    // Famille
    private String famille; // flame/frost/shadow/storm/aucune
    private int famillePoints;

    private List<Item> inventory;

    public Player() {
        level = 1;
        xp = 0;
        gold = 0;
        seasonPoints = 0;
        pvpWins = 0;
        pvpLosses = 0;
        bestDonjon = "Aucun";
        famille = "aucune";
        famillePoints = 0;
        inventory = new ArrayList<Item>();
    }

    public Player(String id, String name, String classe) {
        this();
        this.id = id;
        this.name = name;
        this.classe = (classe == null ? "" : classe.trim().toLowerCase());
        initBaseStats();
        this.hp = this.maxHp;
    }

    private void initBaseStats() {
        if ("assassin".equals(classe)) {
            maxHp = 90;  attack = 15; defense = 5;  shieldPercent = 0;
        } else if ("tank".equals(classe)) {
            maxHp = 140; attack = 8;  defense = 12; shieldPercent = 5;
        } else if ("healer".equals(classe)) {
            maxHp = 110; attack = 7;  defense = 8;  shieldPercent = 0;
        } else if ("guerrier".equals(classe)) {
            maxHp = 120; attack = 12; defense = 10; shieldPercent = 0;
        } else {
            maxHp = 100; attack = 10; defense = 6;  shieldPercent = 0;
        }
    }

    // ===== PROGRESSION =====

    public void gainXp(int amount) {
        if (amount <= 0) return;

        if (Famille.STORM.equals(famille)) {
            amount = amount + (amount * 5 / 100);
        }

        xp += amount;

        int needed = level * 100;
        while (xp >= needed) {
            xp -= needed;
            levelUp();
            needed = level * 100;
        }
    }

    private void levelUp() {
        level++;

        // +1 partout (et +5 HP max)
        maxHp += 5;
        attack += 1;
        defense += 1;

        // bonus classe
        if ("assassin".equals(classe)) attack += 3;
        else if ("tank".equals(classe)) defense += 2;
        else if ("healer".equals(classe)) maxHp += 5;
        else if ("guerrier".equals(classe)) attack += 2;

        hp = maxHp;
    }

    // ===== COMBAT =====

    public int dealDamage() {
        int dmg = attack + tempAttackBonus;

        if (Famille.FLAME.equals(famille)) dmg = dmg + (dmg * 5 / 100);

        return dmg;
    }

    public void takeDamage(int damage) {
        if (damage < 0) damage = 0;

        int afterDef = damage - (defense + tempDefenseBonus);
        if (afterDef < 0) afterDef = 0;

        int totalShield = clampShield(shieldPercent + tempShieldPercent);

        if (Famille.FROST.equals(famille)) totalShield = clampShield(totalShield + 5);

        int reduced = afterDef - (afterDef * totalShield / 100);
        if (reduced < 0) reduced = 0;

        hp -= reduced;
        if (hp < 0) hp = 0;
    }

    private int clampShield(int v) {
        if (v < 0) return 0;
        if (v > 50) return 50;
        return v;
    }

    public boolean isDead() { return hp <= 0; }

    public void fullHeal() { hp = maxHp; }

    public void heal(int amount) {
        if (amount <= 0) return;
        hp += amount;
        if (hp > maxHp) hp = maxHp;
    }

    public void addShieldPercent(int amount) {
        if (amount <= 0) return;
        shieldPercent = clampShield(shieldPercent + amount);
    }

    public void addTempShieldPercent(int amount) {
        if (amount <= 0) return;
        tempShieldPercent = clampShield(tempShieldPercent + amount);
    }

    public void addTempAttack(int amount) {
        if (amount <= 0) return;
        tempAttackBonus += amount;
    }

    public void addTempDefense(int amount) {
        if (amount <= 0) return;
        tempDefenseBonus += amount;
    }

    public void resetTempBuffs() {
        tempShieldPercent = 0;
        tempAttackBonus = 0;
        tempDefenseBonus = 0;
    }

    public void resetCombat() {
        specialsUsed = 0;
        resetTempBuffs();
    }

    public void useSpecial() { specialsUsed++; }

    // ===== INVENTAIRE / OBJETS =====
    public void addItem(Item item) {
        if (item != null) inventory.add(item);
    }

    // effets temporaires combat (pas permanent)
    public String useItem(Item item) {
        if (item == null) return "❌ Objet invalide.";

        if (item.getType() == Item.Type.HEAL) {
            int before = hp;
            heal(item.getValue());
            return "🧪 Heal +" + (hp - before) + " (" + hp + "/" + maxHp + ")";

        } else if (item.getType() == Item.Type.DEF) {
            int addDef = Math.max(2, item.getValue() / 10); // 120 => 12 def temp
            addTempDefense(addDef);
            return "🛡 DEF +" + addDef + " (temp combat)";

        } else {
            int addAtk = Math.max(5, item.getValue());
            addTempAttack(addAtk);
            return "⚔ ATK +" + addAtk + " (temp combat)";
        }
    }

    // ===== OR / SAISON / FAMILLE =====
    public void addGold(int amount) {
        if (amount <= 0) return;

        if (Famille.STORM.equals(famille)) amount = amount + (amount * 5 / 100);

        gold += amount;
        if (gold < 0) gold = 0;
    }

    public boolean spendGold(int amount) {
        if (amount <= 0) return true;
        if (gold < amount) return false;
        gold -= amount;
        return true;
    }

    public void addSeasonPoints(int sp) {
        seasonPoints += sp;
        if (seasonPoints < 0) seasonPoints = 0;
    }

    public void resetSeasonPoints() { seasonPoints = 0; }

    public void addFamillePoints(int fp) {
        famillePoints += fp;
        if (famillePoints < 0) famillePoints = 0;
    }

    public void pvpWin() { pvpWins++; }
    public void pvpLoss() { pvpLosses++; }

    // ===== STATS =====
    public String getStats() {
        return "Nom: " + name +
                "\nClasse: " + classe +
                "\nNiveau: " + level +
                "\nXP: " + xp + "/" + (level * 100) +
                "\nHP: " + hp + "/" + maxHp +
                "\nATK: " + attack + " (+temp " + tempAttackBonus + ")" +
                "\nDEF: " + defense + " (+temp " + tempDefenseBonus + ")" +
                "\nShield: " + shieldPercent + "% (+temp " + tempShieldPercent + "%)" +
                "\nOr: " + gold +
                "\nFamille: " + famille +
                "\nPoints Famille: " + famillePoints +
                "\nSeason Points: " + seasonPoints +
                "\nPvP: " + pvpWins + "W/" + pvpLosses + "L" +
                "\nMeilleur Donjon: " + bestDonjon;
    }

    // ===== GETTERS/SETTERS =====
    public String getId() { return id; }
    public String getName() { return name; }
    public String getClasse() { return classe; }

    public int getLevel() { return level; }
    public int getHp() { return hp; }
    public int getMaxHp() { return maxHp; }

    public int getGold() { return gold; }
    public int getSeasonPoints() { return seasonPoints; }

    public int getSpecialsUsed() { return specialsUsed; }

    public String getBestDonjon() { return bestDonjon; }
    public void setBestDonjon(String r) { bestDonjon = (r == null ? "Aucun" : r); }

    public List<Item> getInventory() { return inventory; }
    public void setInventory(List<Item> inv) {
        inventory = (inv == null ? new ArrayList<Item>() : inv);
    }

    public String getFamille() { return famille; }
    public void setFamille(String f) { famille = (f == null ? "aucune" : f); }

    public int getFamillePoints() { return famillePoints; }

    // Shadow crit helper
    public boolean hasShadowCrit() { return Famille.SHADOW.equals(famille); }
}
