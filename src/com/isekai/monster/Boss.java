package com.isekai.monster;

import java.util.Random;

public class Boss extends Monster {
    private final Random random = new Random();

    public Boss(String name, String rank) {
        super(name, true, rank);
    }

    @Override
    public int bossSpecialDamage() {
        // 25% chance : +50% dégâts
        if (random.nextInt(100) < 25) {
            return dmg + (dmg / 2);
        }
        return 0;
    }
}
