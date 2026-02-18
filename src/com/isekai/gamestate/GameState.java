package com.isekai.gamestate;

import java.io.*;
import java.time.LocalDate;
import java.util.*;

/**
 * GameState : TOUT en 1 fichier (players + shop + donjons + pvp + familles + ladder + save)
 */
public class GameState {

    // =========================
    // CONFIG / SAVE
    // =========================
    private static final String SAVE_FILE = "isekai_save.ser";

    public void saveNow() {
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(SAVE_FILE))) {
            out.writeObject(data);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void loadIfExists() {
        File f = new File(SAVE_FILE);
        if (!f.exists()) return;
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(f))) {
            SaveModel loaded = (SaveModel) in.readObject();
            data.players = loaded.players;
            data.dailyShop = loaded.dailyShop;
            data.shopDay = loaded.shopDay;
            data.seasonId = loaded.seasonId;
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // =========================
    // DATA MODEL
    // =========================
    private static class SaveModel implements Serializable {
        Map<String, PlayerData> players = new HashMap<>();

        List<ShopEntry> dailyShop = new ArrayList<>();
        String shopDay = "";

        int seasonId = 1;
    }

    private final SaveModel data = new SaveModel();

    // Runtime-only (pas sauvegardé)
    private final transient Random rng = new Random();
    private final Map<String, DungeonRun> activeDungeonsByChannel = new HashMap<>(); // 1 donjon par salon
    private final Map<String, PvpMatch> activePvpByChannel = new HashMap<>();       // 1 pvp par salon
    private final Map<String, PvpRequest> pendingPvp = new HashMap<>();            // key: channelId

    // =========================
    // ENUMS
    // =========================
    public enum PlayerClass { GUERRIER, TANK, ASSASSIN, HEALER }
    public enum Family { AURORA, NOX, TERRA, INFERNA } // 4 familles
    public enum Rarity { COMMUN, RARE, EPIQUE, LEGENDAIRE }
    public enum ItemType { HEAL_POTION, FORTIFY_POTION, VENOM }
    public enum DungeonRank { E, D, C, B, A, S }

    // =========================
    // PLAYER
    // =========================
    public static class PlayerData implements Serializable {
        public final String userId;

        public String name = "Aventurier";
        public int level = 1;
        public int xp = 0;

        public int gold = 0;

        public PlayerClass clazz = PlayerClass.GUERRIER;

        public int maxHp = 25;
        public int hp = 25;
        public int atk = 5;
        public int def = 0;

        // Famille
        public Family family = null;

        // Ladder
        public int seasonPoints = 0;

        // Combat flags
        public double nextHitMultiplier = 1.0;  // Assassin x3
        public boolean nextHitFortified = false; // ignore prochain dégât subi
        public int bonusDmgNextHit = 0;         // venin +X

        // Inventory simple
        public Map<String, Integer> inventory = new HashMap<>();

        public PlayerData(String userId) {
            this.userId = userId;
        }
    }

    public PlayerData getPlayer(String userId) {
        return data.players.computeIfAbsent(userId, PlayerData::new);
    }

    public boolean hasPlayer(String userId) {
        return data.players.containsKey(userId);
    }

    // =========================
    // FAMILIES (lvl 5)
    // =========================
    public String joinFamily(String userId, Family fam) {
        PlayerData p = getPlayer(userId);
        if (p.level < 5) return "❌ Tu dois être **niveau 5** pour rejoindre une famille.";
        if (p.family != null) return "❌ Tu as déjà une famille : **" + p.family + "**.";
        p.family = fam;
        saveNow();
        return "✅ Tu rejoins la famille **" + fam + "** !";
    }

    // Boosts familles (exemple)
    public String familyBoostDesc(Family f) {
        return switch (f) {
            case AURORA -> "✨ +10% soins reçus";
            case NOX -> "🩸 +10% dégâts (PvE)";
            case TERRA -> "🛡️ +1 DEF permanent";
            case INFERNA -> "🔥 +5% critique (PvP)";
        };
    }

    // =========================
    // XP / LEVEL
    // =========================
    public void addXp(String userId, int amount) {
        PlayerData p = getPlayer(userId);
        p.xp += Math.max(0, amount);

        while (p.xp >= xpNeeded(p.level)) {
            p.xp -= xpNeeded(p.level);
            p.level++;
            applyLevelUp(p);
        }
        saveNow();
    }

    private int xpNeeded(int level) {
        return 50 + (level * 25);
    }

    private void applyLevelUp(PlayerData p) {
        // Stats de base par level
        p.maxHp += 2;
        p.atk += 1;
        p.hp = p.maxHp;

        // Bonus de classe tous les 10 niveaux
        if (p.level % 10 == 0) {
            switch (p.clazz) {
                case HEALER -> p.maxHp += 10;           // “spécial” heal +10hp (simplifié)
                case ASSASSIN -> {}                     // spécial x3 (déjà géré en combat)
                case TANK -> {}                         // bouclier alliés (en donjon, côté BotCommands)
                case GUERRIER -> p.atk += 2;            // attaque basique augmente
            }
            p.hp = p.maxHp;
        }
    }

    // =========================
    // SHOP DAILY
    // =========================
    public static class ShopEntry implements Serializable {
        public int slot;              // 1..5
        public String name;
        public ItemType type;
        public Rarity rarity;
        public int price;

        public int healAmount;        // HEAL_POTION
        public int venomBonus;        // VENOM

        public ShopEntry(int slot, String name, ItemType type, Rarity rarity, int price) {
            this.slot = slot;
            this.name = name;
            this.type = type;
            this.rarity = rarity;
            this.price = price;
        }

        public String display() {
            String eff = switch (type) {
                case HEAL_POTION -> "🧪 Heal +" + healAmount;
                case FORTIFY_POTION -> "🛡️ Prochain dégât = 0 (combat)";
                case VENOM -> "☠️ Prochain coup +" + venomBonus + " dmg";
            };
            return "#" + slot + " **" + name + "** [" + rarity + "] - **" + price + "💰** — " + eff;
        }
    }

    public void ensureDailyShop() {
        String today = LocalDate.now().toString();
        if (today.equals(data.shopDay) && !data.dailyShop.isEmpty()) return;

        data.shopDay = today;
        data.dailyShop.clear();

        // seed stable par jour
        Random dayRng = new Random(today.hashCode());

        for (int i = 1; i <= 5; i++) {
            data.dailyShop.add(randomShopEntry(dayRng, i));
        }
        saveNow();
    }

    private ShopEntry randomShopEntry(Random r, int slot) {
        // types
        ItemType type = switch (r.nextInt(3)) {
            case 0 -> ItemType.HEAL_POTION;
            case 1 -> ItemType.FORTIFY_POTION;
            default -> ItemType.VENOM;
        };

        Rarity rarity = rollRarity(r);

        String name = switch (type) {
            case HEAL_POTION -> "Potion de soin";
            case FORTIFY_POTION -> "Potion de renforcement";
            case VENOM -> "Venin";
        };

        int basePrice = switch (type) {
            case HEAL_POTION -> 40;
            case FORTIFY_POTION -> 80;
            case VENOM -> 55;
        };

        double mult = rarityMultiplier(rarity);
        int price = (int) Math.round(basePrice * mult);

        ShopEntry e = new ShopEntry(slot, name, type, rarity, price);

        // efficacité dépend aussi de la rareté (IMPORTANT)
        if (type == ItemType.HEAL_POTION) {
            e.healAmount = (int) Math.round(12 * mult); // commun 12, rare ~18, épique ~26, lég ~36
        }
        if (type == ItemType.VENOM) {
            e.venomBonus = (int) Math.round(5 * mult);  // commun 5, rare ~8, épique ~11, lég ~15
        }

        // Fortify : pas besoin rareté => mais on garde rareté pour prix/collection
        return e;
    }

    private Rarity rollRarity(Random r) {
        int x = r.nextInt(100);
        if (x < 55) return Rarity.COMMUN;
        if (x < 80) return Rarity.RARE;
        if (x < 95) return Rarity.EPIQUE;
        return Rarity.LEGENDAIRE;
    }

    private double rarityMultiplier(Rarity ra) {
        return switch (ra) {
            case COMMUN -> 1.0;
            case RARE -> 1.5;
            case EPIQUE -> 2.2;
            case LEGENDAIRE -> 3.0;
        };
    }

    public List<ShopEntry> getDailyShop() {
        ensureDailyShop();
        return Collections.unmodifiableList(data.dailyShop);
    }

    public String buy(String userId, int slot) {
        ensureDailyShop();
        PlayerData p = getPlayer(userId);

        ShopEntry entry = null;
        for (ShopEntry e : data.dailyShop) {
            if (e.slot == slot) { entry = e; break; }
        }
        if (entry == null) return "❌ Slot invalide.";

        if (p.gold < entry.price) return "❌ Pas assez d’or. Tu as " + p.gold + "💰.";

        p.gold -= entry.price;

        // item key unique
        String key = entry.type.name() + "_" + entry.rarity.name();
        p.inventory.put(key, p.inventory.getOrDefault(key, 0) + 1);

        saveNow();
        return "✅ Achat : **" + entry.name + "** [" + entry.rarity + "] pour **" + entry.price + "💰**.";
    }

    // =========================
    // DUNGEON (1 par salon)
    // =========================
    public static class DungeonRun {
        public String channelId;
        public DungeonRank rank;
        public List<String> party = new ArrayList<>();

        public int monsterHp;
        public int monsterMaxHp;
        public int monsterAtk;

        public int turnIndex = 0; // qui joue
        public boolean finished = false;

        public DungeonRun(String channelId, DungeonRank rank) {
            this.channelId = channelId;
            this.rank = rank;
        }
    }

    public String startDungeon(String channelId, String userId, DungeonRank rank) {
        if (activeDungeonsByChannel.containsKey(channelId))
            return "❌ Il y a déjà un donjon dans ce salon. (1 donjon par salon)";

        DungeonRun run = new DungeonRun(channelId, rank);
        run.party.add(userId);

        // stats monstre par rang
        int baseHp = switch (rank) {
            case E -> 60;
            case D -> 90;
            case C -> 130;
            case B -> 190;
            case A -> 260;
            case S -> 360;
        };
        int baseAtk = switch (rank) {
            case E -> 6;
            case D -> 8;
            case C -> 11;
            case B -> 14;
            case A -> 18;
            case S -> 24;
        };

        run.monsterMaxHp = baseHp;
        run.monsterHp = baseHp;
        run.monsterAtk = baseAtk;

        // reset hp party au start
        PlayerData leader = getPlayer(userId);
        leader.hp = leader.maxHp;

        activeDungeonsByChannel.put(channelId, run);
        return "✅ Donjon **" + rank + "** lancé ! Tape `.join` pour rejoindre. (Max 4)\n" +
                "🎯 Tour de : " + mention(userId);
    }

    public String joinDungeon(String channelId, String userId) {
        DungeonRun run = activeDungeonsByChannel.get(channelId);
        if (run == null) return "❌ Aucun donjon dans ce salon.";
        if (run.finished) return "❌ Donjon terminé.";
        if (run.party.contains(userId)) return "❌ Tu es déjà dans l'équipe.";
        if (run.party.size() >= 4) return "❌ Équipe déjà complète (4).";

        PlayerData p = getPlayer(userId);
        p.hp = p.maxHp; // heal full en entrant
        run.party.add(userId);

        return "✅ " + mention(userId) + " rejoint le donjon ! (" + run.party.size() + "/4)";
    }

    public String dungeonStatus(String channelId) {
        DungeonRun run = activeDungeonsByChannel.get(channelId);
        if (run == null) return "❌ Aucun donjon ici.";

        StringBuilder sb = new StringBuilder();
        sb.append("🏰 **Donjon ").append(run.rank).append("**\n");
        sb.append("👾 Monstre: ").append(run.monsterHp).append("/").append(run.monsterMaxHp)
                .append(" HP | ATK ").append(run.monsterAtk).append("\n");

        sb.append("👥 Équipe:\n");
        for (String uid : run.party) {
            PlayerData p = getPlayer(uid);
            sb.append("- ").append(mention(uid)).append(" : ").append(p.hp).append("/").append(p.maxHp).append(" HP\n");
        }

        sb.append("➡️ Tour: ").append(mention(run.party.get(run.turnIndex)));
        return sb.toString();
    }

    // Actions donjon : attack / special / use / pass
    public String dungeonAction(String channelId, String userId, String action, Integer arg) {
        DungeonRun run = activeDungeonsByChannel.get(channelId);
        if (run == null) return "❌ Aucun donjon.";
        if (run.finished) return "❌ Donjon terminé.";
        if (!run.party.contains(userId)) return "❌ Tu n'es pas dans ce donjon.";

        String current = run.party.get(run.turnIndex);
        if (!current.equals(userId)) return "❌ Ce n'est pas ton tour.";

        PlayerData p = getPlayer(userId);

        // Use ne compte pas comme action => on autorise plusieurs use, mais 1 action "attack/special/pass"
        String a = action.toLowerCase(Locale.ROOT);

        if (a.equals("use")) {
            if (arg == null) return "❌ `.use <slotInventaire>` (ici simplifié: tu donnes le KEY index)";
            return useCombatItem(p, arg);
        }

        if (a.equals("attack")) {
            int dmg = calcDamage(p);
            run.monsterHp -= dmg;
            String msg = "⚔️ " + mention(userId) + " attaque et inflige **" + dmg + "** dégâts.";

            if (run.monsterHp <= 0) {
                run.monsterHp = 0;
                run.finished = true;

                // récompenses xp (rang E exemple + scaling)
                int baseXp = switch (run.rank) {
                    case E -> 200;
                    case D -> 320;
                    case C -> 480;
                    case B -> 700;
                    case A -> 950;
                    case S -> 1300;
                };

                // xp par nb joueurs (comme tu as dit)
                int n = run.party.size();
                int xpEach = switch (n) {
                    case 1 -> baseXp;
                    case 2 -> (int) Math.round(baseXp * 0.50);
                    case 3 -> (int) Math.round(baseXp * 0.375);
                    default -> (int) Math.round(baseXp * 0.30);
                };

                int goldEach = (int) Math.round((30 + baseXp * 0.15) / Math.max(1, n));

                for (String uid : run.party) {
                    addXp(uid, xpEach);
                    addGold(uid, goldEach);
                    // heal full après donjon
                    PlayerData pp = getPlayer(uid);
                    pp.hp = pp.maxHp;
                    resetCombatFlags(pp);
                }

                activeDungeonsByChannel.remove(channelId);
                return msg + "\n🏆 **Donjon réussi !**\n" +
                        "🎁 Récompenses: **" + xpEach + " XP** et **" + goldEach + "💰** chacun.\n" +
                        "✅ Tout le monde est soigné à fond.";
            }

            // Tour monstre (simple) après action joueur
            String mon = monsterTurn(run);
            nextTurn(run);
            return msg + "\n" + mon + "\n➡️ Tour: " + mention(run.party.get(run.turnIndex));
        }

        if (a.equals("special")) {
            // exemples : Assassin x3 prochain coup / Healer heal / Tank shield buff (simplifié) / Guerrier buff dmg
            String res = useSpecialInFight(p, run);
            if (run.finished) {
                activeDungeonsByChannel.remove(channelId);
                return res;
            }
            String mon = monsterTurn(run);
            nextTurn(run);
            return res + "\n" + mon + "\n➡️ Tour: " + mention(run.party.get(run.turnIndex));
        }

        if (a.equals("pass")) {
            String mon = monsterTurn(run);
            nextTurn(run);
            return "⏭️ " + mention(userId) + " passe.\n" + mon + "\n➡️ Tour: " + mention(run.party.get(run.turnIndex));
        }

        return "❌ Action inconnue (attack/special/use/pass).";
    }

    private void addGold(String uid, int goldEach) {
    }

    private void nextTurn(DungeonRun run) {
        // skip morts
        int tries = 0;
        do {
            run.turnIndex = (run.turnIndex + 1) % run.party.size();
            tries++;
            if (tries > 10) break;
        } while (getPlayer(run.party.get(run.turnIndex)).hp <= 0);
    }

    private String monsterTurn(DungeonRun run) {
        // monstre tape un joueur random vivant
        List<String> alive = new ArrayList<>();
        for (String uid : run.party) if (getPlayer(uid).hp > 0) alive.add(uid);
        if (alive.isEmpty()) {
            run.finished = true;
            activeDungeonsByChannel.remove(run.channelId);
            return "💀 Toute l'équipe est KO... Donjon échoué.";
        }

        String targetId = alive.get(rng.nextInt(alive.size()));
        PlayerData t = getPlayer(targetId);

        int dmg = Math.max(1, run.monsterAtk - t.def);

        // fortify
        if (t.nextHitFortified) {
            t.nextHitFortified = false;
            dmg = 0;
        }

        t.hp -= dmg;
        if (t.hp < 0) t.hp = 0;

        if (t.hp == 0) {
            return "👾 Le monstre attaque " + mention(targetId) + " et inflige **" + dmg + "**. 💀 KO !";
        }
        return "👾 Le monstre attaque " + mention(targetId) + " et inflige **" + dmg + "**.";
    }

    // =========================
    // PVP (tour par tour) + 2v2 3v3
    // =========================
    private static class PvpRequest {
        String channelId;
        List<String> teamA = new ArrayList<>();
        List<String> teamB = new ArrayList<>();
        int teamSize;
    }

    public static class PvpMatch {
        String channelId;
        List<String> teamA;
        List<String> teamB;

        int turnIndex = 0; // index dans order
        List<String> order = new ArrayList<>();
        boolean finished = false;

        public PvpMatch(String channelId, List<String> a, List<String> b) {
            this.channelId = channelId;
            this.teamA = new ArrayList<>(a);
            this.teamB = new ArrayList<>(b);

            // ordre alterné A/B
            int max = Math.max(teamA.size(), teamB.size());
            for (int i = 0; i < max; i++) {
                if (i < teamA.size()) order.add(teamA.get(i));
                if (i < teamB.size()) order.add(teamB.get(i));
            }
        }
    }

    public String pvpStart(String channelId, String leaderId, int teamSize) {
        if (activePvpByChannel.containsKey(channelId)) return "❌ Un PvP est déjà en cours ici.";
        if (pendingPvp.containsKey(channelId)) return "❌ Un PvP est déjà en attente ici.";
        if (teamSize < 1 || teamSize > 3) return "❌ TeamSize doit être 1, 2 ou 3.";

        PvpRequest req = new PvpRequest();
        req.channelId = channelId;
        req.teamSize = teamSize;
        req.teamA.add(leaderId);

        pendingPvp.put(channelId, req);
        return "⚔️ PvP lancé (" + teamSize + "v" + teamSize + ") !\n" +
                "Team A: " + mention(leaderId) + "\n" +
                "Les autres rejoignent avec `.pvp joinA` / `.pvp joinB`\n" +
                "Quand prêt : `.pvp begin`";
    }

    public String pvpJoin(String channelId, String userId, String side) {
        PvpRequest req = pendingPvp.get(channelId);
        if (req == null) return "❌ Aucun PvP en attente.";
        if (req.teamA.contains(userId) || req.teamB.contains(userId)) return "❌ Tu es déjà dans ce PvP.";

        if (side.equalsIgnoreCase("joina")) {
            if (req.teamA.size() >= req.teamSize) return "❌ Team A est pleine.";
            req.teamA.add(userId);
            return "✅ " + mention(userId) + " rejoint Team A. (" + req.teamA.size() + "/" + req.teamSize + ")";
        } else if (side.equalsIgnoreCase("joinb")) {
            if (req.teamB.size() >= req.teamSize) return "❌ Team B est pleine.";
            req.teamB.add(userId);
            return "✅ " + mention(userId) + " rejoint Team B. (" + req.teamB.size() + "/" + req.teamSize + ")";
        }
        return "❌ Utilise `.pvp joinA` ou `.pvp joinB`";
    }

    public String pvpBegin(String channelId) {
        PvpRequest req = pendingPvp.get(channelId);
        if (req == null) return "❌ Aucun PvP en attente.";

        if (req.teamA.size() != req.teamSize || req.teamB.size() != req.teamSize)
            return "❌ Il faut " + req.teamSize + " joueurs dans chaque équipe.";

        // heal full + reset flags
        for (String uid : req.teamA) { PlayerData p = getPlayer(uid); p.hp = p.maxHp; resetCombatFlags(p); }
        for (String uid : req.teamB) { PlayerData p = getPlayer(uid); p.hp = p.maxHp; resetCombatFlags(p); }

        PvpMatch match = new PvpMatch(channelId, req.teamA, req.teamB);
        pendingPvp.remove(channelId);
        activePvpByChannel.put(channelId, match);

        return "🔥 PvP **" + req.teamSize + "v" + req.teamSize + "** commencé !\n" +
                "➡️ Tour: " + mention(match.order.get(match.turnIndex)) + "\n" +
                "Actions: `.attack`, `.special`, `.use <index>`, `.pass`";
    }

    public String pvpAction(String channelId, String userId, String action, Integer arg) {
        PvpMatch match = activePvpByChannel.get(channelId);
        if (match == null) return "❌ Aucun PvP en cours ici.";
        if (match.finished) return "❌ PvP terminé.";

        String current = match.order.get(match.turnIndex);
        if (!current.equals(userId)) return "❌ Ce n'est pas ton tour.";

        PlayerData actor = getPlayer(userId);

        String a = action.toLowerCase(Locale.ROOT);

        if (a.equals("use")) {
            if (arg == null) return "❌ `.use <index>` (index inventaire simplifié)";
            return useCombatItem(actor, arg) + "\n➡️ Tour toujours à " + mention(userId) + " (Use ne consomme pas l'action)";
        }

        if (a.equals("attack")) {
            String target = pickEnemy(match, userId);
            if (target == null) return endPvp(match, "✅ Fin de match.");

            PlayerData t = getPlayer(target);

            int dmg = calcDamage(actor);

            // fortify du défenseur
            if (t.nextHitFortified) {
                t.nextHitFortified = false;
                dmg = 0;
            }

            t.hp -= dmg;
            if (t.hp < 0) t.hp = 0;

            String msg = "⚔️ " + mention(userId) + " attaque " + mention(target) + " et inflige **" + dmg + "**.";

            if (checkPvpWin(match)) {
                return endPvp(match, msg + "\n🏆 **Victoire !**");
            }

            nextPvpTurn(match);
            return msg + "\n➡️ Tour: " + mention(match.order.get(match.turnIndex));
        }

        if (a.equals("special")) {
            String msg = useSpecialPvP(actor);
            if (checkPvpWin(match)) return endPvp(match, msg + "\n🏆 **Victoire !**");
            nextPvpTurn(match);
            return msg + "\n➡️ Tour: " + mention(match.order.get(match.turnIndex));
        }

        if (a.equals("pass")) {
            nextPvpTurn(match);
            return "⏭️ " + mention(userId) + " passe.\n➡️ Tour: " + mention(match.order.get(match.turnIndex));
        }

        return "❌ Action inconnue (attack/special/use/pass).";
    }

    private void nextPvpTurn(PvpMatch match) {
        int tries = 0;
        do {
            match.turnIndex = (match.turnIndex + 1) % match.order.size();
            tries++;
            if (tries > 20) break;
        } while (getPlayer(match.order.get(match.turnIndex)).hp <= 0);
    }

    private boolean checkPvpWin(PvpMatch match) {
        boolean aAlive = false, bAlive = false;
        for (String uid : match.teamA) if (getPlayer(uid).hp > 0) aAlive = true;
        for (String uid : match.teamB) if (getPlayer(uid).hp > 0) bAlive = true;
        return !(aAlive && bAlive);
    }

    private String endPvp(PvpMatch match, String message) {
        match.finished = true;

        // donner points ladder + gold
        boolean aAlive = false;
        for (String uid : match.teamA) if (getPlayer(uid).hp > 0) aAlive = true;

        List<String> winners = aAlive ? match.teamA : match.teamB;
        List<String> losers = aAlive ? match.teamB : match.teamA;

        for (String uid : winners) {
            PlayerData p = getPlayer(uid);
            p.seasonPoints += 20;
            p.gold += 40;
            p.hp = p.maxHp;
            resetCombatFlags(p);
        }
        for (String uid : losers) {
            PlayerData p = getPlayer(uid);
            p.seasonPoints = Math.max(0, p.seasonPoints - 10);
            p.hp = p.maxHp;
            resetCombatFlags(p);
        }

        activePvpByChannel.remove(match.channelId);
        saveNow();

        return message + "\n🎖️ Ladder: gagnants **+20 pts**, perdants **-10 pts**.\n✅ Tous les joueurs récupèrent leur HP max.";
    }

    private String pickEnemy(PvpMatch match, String userId) {
        boolean inA = match.teamA.contains(userId);
        List<String> enemies = inA ? match.teamB : match.teamA;
        for (String uid : enemies) {
            if (getPlayer(uid).hp > 0) return uid;
        }
        return null;
    }

    // =========================
    // SPECIALS
    // =========================
    private String useSpecialInFight(PlayerData p, DungeonRun run) {
        switch (p.clazz) {
            case ASSASSIN -> {
                // ✅ x3 prochain coup
                p.nextHitMultiplier = 3.0;
                return "🗡️ " + mention(p.userId) + " active **Assassin** : prochain coup = **x3** !";
            }
            case HEALER -> {
                int heal = 10 + (p.level / 10) * 10; // +10 tous les 10 niveaux
                p.hp = Math.min(p.maxHp, p.hp + heal);
                return "✨ " + mention(p.userId) + " soigne **" + heal + "** HP. (" + p.hp + "/" + p.maxHp + ")";
            }
            case TANK -> {
                // simplifié : fortify sur soi (le vrai shield allié tu peux le faire dans BotCommands en team calc)
                p.nextHitFortified = true;
                return "🛡️ " + mention(p.userId) + " active **Tank** : prochain dégât subi = **0** !";
            }
            case GUERRIER -> {
                // buff dmg next hit
                p.bonusDmgNextHit += 5 + (p.level / 10);
                return "🔥 " + mention(p.userId) + " active **Guerrier** : prochain coup +" + p.bonusDmgNextHit + " dmg !";
            }
        }
        return "❌";
    }

    private String useSpecialPvP(PlayerData p) {
        switch (p.clazz) {
            case ASSASSIN -> {
                p.nextHitMultiplier = 3.0;
                return "🗡️ " + mention(p.userId) + " active **Assassin** : prochain coup = **x3** !";
            }
            case HEALER -> {
                int heal = 10 + (p.level / 10) * 10;
                p.hp = Math.min(p.maxHp, p.hp + heal);
                return "✨ " + mention(p.userId) + " se soigne **" + heal + "**. (" + p.hp + "/" + p.maxHp + ")";
            }
            case TANK -> {
                p.nextHitFortified = true;
                return "🛡️ " + mention(p.userId) + " active **Tank** : prochain dégât subi = **0** !";
            }
            case GUERRIER -> {
                p.bonusDmgNextHit += 5;
                return "🔥 " + mention(p.userId) + " boost : prochain coup +" + p.bonusDmgNextHit + " dmg !";
            }
        }
        return "❌";
    }

    // =========================
    // COMBAT ITEMS (Use ne consomme pas d'action)
    // =========================
    private String useCombatItem(PlayerData p, int index) {
        // inventaire indexé grossièrement
        List<String> keys = new ArrayList<>(p.inventory.keySet());
        keys.sort(String::compareTo);

        if (index < 1 || index > keys.size()) return "❌ Index inventaire invalide.";
        String key = keys.get(index - 1);

        int count = p.inventory.getOrDefault(key, 0);
        if (count <= 0) return "❌ Tu n’en as pas.";

        // parse key
        String[] parts = key.split("_");
        if (parts.length < 2) return "❌ Item invalide.";

        ItemType type = ItemType.valueOf(parts[0]);
        Rarity rarity = Rarity.valueOf(parts[1]);
        double mult = rarityMultiplier(rarity);

        if (type == ItemType.HEAL_POTION) {
            int heal = (int) Math.round(12 * mult);
            p.hp = Math.min(p.maxHp, p.hp + heal);
            consume(p, key);
            return "🧪 " + mention(p.userId) + " utilise une potion : +" + heal + " HP. (" + p.hp + "/" + p.maxHp + ")";
        }
        if (type == ItemType.FORTIFY_POTION) {
            p.nextHitFortified = true;
            consume(p, key);
            return "🛡️ " + mention(p.userId) + " boit Renforcement : prochain dégât subi = 0.";
        }
        if (type == ItemType.VENOM) {
            int bonus = (int) Math.round(5 * mult);
            p.bonusDmgNextHit += bonus;
            consume(p, key);
            return "☠️ " + mention(p.userId) + " applique Venin : prochain coup +" + bonus + " dmg.";
        }

        return "❌";
    }

    private void consume(PlayerData p, String key) {
        int c = p.inventory.getOrDefault(key, 0);
        c--;
        if (c <= 0) p.inventory.remove(key);
        else p.inventory.put(key, c);
        saveNow();
    }

    // =========================
    // DAMAGE CALC (Assassin x3)
    // =========================
    private int calcDamage(PlayerData attacker) {
        int dmg = attacker.atk;

        // family boost exemple (NOX +10% pve, Inferna crit pvp pas géré ici)
        if (attacker.family == Family.NOX) dmg = (int) Math.round(dmg * 1.10);

        // venom / guerrier buff
        dmg += attacker.bonusDmgNextHit;
        attacker.bonusDmgNextHit = 0;

        // assassin multiplier
        dmg = (int) Math.round(dmg * attacker.nextHitMultiplier);
        attacker.nextHitMultiplier = 1.0;

        return Math.max(1, dmg);
    }

    private void resetCombatFlags(PlayerData p) {
        p.nextHitMultiplier = 1.0;
        p.nextHitFortified = false;
        p.bonusDmgNextHit = 0;
    }

    // =========================
    // LADDER
    // =========================
    public String topSeason(int limit) {
        List<PlayerData> list = new ArrayList<>(data.players.values());
        list.sort((a, b) -> Integer.compare(b.seasonPoints, a.seasonPoints));

        StringBuilder sb = new StringBuilder();
        sb.append("🏆 **Ladder Saison ").append(data.seasonId).append("**\n");

        int i = 1;
        for (PlayerData p : list) {
            sb.append(i).append(". ").append(p.name).append(" (").append(mention(p.userId)).append(") - ")
                    .append(p.seasonPoints).append(" pts\n");
            i++;
            if (i > limit) break;
        }
        return sb.toString();
    }

    // reset hebdo manuel (tu peux l’appeler via une commande admin)
    public String resetSeason() {
        data.seasonId++;
        for (PlayerData p : data.players.values()) p.seasonPoints = 0;
        saveNow();
        return "✅ Saison reset. Nouvelle saison = **" + data.seasonId + "**.";
    }

    // =========================
    // UTIL
    // =========================
    private String mention(String userId) {
        return "<@" + userId + ">";
    }
}
