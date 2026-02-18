package com.isekai.donjon;

import com.isekai.item.Item;
import com.isekai.monster.Boss;
import com.isekai.monster.Monster;
import com.isekai.player.Player;

import java.util.ArrayList;
import java.util.List;

public class Donjon {

    public static class EndResult {
        public final boolean finished;
        public final boolean success;
        public final String message;

        public EndResult(boolean finished, boolean success, String message) {
            this.finished = finished;
            this.success = success;
            this.message = message;
        }
    }

    private final String rank;
    private boolean started = false;
    private int turn = 1;

    private final List<Player> players = new ArrayList<Player>();
    private final List<Monster> monsters = new ArrayList<Monster>();
    private Monster boss;

    public Donjon(String rank) {
        this.rank = rank.toUpperCase();
        generateMonsters();
    }

    public boolean join(Player p) {
        if (started) return false;
        if (players.size() >= 4) return false;
        if (players.contains(p)) return false;
        players.add(p);
        return true;
    }

    public boolean start() {
        if (started) return false;
        if (players.isEmpty()) return false;

        started = true;
        turn = 1;
        for (Player p : players) p.resetCombat();
        return true;
    }

    public boolean hasStarted() { return started; }
    public List<Player> getPlayers() { return players; }
    public String getRank() { return rank; }

    public Monster getCurrentEnemy() {
        if (!monsters.isEmpty()) return monsters.get(0);
        return boss;
    }

    public boolean playerHitEnemy(int dmg) {
        Monster e = getCurrentEnemy();
        if (e == null) return false;
        e.takeDamage(dmg);
        return e.isDead();
    }

    public String enemyAttackAllAlive() {
        Monster e = getCurrentEnemy();
        if (e == null) return "";

        StringBuilder sb = new StringBuilder();

        for (Player pl : players) {
            if (pl.isDead()) continue;

            int dmg = e.dealDamage();
            int special = e.bossSpecialDamage();
            if (special > 0) dmg = special;

            pl.takeDamage(dmg);

            sb.append("👹 ").append(e.getName())
                    .append(" frappe ").append(pl.getName())
                    .append(" → ").append(dmg)
                    .append(" (HP ").append(pl.getHp()).append("/").append(pl.getMaxHp()).append(")\n");
        }

        // reset buffs temporaires après l'attaque ennemie (shield temp, etc)
        for (Player pl : players) pl.resetTempBuffs();

        return sb.toString();
    }

    public EndResult checkProgress() {
        if (!monsters.isEmpty() && monsters.get(0).isDead()) {
            monsters.remove(0);

            if (monsters.isEmpty()) {
                boss = new Boss("Boss Rang " + rank, rank);
                return new EndResult(false, false, "👑 Le boss apparaît ! " + boss.getName() + " " + boss.hpBar());
            }

            Monster next = monsters.get(0);
            return new EndResult(false, false, "✅ Monstre vaincu ! Nouveau monstre: " + next.getName() + " " + next.hpBar());
        }

        if (boss != null && boss.isDead()) {
            return new EndResult(true, true, "🎉 BOSS VAINCU !");
        }

        boolean allDead = true;
        for (Player p : players) {
            if (!p.isDead()) { allDead = false; break; }
        }
        if (allDead) return new EndResult(true, false, "💀 Donjon échoué… Tous les joueurs sont morts.");

        return new EndResult(false, false, "");
    }

    public int xpEach() {
        int baseE = baseXpRankE(players.size());
        return baseE * rankMultiplier();
    }

    public int goldEach() {
        return xpEach() / 2;
    }

    public int seasonPointsReward() {
        if (rank.equals("E")) return 5;
        if (rank.equals("D")) return 10;
        if (rank.equals("C")) return 20;
        if (rank.equals("B")) return 35;
        if (rank.equals("A")) return 55;
        if (rank.equals("S")) return 80;
        return 5;
    }

    private int baseXpRankE(int partySize) {
        if (partySize >= 4) return 50;
        if (partySize == 3) return 75;
        if (partySize == 2) return 100;
        return 200;
    }

    private int rankMultiplier() {
        if (rank.equals("E")) return 1;
        if (rank.equals("D")) return 2;
        if (rank.equals("C")) return 3;
        if (rank.equals("B")) return 4;
        if (rank.equals("A")) return 6;
        if (rank.equals("S")) return 9;
        return 1;
    }

    public String statusTurnText() {
        StringBuilder sb = new StringBuilder();
        sb.append("📢 Tour ").append(turn).append("\n");

        Monster e = getCurrentEnemy();
        if (e != null) sb.append("👹 Ennemi: ").append(e.getName()).append(" ").append(e.hpBar()).append("\n");

        sb.append("👥 Joueurs:\n");
        for (Player p : players) {
            sb.append("• ").append(p.getName())
                    .append(" (").append(p.getClasse()).append(") ")
                    .append("HP ").append(p.getHp()).append("/").append(p.getMaxHp())
                    .append(p.isDead() ? " ☠️" : "")
                    .append("\n");
        }
        return sb.toString();
    }

    public void nextTurn() { turn++; }

    private void generateMonsters() {
        monsters.add(new Monster("Slime", false, rank));
        monsters.add(new Monster("Gobelin", false, rank));
    }

    public Item loot() { return Item.randomDrop(); }
}
