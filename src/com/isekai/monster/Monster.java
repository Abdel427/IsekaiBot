package com.isekai.monster;

public class Monster {
    protected String name;
    protected int hp;
    protected int maxHp;
    protected int dmg;
    protected boolean boss;
    protected String rank;

    public Monster() {}

    public Monster(String name, boolean boss, String rank) {
        this.name = name;
        this.boss = boss;
        this.rank = rank;

        int mult = rankMult(rank);

        if (!boss) {
            maxHp = 60 * mult;
            dmg = 10 * mult;
        } else {
            maxHp = 180 * mult;
            dmg = 16 * mult;
        }
        hp = maxHp;
    }

    protected int rankMult(String r) {
        if ("E".equals(r)) return 1;
        if ("D".equals(r)) return 2;
        if ("C".equals(r)) return 3;
        if ("B".equals(r)) return 4;
        if ("A".equals(r)) return 6;
        if ("S".equals(r)) return 9;
        return 1;
    }

    public String getName() { return name; }
    public int getHp() { return hp; }

    public int dealDamage() { return dmg; }

    public void takeDamage(int amount) {
        hp -= amount;
        if (hp < 0) hp = 0;
    }

    public boolean isDead() { return hp <= 0; }

    public String hpBar() { return "(" + hp + "/" + maxHp + " HP)"; }

    public int bossSpecialDamage() { return 0; }
}
