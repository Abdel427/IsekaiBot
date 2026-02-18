package com.isekai.botcommands;

import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

import java.time.LocalDate;
import java.util.*;

/**
 * Isekai BotCommands (JDA 6.x, Java 17+)
 * - 1 donjon par salon (channel)
 * - Multi-donjons => plusieurs salons
 * - Tour par tour : l'ennemi attaque seulement quand TOUS les joueurs vivants ont joué
 * - !use ne consomme pas l'action (mais seulement en combat)
 * - Spécial limité à 2 fois par combat
 * - Assassin spécial = x3 au PROCHAIN coup (une seule fois)
 * - Boutique journalière (rotation / jour)
 * - Or + Daily quest + PvP (tour par tour)
 */
public class BotCommands extends ListenerAdapter {

    // ========= CONFIG =========
    private static final String PREFIX = "!";
    private static final int MAX_TEAM = 4;

    // ========= STATE =========
    private final Map<Long, PlayerData> players = new HashMap<>();           // userId -> player
    private final Map<Long, DungeonRun> dungeons = new HashMap<>();          // channelId -> dungeon
    private final Map<Long, PvPMatch> pvpMatches = new HashMap<>();          // channelId -> pvp
    private final Map<Long, DailyState> daily = new HashMap<>();             // userId -> daily
    private final Map<Long, Integer> gold = new HashMap<>();                 // userId -> gold

    private LocalDate shopDay = null;
    private List<ShopEntry> todayShop = new ArrayList<>();
    private final Random rng = new Random();

    // ========= CONSTRUCTORS =========
    public BotCommands() {
        ensureShop();
    }

    // (Si ton Main fait new BotCommands(state), ça compile quand même)
    public BotCommands(Object ignoredState) {
        ensureShop();
    }

    // ========= JDA =========
    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;

        String raw = event.getMessage().getContentRaw();
        if (raw == null) return;
        raw = raw.trim();
        if (!raw.startsWith(PREFIX)) return;

        String channelId = String.valueOf(event.getChannel().getIdLong());
        long chId = event.getChannel().getIdLong();
        long userId = event.getAuthor().getIdLong();

        ensureShop();

        String[] parts = raw.split("\\s+");
        String cmd = parts[0].toLowerCase(Locale.ROOT);

        // HELP
        if (cmd.equals("!help")) {
            event.getChannel().sendMessage(helpText()).queue();
            return;
        }

        // CREATE
        if (cmd.equals("!create")) {
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!create assassin|tank|healer|guerrier`").queue();
                return;
            }
            if (players.containsKey(userId)) {
                event.getChannel().sendMessage("❌ Tu as déjà un perso. Fais `!stats`.").queue();
                return;
            }
            String c = parts[1].toLowerCase(Locale.ROOT);
            PlayerClass pc = parseClass(c);
            if (pc == null) {
                event.getChannel().sendMessage("❌ Classe invalide. Ex: `!create assassin`").queue();
                return;
            }
            PlayerData p = PlayerData.newPlayer(userId, event.getAuthor().getName(), pc);
            players.put(userId, p);
            gold.put(userId, 100); // petit départ
            event.getChannel().sendMessage("✅ Perso créé: **" + p.name + "** (" + p.clazz + ").\n➡️ `!stats` | `!donjon E`").queue();
            return;
        }

        // STATS
        if (cmd.equals("!stats")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Tu n'as pas de perso. Fais `!create assassin|tank|healer|guerrier`").queue();
                return;
            }
            int g = gold.getOrDefault(userId, 0);
            event.getChannel().sendMessage(p.statsText(g)).queue();
            return;
        }

        // INVENTORY
        if (cmd.equals("!inv") || cmd.equals("!inventory")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            event.getChannel().sendMessage(p.inventoryText()).queue();
            return;
        }

        // SHOP
        if (cmd.equals("!boutique") || cmd.equals("!shop")) {
            StringBuilder sb = new StringBuilder();
            sb.append("🛒 **Boutique du jour** (rotation quotidienne)\n");
            for (int i = 0; i < todayShop.size(); i++) {
                ShopEntry e = todayShop.get(i);
                sb.append("`").append(i + 1).append("` • ")
                        .append(e.item.displayName())
                        .append(" — 💰 ").append(e.price).append("\n");
            }
            sb.append("\n➡️ Acheter: `!buy <id>`\n");
            event.getChannel().sendMessage(sb.toString()).queue();
            return;
        }

        // BUY
        if (cmd.equals("!buy")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!buy 1` (voir `!shop`)").queue();
                return;
            }
            int id = parseIntSafe(parts[1], -1);
            if (id < 1 || id > todayShop.size()) {
                event.getChannel().sendMessage("❌ ID invalide.").queue();
                return;
            }
            ShopEntry entry = todayShop.get(id - 1);
            int g = gold.getOrDefault(userId, 0);
            if (g < entry.price) {
                event.getChannel().sendMessage("❌ Pas assez d'or. Tu as 💰 " + g).queue();
                return;
            }
            gold.put(userId, g - entry.price);
            p.inventory.add(entry.item.copy());
            event.getChannel().sendMessage("✅ Acheté: " + entry.item.displayName() + " (reste 💰 " + (g - entry.price) + ")").queue();
            return;
        }

        // DAILY
        if (cmd.equals("!daily")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            DailyState ds = daily.computeIfAbsent(userId, k -> new DailyState());
            LocalDate now = LocalDate.now();
            if (ds.lastClaim != null && ds.lastClaim.equals(now)) {
                event.getChannel().sendMessage("⏳ Daily déjà récupérée aujourd’hui. Reviens demain.").queue();
                return;
            }
            ds.lastClaim = now;
            int rewardGold = 75;
            int rewardXp = 40;
            gold.put(userId, gold.getOrDefault(userId, 0) + rewardGold);
            addXP(p, rewardXp, event);
            event.getChannel().sendMessage("🎁 Daily terminée ! +💰" + rewardGold + " et +✨" + rewardXp + " XP").queue();
            return;
        }

        // FAMILLES (niveau 5 min)
        if (cmd.equals("!familles")) {
            event.getChannel().sendMessage(familiesText()).queue();
            return;
        }

        if (cmd.equals("!famille")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!famille guerrier|chasseur|sage|marchand` (niveau 5+)").queue();
                return;
            }
            if (p.level < 5) {
                event.getChannel().sendMessage("❌ Tu dois être **niveau 5** pour rejoindre une famille.").queue();
                return;
            }
            Family f = parseFamily(parts[1]);
            if (f == null) {
                event.getChannel().sendMessage("❌ Famille invalide. Fais `!familles`.").queue();
                return;
            }
            p.family = f;
            event.getChannel().sendMessage("✅ Tu as rejoint la famille: **" + f + "**").queue();
            return;
        }

        // ========= DONJON =========
        if (cmd.equals("!donjon")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!donjon E|D|C|B|A|S`").queue();
                return;
            }
            if (p.isDeadPermanent) {
                event.getChannel().sendMessage("💀 Ton perso est mort définitivement. Recrée: `!create ...`").queue();
                return;
            }

            // 1 donjon par salon
            DungeonRun existing = dungeons.get(chId);
            if (existing != null && existing.active) {
                event.getChannel().sendMessage("⚠️ Un donjon est déjà en cours dans ce salon.").queue();
                return;
            }

            Rank r = parseRank(parts[1]);
            if (r == null) {
                event.getChannel().sendMessage("❌ Rang invalide. Exemple: `!donjon E`").queue();
                return;
            }

            DungeonRun run = new DungeonRun(chId, r);
            run.team.add(userId);
            run.active = false; // en attente du start
            dungeons.put(chId, run);

            event.getChannel().sendMessage("🏰 Donjon **" + r + "** créé !\n" +
                    "✅ " + mention(userId) + " a rejoint l’équipe.\n" +
                    "➡️ Les autres: `!join`\n" +
                    "➡️ Lancer: `!start`\n" +
                    "⚠️ 1 donjon = 1 salon (ici).").queue();
            return;
        }

        if (cmd.equals("!join")) {
            DungeonRun run = dungeons.get(chId);
            if (run == null) {
                event.getChannel().sendMessage("❌ Pas de donjon ici. Fais `!donjon E`").queue();
                return;
            }
            if (run.active) {
                event.getChannel().sendMessage("⛔ Donjon déjà lancé. Impossible de rejoindre.").queue();
                return;
            }
            if (run.team.contains(userId)) {
                event.getChannel().sendMessage("✅ Tu es déjà dans l’équipe.").queue();
                return;
            }
            if (run.team.size() >= MAX_TEAM) {
                event.getChannel().sendMessage("⛔ Équipe complète (max " + MAX_TEAM + ").").queue();
                return;
            }
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            if (p.isDeadPermanent) {
                event.getChannel().sendMessage("💀 Ton perso est mort définitivement. Recrée: `!create ...`").queue();
                return;
            }
            run.team.add(userId);
            event.getChannel().sendMessage("✅ " + mention(userId) + " a rejoint l’équipe (" + run.team.size() + "/" + MAX_TEAM + ")").queue();
            return;
        }

        if (cmd.equals("!start")) {
            DungeonRun run = dungeons.get(chId);
            if (run == null) {
                event.getChannel().sendMessage("❌ Pas de donjon ici.").queue();
                return;
            }
            if (run.active) {
                event.getChannel().sendMessage("⚠️ Donjon déjà lancé.").queue();
                return;
            }
            if (!run.team.contains(userId)) {
                event.getChannel().sendMessage("❌ Tu n’es pas dans l’équipe. `!join`").queue();
                return;
            }
            if (run.team.size() < 1) {
                event.getChannel().sendMessage("❌ Équipe vide ?").queue();
                return;
            }

            // init combat
            run.active = true;
            run.turn = 1;
            run.actedThisTurn.clear();
            run.specialUsed.clear();
            run.buffs.clear();
            run.teamShieldPercent = 0;

            // create boss
            run.boss = MonsterData.makeBoss(run.rank);

            event.getChannel().sendMessage("⚔️ Donjon **" + run.rank + "** lancé !\n" +
                    "👹 Boss: **" + run.boss.name + "** (" + run.boss.hp + "/" + run.boss.maxHp + " PV)\n" +
                    "➡️ Chaque joueur vivant doit jouer: `!attack` ou `!special`\n" +
                    "✅ `!use <slot>` possible en plus (ne consomme pas l’action)").queue();
            showPartyStatus(event, run);
            return;
        }

        if (cmd.equals("!attack")) {
            DungeonRun run = dungeons.get(chId);
            if (!checkDungeonActionAllowed(event, run, userId)) return;

            PlayerData p = players.get(userId);
            if (p == null) return;

            if (run.actedThisTurn.contains(userId)) {
                event.getChannel().sendMessage("⛔ Tu as déjà joué ce tour. (Tu peux encore `!use <slot>`).").queue();
                return;
            }

            int dmg = calcPlayerBaseDamage(p, run);
            // assassin special buff x3 applies once
            if (p.nextHitMultiplier > 1) {
                dmg = dmg * p.nextHitMultiplier;
                p.nextHitMultiplier = 1;
                event.getChannel().sendMessage("🩸 " + mention(userId) + " déclenche son buff : **dégâts x" + 3 + "** !").queue();
            }

            // venom buff
            Buff b = run.buffs.get(userId);
            if (b != null && b.bonusDamage > 0) dmg += b.bonusDamage;

            run.boss.hp -= dmg;
            if (run.boss.hp < 0) run.boss.hp = 0;

            run.actedThisTurn.add(userId);

            event.getChannel().sendMessage("⚔️ " + mention(userId) + " attaque et inflige **" + dmg + "** dégâts.\n" +
                    "👹 Boss: **" + run.boss.hp + "/" + run.boss.maxHp + " PV**").queue();

            endTurnIfNeeded(event, run);
            return;
        }

        if (cmd.equals("!special")) {
            DungeonRun run = dungeons.get(chId);
            if (!checkDungeonActionAllowed(event, run, userId)) return;

            PlayerData p = players.get(userId);
            if (p == null) return;

            if (run.actedThisTurn.contains(userId)) {
                event.getChannel().sendMessage("⛔ Tu as déjà joué ce tour. (Tu peux encore `!use <slot>`).").queue();
                return;
            }

            int used = run.specialUsed.getOrDefault(userId, 0);
            if (used >= 2) {
                event.getChannel().sendMessage("⛔ Spécial limité à **2** par combat.").queue();
                return;
            }

            run.specialUsed.put(userId, used + 1);
            run.actedThisTurn.add(userId);

            // class specials
            if (p.clazz == PlayerClass.ASSASSIN) {
                p.nextHitMultiplier = 3; // next attack only
                int bonus = (p.level / 10) * 10; // +10 damage to special every 10 levels? we'll apply as + to next hit via venom-like
                // we keep it simple: additional flat bonus damage for next hit
                Buff bf = run.buffs.computeIfAbsent(userId, k -> new Buff());
                bf.bonusDamage += bonus;
                event.getChannel().sendMessage("🗡️ " + mention(userId) + " active son spécial : **prochain coup x3**" +
                        (bonus > 0 ? " et +" + bonus + " dégâts (lvl bonus)" : "") + " !").queue();

            } else if (p.clazz == PlayerClass.HEALER) {
                int heal = 10 + (p.level / 10) * 10; // +10 tous les 10 niveaux
                // famille sage: +20% heal
                if (p.family == Family.SAGE) {
                    heal = (int) Math.round(heal * 1.2);
                }
                for (Long uid : run.team) {
                    PlayerData ally = players.get(uid);
                    if (ally == null) continue;
                    if (ally.currentHp <= 0) continue;
                    ally.currentHp = Math.min(ally.maxHp, ally.currentHp + heal);
                }
                event.getChannel().sendMessage("✨ " + mention(userId) + " soigne l’équipe : **+" + heal + " PV** à tous !").queue();
                showPartyStatus(event, run);

            } else if (p.clazz == PlayerClass.TANK) {
                int shield = 5 * (p.level / 10); // 5% tous les 10 niveaux
                if (shield < 5) shield = 5; // minimum
                run.teamShieldPercent = Math.max(run.teamShieldPercent, shield);
                event.getChannel().sendMessage("🛡️ " + mention(userId) + " active le bouclier d’équipe : **-" + run.teamShieldPercent + "% dégâts reçus** (jusqu’à la fin du combat).").queue();

            } else if (p.clazz == PlayerClass.GUERRIER) {
                int dmg = calcWarriorSpecialDamage(p, run);
                run.boss.hp -= dmg;
                if (run.boss.hp < 0) run.boss.hp = 0;
                event.getChannel().sendMessage("🔥 " + mention(userId) + " frappe en spécial et inflige **" + dmg + "** dégâts !\n" +
                        "👹 Boss: **" + run.boss.hp + "/" + run.boss.maxHp + " PV**").queue();
            }

            endTurnIfNeeded(event, run);
            return;
        }

        if (cmd.equals("!use")) {
            DungeonRun run = dungeons.get(chId);
            if (run == null || !run.active) {
                event.getChannel().sendMessage("⛔ `!use` fonctionne uniquement **en combat**.").queue();
                return;
            }
            if (!run.team.contains(userId)) {
                event.getChannel().sendMessage("❌ Tu n’es pas dans l’équipe.").queue();
                return;
            }
            PlayerData p = players.get(userId);
            if (p == null) return;
            if (p.currentHp <= 0) {
                event.getChannel().sendMessage("💀 Tu es KO, tu ne peux pas utiliser d’objet.").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!use <slot>` (voir `!inv`)").queue();
                return;
            }
            int slot = parseIntSafe(parts[1], -1);
            if (slot < 1 || slot > p.inventory.size()) {
                event.getChannel().sendMessage("❌ Slot invalide.").queue();
                return;
            }
            GameItem it = p.inventory.get(slot - 1);
            // use does not consume action
            String msg = applyItemInFight(run, userId, p, it);
            if (msg == null) {
                event.getChannel().sendMessage("❌ Cet objet ne peut pas être utilisé maintenant.").queue();
                return;
            }
            // remove item
            p.inventory.remove(slot - 1);
            event.getChannel().sendMessage(msg).queue();
            showPartyStatus(event, run);
            return;
        }

        if (cmd.equals("!leave")) {
            DungeonRun run = dungeons.get(chId);
            if (run == null) {
                event.getChannel().sendMessage("❌ Pas de donjon ici.").queue();
                return;
            }
            if (run.active) {
                event.getChannel().sendMessage("⛔ Impossible de quitter: combat déjà lancé.").queue();
                return;
            }
            if (run.team.remove(userId)) {
                event.getChannel().sendMessage("👋 " + mention(userId) + " quitte l’équipe. (" + run.team.size() + "/" + MAX_TEAM + ")").queue();
            } else {
                event.getChannel().sendMessage("❌ Tu n’es pas dans l’équipe.").queue();
            }
            if (run.team.isEmpty()) {
                dungeons.remove(chId);
                event.getChannel().sendMessage("🏁 Donjon supprimé (plus personne).").queue();
            }
            return;
        }

        // ========= PVP (tour par tour) =========
        if (cmd.equals("!duel")) {
            PlayerData p = players.get(userId);
            if (p == null) {
                event.getChannel().sendMessage("❌ Pas de perso. `!create ...`").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!duel @joueur`").queue();
                return;
            }
            String other = extractUserIdFromMention(parts[1]);
            if (other == null) {
                event.getChannel().sendMessage("❌ Mention invalide. Ex: `!duel @Shadow`").queue();
                return;
            }
            long otherId = parseLongSafe(other, -1L);
            if (otherId <= 0 || otherId == userId) {
                event.getChannel().sendMessage("❌ Duel invalide.").queue();
                return;
            }
            PlayerData op = players.get(otherId);
            if (op == null) {
                event.getChannel().sendMessage("❌ L’autre joueur n’a pas de perso.").queue();
                return;
            }
            if (pvpMatches.containsKey(chId)) {
                event.getChannel().sendMessage("⚠️ Un PvP est déjà en cours dans ce salon.").queue();
                return;
            }
            PvPMatch match = new PvPMatch(chId);
            match.teamA.add(userId);
            match.teamB.add(otherId);
            match.pending = otherId;
            pvpMatches.put(chId, match);

            event.getChannel().sendMessage("⚔️ Duel proposé par " + mention(userId) + " à " + mention(otherId) + " !\n" +
                    "➡️ " + mention(otherId) + " tape `!accept` pour lancer.").queue();
            return;
        }

        if (cmd.equals("!accept")) {
            PvPMatch match = pvpMatches.get(chId);
            if (match == null) {
                event.getChannel().sendMessage("❌ Aucun PvP à accepter ici.").queue();
                return;
            }
            if (match.pending != userId) {
                event.getChannel().sendMessage("❌ Tu n’es pas la personne attendue.").queue();
                return;
            }
            match.pending = 0;
            match.active = true;
            match.turn = 1;
            match.acted.clear();
            match.specialUsed.clear();
            match.buffs.clear();

            event.getChannel().sendMessage("✅ PvP lancé !\n" +
                    "➡️ Chaque joueur vivant doit jouer: `!pvpattack @cible` ou `!pvpspecial`.\n" +
                    "✅ `!pvpuse <slot>` possible en plus (ne consomme pas l’action).").queue();
            showPvPStatus(event, match);
            return;
        }

        if (cmd.equals("!pvpattack")) {
            PvPMatch match = pvpMatches.get(chId);
            if (!checkPvPAllowed(event, match, userId)) return;

            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!pvpattack @cible`").queue();
                return;
            }
            String tid = extractUserIdFromMention(parts[1]);
            if (tid == null) {
                event.getChannel().sendMessage("❌ Cible invalide.").queue();
                return;
            }
            long targetId = parseLongSafe(tid, -1L);
            if (targetId <= 0) {
                event.getChannel().sendMessage("❌ Cible invalide.").queue();
                return;
            }

            if (match.acted.contains(userId)) {
                event.getChannel().sendMessage("⛔ Tu as déjà joué ce tour. (Tu peux encore `!pvpuse`).").queue();
                return;
            }

            PlayerData attacker = players.get(userId);
            PlayerData target = players.get(targetId);
            if (attacker == null || target == null) return;

            if (!match.isOpponent(userId, targetId)) {
                event.getChannel().sendMessage("❌ Tu dois attaquer un adversaire.").queue();
                return;
            }
            if (target.currentHp <= 0) {
                event.getChannel().sendMessage("💀 Cible déjà KO.").queue();
                return;
            }

            int dmg = calcPlayerBaseDamage(attacker,null);

            if (attacker.nextHitMultiplier > 1) {
                dmg = dmg * attacker.nextHitMultiplier;
                attacker.nextHitMultiplier = 1;
                event.getChannel().sendMessage("🩸 " + mention(userId) + " déclenche son buff : **dégâts x3** !").queue();
            }

            Buff b = match.buffs.get(userId);
            if (b != null && b.bonusDamage > 0) dmg += b.bonusDamage;

            // fortify on target (ignore next hit)
            Buff tb = match.buffs.get(targetId);
            if (tb != null && tb.negateNextHit) {
                tb.negateNextHit = false;
                dmg = 0;
            }

            target.currentHp -= dmg;
            if (target.currentHp < 0) target.currentHp = 0;

            match.acted.add(userId);

            event.getChannel().sendMessage("⚔️ " + mention(userId) + " inflige **" + dmg + "** à " + mention(targetId) + ".").queue();
            showPvPStatus(event, match);
            endPvPTurnIfNeeded(event, match);
            return;
        }

        if (cmd.equals("!pvpspecial")) {
            PvPMatch match = pvpMatches.get(chId);
            if (!checkPvPAllowed(event, match, userId)) return;

            if (match.acted.contains(userId)) {
                event.getChannel().sendMessage("⛔ Tu as déjà joué ce tour. (Tu peux encore `!pvpuse`).").queue();
                return;
            }

            int used = match.specialUsed.getOrDefault(userId, 0);
            if (used >= 2) {
                event.getChannel().sendMessage("⛔ Spécial limité à **2** par combat.").queue();
                return;
            }
            match.specialUsed.put(userId, used + 1);
            match.acted.add(userId);

            PlayerData p = players.get(userId);
            if (p == null) return;

            if (p.clazz == PlayerClass.ASSASSIN) {
                p.nextHitMultiplier = 3;
                int bonus = (p.level / 10) * 10;
                Buff bf = match.buffs.computeIfAbsent(userId, k -> new Buff());
                bf.bonusDamage += bonus;
                event.getChannel().sendMessage("🗡️ " + mention(userId) + " active son spécial : **prochain coup x3**" +
                        (bonus > 0 ? " et +" + bonus + " dégâts (lvl bonus)" : "") + " !").queue();

            } else if (p.clazz == PlayerClass.HEALER) {
                // heal team in pvp
                int heal = 10 + (p.level / 10) * 10;
                if (p.family == Family.SAGE) {
                    heal = (int) Math.round(heal * 1.2);
                }
                List<Long> allies = match.teamOf(userId);
                for (Long uid : allies) {
                    PlayerData ally = players.get(uid);
                    if (ally == null) continue;
                    if (ally.currentHp <= 0) continue;
                    ally.currentHp = Math.min(ally.maxHp, ally.currentHp + heal);
                }
                event.getChannel().sendMessage("✨ " + mention(userId) + " soigne son équipe: **+" + heal + " PV**").queue();
                showPvPStatus(event, match);

            } else if (p.clazz == PlayerClass.TANK) {
                // reduce damage to own team for rest of match (simple)
                int shield = 5 * (p.level / 10);
                if (shield < 5) shield = 5;
                match.teamShield.put(match.teamIndex(userId), Math.max(match.teamShield.getOrDefault(match.teamIndex(userId), 0), shield));
                event.getChannel().sendMessage("🛡️ " + mention(userId) + " protège son équipe : **-" +
                        match.teamShield.get(match.teamIndex(userId)) + "% dégâts reçus** (reste du PvP).").queue();

            } else if (p.clazz == PlayerClass.GUERRIER) {
                event.getChannel().sendMessage("🔥 " + mention(userId) + " charge sa rage : +1 dégâts permanents ce PvP.").queue();
                Buff bf = match.buffs.computeIfAbsent(userId, k -> new Buff());
                bf.bonusDamage += 1;
            }

            endPvPTurnIfNeeded(event, match);
            return;
        }

        if (cmd.equals("!pvpuse")) {
            PvPMatch match = pvpMatches.get(chId);
            if (match == null || !match.active) {
                event.getChannel().sendMessage("⛔ `!pvpuse` uniquement en PvP actif.").queue();
                return;
            }
            if (!match.contains(userId)) {
                event.getChannel().sendMessage("❌ Tu n’es pas dans ce PvP.").queue();
                return;
            }
            PlayerData p = players.get(userId);
            if (p == null) return;
            if (p.currentHp <= 0) {
                event.getChannel().sendMessage("💀 Tu es KO.").queue();
                return;
            }
            if (parts.length < 2) {
                event.getChannel().sendMessage("❌ Utilisation: `!pvpuse <slot>`").queue();
                return;
            }
            int slot = parseIntSafe(parts[1], -1);
            if (slot < 1 || slot > p.inventory.size()) {
                event.getChannel().sendMessage("❌ Slot invalide.").queue();
                return;
            }
            GameItem it = p.inventory.get(slot - 1);
            String msg = applyItemInPvP(match, userId, p, it);
            if (msg == null) {
                event.getChannel().sendMessage("❌ Cet objet ne peut pas être utilisé maintenant.").queue();
                return;
            }
            p.inventory.remove(slot - 1);
            event.getChannel().sendMessage(msg).queue();
            showPvPStatus(event, match);
            return;
        }

        if (cmd.equals("!forfeit")) {
            PvPMatch match = pvpMatches.get(chId);
            if (match == null) {
                event.getChannel().sendMessage("❌ Pas de PvP ici.").queue();
                return;
            }
            if (!match.contains(userId)) {
                event.getChannel().sendMessage("❌ Tu n’es pas dans ce PvP.").queue();
                return;
            }
            pvpMatches.remove(chId);
            event.getChannel().sendMessage("🏳️ PvP terminé (abandon).").queue();
            return;
        }

        // Unknown command => suggestion
        event.getChannel().sendMessage("❓ Commande inconnue. Tape `!help`").queue();
    }

    // ========= HELP TEXT =========
    private String helpText() {
        return "📜 **Commandes Isekai**\n\n" +
                "🧙 **Création / Profil**\n" +
                "• `!create assassin|tank|healer|guerrier`\n" +
                "• `!stats` — voir tes stats\n" +
                "• `!inv` — inventaire\n\n" +
                "🏰 **Donjons (1 donjon par salon)**\n" +
                "• `!donjon E|D|C|B|A|S` — crée un donjon dans CE salon\n" +
                "• `!join` — rejoindre (avant `!start`)\n" +
                "• `!start` — lance le combat\n" +
                "• `!attack` — ton action du tour\n" +
                "• `!special` — spécial (max 2 par combat)\n" +
                "• `!use <slot>` — objet en combat (ne consomme pas l’action)\n" +
                "• `!leave` — quitter (avant start)\n\n" +
                "🛒 **Économie**\n" +
                "• `!shop` / `!boutique` — boutique du jour\n" +
                "• `!buy <id>` — acheter\n" +
                "• `!daily` — récompense quotidienne\n\n" +
                "👪 **Familles (niveau 5+)**\n" +
                "• `!familles`\n" +
                "• `!famille <nom>`\n\n" +
                "⚔️ **PvP tour par tour**\n" +
                "• `!duel @joueur`\n" +
                "• `!accept`\n" +
                "• `!pvpattack @cible`\n" +
                "• `!pvpspecial` (max 2)\n" +
                "• `!pvpuse <slot>` (gratuit en +)\n" +
                "• `!forfeit`\n";
    }

    private String familiesText() {
        return "👪 **Familles (débloquées niveau 5)**\n" +
                "🛡️ **Guerrier** : bonus bouclier (réduction + forte)\n" +
                "🎯 **Chasseur** : 1/3 critique (attaque x2)\n" +
                "📜 **Sage** : +20% soins sur `!special` (healer)\n" +
                "💰 **Marchand** : +10 XP à chaque combat\n\n" +
                "➡️ Rejoindre: `!famille sage` (ex)\n";
    }

    // ========= DUNGEON FLOW =========
    private boolean checkDungeonActionAllowed(MessageReceivedEvent event, DungeonRun run, long userId) {
        if (run == null || !run.active) {
            event.getChannel().sendMessage("❌ Pas de donjon actif ici. (`!donjon E` puis `!start`)").queue();
            return false;
        }
        if (!run.team.contains(userId)) {
            event.getChannel().sendMessage("❌ Tu n’es pas dans l’équipe de ce donjon.").queue();
            return false;
        }
        PlayerData p = players.get(userId);
        if (p == null) return false;
        if (p.currentHp <= 0) {
            event.getChannel().sendMessage("💀 Tu es KO, tu ne peux pas agir.").queue();
            return false;
        }
        if (run.boss.hp <= 0) {
            event.getChannel().sendMessage("✅ Le boss est déjà mort.").queue();
            return false;
        }
        return true;
    }

    private void endTurnIfNeeded(MessageReceivedEvent event, DungeonRun run) {
        // if boss dead -> win immediately (no enemy attack)
        if (run.boss.hp <= 0) {
            handleDungeonWin(event, run);
            return;
        }

        // check if all alive players have acted
        int alive = 0;
        for (Long uid : run.team) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            if (p.currentHp > 0) alive++;
        }
        if (alive == 0) {
            handleDungeonFail(event, run);
            return;
        }

        if (run.actedThisTurn.size() >= alive) {
            // enemy turn
            int dmg = run.bossAttackDamage();
            // apply team shield percent reduction
            if (run.teamShieldPercent > 0) {
                dmg = (int) Math.round(dmg * (1.0 - (run.teamShieldPercent / 100.0)));
            }

            // boss special random
            boolean special = rng.nextInt(100) < run.boss.specialChance;
            StringBuilder sb = new StringBuilder();
            sb.append("👹 **Tour ennemi** — ").append(run.boss.name);
            if (special) sb.append(" déclenche une **attaque spéciale** !");
            sb.append("\n");

            // choose random alive target
            List<Long> targets = new ArrayList<>();
            for (Long uid : run.team) {
                PlayerData p = players.get(uid);
                if (p != null && p.currentHp > 0) targets.add(uid);
            }
            if (!targets.isEmpty()) {
                long targetId = targets.get(rng.nextInt(targets.size()));
                PlayerData t = players.get(targetId);

                // fortify buff on target (ignore next hit)
                Buff bt = run.buffs.get(targetId);
                int finalDmg = dmg;
                if (bt != null && bt.negateNextHit) {
                    bt.negateNextHit = false;
                    finalDmg = 0;
                }

                // apply
                t.currentHp -= finalDmg;
                if (t.currentHp < 0) t.currentHp = 0;

                sb.append("💥 ").append(run.boss.name).append(" attaque ").append(mention(targetId))
                        .append(" et inflige **").append(finalDmg).append("** dégâts.\n");
            }

            event.getChannel().sendMessage(sb.toString()).queue();

            // next turn
            run.turn++;
            run.actedThisTurn.clear();
            showPartyStatus(event, run);

            // if all dead => fail
            if (isTeamWiped(run)) {
                handleDungeonFail(event, run);
            }
        } else {
            // show who still needs to act (optional)
            // keep it simple
        }
    }

    private void showPartyStatus(MessageReceivedEvent event, DungeonRun run) {
        StringBuilder sb = new StringBuilder();
        sb.append("📣 **Tour ").append(run.turn).append("** — Statut équipe\n");
        for (Long uid : run.team) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            sb.append("• ").append(mention(uid)).append(" — ")
                    .append(p.currentHp).append("/").append(p.maxHp).append(" PV");
            if (p.currentHp <= 0) sb.append(" 💀");
            if (run.actedThisTurn.contains(uid)) sb.append(" ✅");
            sb.append("\n");
        }
        sb.append("👹 Boss: **").append(run.boss.hp).append("/").append(run.boss.maxHp).append(" PV**\n");
        event.getChannel().sendMessage(sb.toString()).queue();
    }

    private boolean isTeamWiped(DungeonRun run) {
        for (Long uid : run.team) {
            PlayerData p = players.get(uid);
            if (p != null && p.currentHp > 0) return false;
        }
        return true;
    }

    private void handleDungeonWin(MessageReceivedEvent event, DungeonRun run) {
        // xp reward based on team size and rank
        int size = run.team.size();
        int base = xpForRankE(size);
        int xp = (int) Math.round(base * run.rank.multiplier);

        event.getChannel().sendMessage("🏆 **Victoire !** Le boss **" + run.boss.name + "** est vaincu !\n" +
                "🎁 Récompense: **" + xp + " XP** chacun + 💰or.\n" +
                "✅ PV restaurés après le donjon.").queue();

        for (Long uid : run.team) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            // revive if KO (team succeeded)
            if (p.currentHp <= 0) p.currentHp = 1;
            // heal to full after combat
            p.currentHp = p.maxHp;

            // gold reward
            int g = gold.getOrDefault(uid, 0);
            int goldReward = 30 + (int) (20 * run.rank.multiplier);
            gold.put(uid, g + goldReward);

            // merchant family bonus xp
            int finalXp = xp;
            if (p.family == Family.MARCHAND) finalXp += 10;
            addXP(p, finalXp, event);
        }

        // close run
        dungeons.remove(run.channelId);
    }

    private void handleDungeonFail(MessageReceivedEvent event, DungeonRun run) {
        event.getChannel().sendMessage("💀 **Défaite…** L’équipe a échoué.\n" +
                "⚠️ Les personnages KO sont **supprimés définitivement**.").queue();

        for (Long uid : run.team) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            if (p.currentHp <= 0) {
                p.isDeadPermanent = true;
                // option: delete character entirely
                players.remove(uid);
                gold.remove(uid);
                daily.remove(uid);
            } else {
                // survivors heal to full anyway
                p.currentHp = p.maxHp;
            }
        }

        dungeons.remove(run.channelId);
    }

    private int xpForRankE(int teamSize) {
        if (teamSize <= 1) return 200;
        if (teamSize == 2) return 100;
        if (teamSize == 3) return 75;
        return 50; // 4
    }

    // ========= ITEMS =========
    private String applyItemInFight(DungeonRun run, long userId, PlayerData p, GameItem it) {
        if (it.type == ItemType.HEAL) {
            int heal = it.power;
            p.currentHp = Math.min(p.maxHp, p.currentHp + heal);
            return "🧪 " + mention(userId) + " utilise " + it.displayName() + " et récupère **+" + heal + " PV**.";
        }
        if (it.type == ItemType.VENOM) {
            Buff b = run.buffs.computeIfAbsent(userId, k -> new Buff());
            b.bonusDamage += it.power;
            return "☠️ " + mention(userId) + " utilise " + it.displayName() + " : **+" + it.power + " dégâts** jusqu’à la fin du combat.";
        }
        if (it.type == ItemType.FORTIFY) {
            Buff b = run.buffs.computeIfAbsent(userId, k -> new Buff());
            b.negateNextHit = true;
            return "🛡️ " + mention(userId) + " utilise " + it.displayName() + " : **prochain dégât subi = 0**.";
        }
        return null;
    }

    private String applyItemInPvP(PvPMatch match, long userId, PlayerData p, GameItem it) {
        if (it.type == ItemType.HEAL) {
            int heal = it.power;
            p.currentHp = Math.min(p.maxHp, p.currentHp + heal);
            return "🧪 " + mention(userId) + " utilise " + it.displayName() + " et récupère **+" + heal + " PV**.";
        }
        if (it.type == ItemType.VENOM) {
            Buff b = match.buffs.computeIfAbsent(userId, k -> new Buff());
            b.bonusDamage += it.power;
            return "☠️ " + mention(userId) + " utilise " + it.displayName() + " : **+" + it.power + " dégâts** jusqu’à la fin du PvP.";
        }
        if (it.type == ItemType.FORTIFY) {
            Buff b = match.buffs.computeIfAbsent(userId, k -> new Buff());
            b.negateNextHit = true;
            return "🛡️ " + mention(userId) + " utilise " + it.displayName() + " : **prochain dégât subi = 0**.";
        }
        return null;
    }

    // ========= XP / LEVEL =========
    private void addXP(PlayerData p, int amount, MessageReceivedEvent event) {
        p.xp += amount;
        while (p.xp >= xpNeeded(p.level)) {
            p.xp -= xpNeeded(p.level);
            p.level++;
            // +1 all stats each level + class bonus
            p.atk += 1;
            p.def += 1;
            p.maxHp += 1;

            if (p.clazz == PlayerClass.ASSASSIN) p.atk += 3;
            if (p.clazz == PlayerClass.TANK) { p.maxHp += 2; p.def += 2; }
            if (p.clazz == PlayerClass.HEALER) p.maxHp += 3;
            if (p.clazz == PlayerClass.GUERRIER) p.atk += 2;

            p.currentHp = p.maxHp;

            if (p.level % 10 == 0) {
                event.getChannel().sendMessage("⭐ " + mention(p.userId) + " passe **niveau " + p.level + "** ! Tes compétences deviennent plus fortes !").queue();
            }
        }
    }

    private int xpNeeded(int level) {
        // progression simple
        return 50 + (level * 20);
    }

    // ========= DAMAGE =========
    private int calcPlayerBaseDamage(PlayerData p, DungeonRun run) {
        int dmg = p.atk;

        // warrior bonus every 10 levels to basic
        if (p.clazz == PlayerClass.GUERRIER) {
            dmg += (p.level / 10) * 2;
        }

        // hunter family crit 1/3 => x2
        if (p.family == Family.CHASSEUR) {
            if (rng.nextInt(3) == 0) dmg *= 2;
        }

        // dungeon scaling small variance
        dmg += rng.nextInt(3); // +0..2
        if (dmg < 1) dmg = 1;
        return dmg;
    }

    private int PlayerBaseDamagecalc(PlayerData p, PvPMatch match) {
        int dmg = p.atk;
        if (p.clazz == PlayerClass.GUERRIER) dmg += (p.level / 10) * 2;
        if (p.family == Family.CHASSEUR) {
            if (rng.nextInt(3) == 0) dmg *= 2;
        }
        dmg += rng.nextInt(3);
        if (dmg < 1) dmg = 1;
        // team shield reduction will be applied on target side in pvp (simplified elsewhere)
        return dmg;
    }

    private int calcWarriorSpecialDamage(PlayerData p, DungeonRun run) {
        // heavy hit
        int dmg = p.atk + 8 + (p.level / 10) * 5;
        dmg += rng.nextInt(5);
        return dmg;
    }

    // ========= PVP FLOW =========
    private boolean checkPvPAllowed(MessageReceivedEvent event, PvPMatch match, long userId) {
        if (match == null || !match.active) {
            event.getChannel().sendMessage("❌ Pas de PvP actif ici.").queue();
            return false;
        }
        if (!match.contains(userId)) {
            event.getChannel().sendMessage("❌ Tu n’es pas dans ce PvP.").queue();
            return false;
        }
        PlayerData p = players.get(userId);
        if (p == null) return false;
        if (p.currentHp <= 0) {
            event.getChannel().sendMessage("💀 Tu es KO.").queue();
            return false;
        }
        return true;
    }

    private void endPvPTurnIfNeeded(MessageReceivedEvent event, PvPMatch match) {
        // check if one team dead
        if (match.isTeamDead(players, match.teamA)) {
            pvpMatches.remove(match.channelId);
            event.getChannel().sendMessage("🏆 Team B gagne !").queue();
            return;
        }
        if (match.isTeamDead(players, match.teamB)) {
            pvpMatches.remove(match.channelId);
            event.getChannel().sendMessage("🏆 Team A gagne !").queue();
            return;
        }

        int alive = 0;
        for (Long uid : match.allPlayers()) {
            PlayerData p = players.get(uid);
            if (p != null && p.currentHp > 0) alive++;
        }
        if (match.acted.size() >= alive) {
            match.turn++;
            match.acted.clear();
            event.getChannel().sendMessage("🔁 **Nouveau tour PvP : " + match.turn + "**").queue();
            showPvPStatus(event, match);
        }
    }

    private void showPvPStatus(MessageReceivedEvent event, PvPMatch match) {
        StringBuilder sb = new StringBuilder();
        sb.append("⚔️ **PvP Tour ").append(match.turn).append("**\n");
        sb.append("🔴 Team A:\n");
        for (Long uid : match.teamA) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            sb.append("• ").append(mention(uid)).append(" — ").append(p.currentHp).append("/").append(p.maxHp);
            if (p.currentHp <= 0) sb.append(" 💀");
            if (match.acted.contains(uid)) sb.append(" ✅");
            sb.append("\n");
        }
        sb.append("🔵 Team B:\n");
        for (Long uid : match.teamB) {
            PlayerData p = players.get(uid);
            if (p == null) continue;
            sb.append("• ").append(mention(uid)).append(" — ").append(p.currentHp).append("/").append(p.maxHp);
            if (p.currentHp <= 0) sb.append(" 💀");
            if (match.acted.contains(uid)) sb.append(" ✅");
            sb.append("\n");
        }
        event.getChannel().sendMessage(sb.toString()).queue();
    }

    // ========= SHOP =========
    private void ensureShop() {
        LocalDate now = LocalDate.now();
        if (shopDay != null && shopDay.equals(now)) return;

        shopDay = now;
        todayShop.clear();

        // rotation simple (6 items) - rarity changes power too (not only price)
        todayShop.add(new ShopEntry(GameItem.healPotion(Rarity.COMMON), 30));
        todayShop.add(new ShopEntry(GameItem.healPotion(Rarity.RARE), 60));
        todayShop.add(new ShopEntry(GameItem.healPotion(Rarity.EPIC), 120));

        todayShop.add(new ShopEntry(GameItem.venom(Rarity.COMMON), 40));
        todayShop.add(new ShopEntry(GameItem.venom(Rarity.RARE), 80));
        todayShop.add(new ShopEntry(GameItem.fortify(), 100));

        // shuffle a bit so it changes more
        Collections.shuffle(todayShop, rng);
    }

    // ========= PARSERS =========
    private PlayerClass parseClass(String s) {
        if (s == null) return null;
        if (s.equals("assassin")) return PlayerClass.ASSASSIN;
        if (s.equals("tank")) return PlayerClass.TANK;
        if (s.equals("healer") || s.equals("heal") || s.equals("soigneur")) return PlayerClass.HEALER;
        if (s.equals("guerrier") || s.equals("warrior")) return PlayerClass.GUERRIER;
        return null;
    }

    private Rank parseRank(String s) {
        if (s == null) return null;
        s = s.toUpperCase(Locale.ROOT);
        if (s.equals("E")) return Rank.E;
        if (s.equals("D")) return Rank.D;
        if (s.equals("C")) return Rank.C;
        if (s.equals("B")) return Rank.B;
        if (s.equals("A")) return Rank.A;
        if (s.equals("S")) return Rank.S;
        return null;
    }

    private Family parseFamily(String s) {
        if (s == null) return null;
        s = s.toLowerCase(Locale.ROOT);
        if (s.equals("guerrier")) return Family.GUERRIER;
        if (s.equals("chasseur")) return Family.CHASSEUR;
        if (s.equals("sage")) return Family.SAGE;
        if (s.equals("marchand")) return Family.MARCHAND;
        return null;
    }

    private int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private long parseLongSafe(String s, long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }

    private String mention(long userId) {
        return "<@" + userId + ">";
    }

    private String extractUserIdFromMention(String mention) {
        if (mention == null) return null;
        mention = mention.trim();
        // <@123> or <@!123>
        if (mention.startsWith("<@") && mention.endsWith(">")) {
            mention = mention.substring(2, mention.length() - 1);
            if (mention.startsWith("!")) mention = mention.substring(1);
            return mention;
        }
        return null;
    }

    // ========= DATA MODELS =========
    enum PlayerClass { ASSASSIN, TANK, HEALER, GUERRIER }
    enum Family { GUERRIER, CHASSEUR, SAGE, MARCHAND }
    enum Rank {
        E(1.0), D(1.5), C(2.0), B(3.0), A(4.0), S(6.0);
        final double multiplier;
        Rank(double m) { this.multiplier = m; }
    }

    enum Rarity { COMMON, RARE, ULTRA_RARE, EPIC, LEGENDARY }
    enum ItemType { HEAL, VENOM, FORTIFY }

    static class PlayerData {
        final long userId;
        final String name;
        final PlayerClass clazz;

        int level = 1;
        int xp = 0;

        int atk;
        int def;
        int maxHp;
        int currentHp;

        boolean isDeadPermanent = false;

        // assassin special
        int nextHitMultiplier = 1;

        Family family = null;

        List<GameItem> inventory = new ArrayList<>();

        private PlayerData(long userId, String name, PlayerClass clazz) {
            this.userId = userId;
            this.name = name;
            this.clazz = clazz;

            // base stats by class
            if (clazz == PlayerClass.ASSASSIN) {
                atk = 10; def = 2; maxHp = 45;
            } else if (clazz == PlayerClass.TANK) {
                atk = 6; def = 6; maxHp = 70;
            } else if (clazz == PlayerClass.HEALER) {
                atk = 6; def = 3; maxHp = 60;
            } else {
                atk = 8; def = 4; maxHp = 55;
            }
            currentHp = maxHp;

            // starter item
            inventory.add(GameItem.healPotion(Rarity.COMMON));
        }

        static PlayerData newPlayer(long userId, String name, PlayerClass clazz) {
            return new PlayerData(userId, name, clazz);
        }

        String statsText(int gold) {
            String fam = (family == null) ? "Aucune" : family.toString();
            return "📌 **Stats de " + name + "**\n" +
                    "🏷️ Classe: **" + clazz + "**\n" +
                    "👪 Famille: **" + fam + "**\n" +
                    "⭐ Niveau: **" + level + "** (XP: " + xp + ")\n" +
                    "❤️ PV: **" + currentHp + "/" + maxHp + "**\n" +
                    "⚔️ ATK: **" + atk + "**\n" +
                    "🛡️ DEF: **" + def + "**\n" +
                    "💰 Or: **" + gold + "**\n";
        }

        String inventoryText() {
            if (inventory.isEmpty()) return "🎒 Inventaire vide.";
            StringBuilder sb = new StringBuilder();
            sb.append("🎒 **Inventaire**\n");
            for (int i = 0; i < inventory.size(); i++) {
                sb.append("`").append(i + 1).append("` • ").append(inventory.get(i).displayName()).append("\n");
            }
            sb.append("\n➡️ En combat: `!use <slot>`");
            return sb.toString();
        }
    }

    static class MonsterData {
        String name;
        int maxHp;
        int hp;
        int baseDmg;
        int specialChance; // %

        static MonsterData makeBoss(Rank r) {
            MonsterData b = new MonsterData();
            b.name = "Seigneur du Donjon " + r;
            // scaling
            int hp = 120;
            int dmg = 14;
            if (r == Rank.D) { hp = 180; dmg = 18; }
            if (r == Rank.C) { hp = 260; dmg = 22; }
            if (r == Rank.B) { hp = 360; dmg = 28; }
            if (r == Rank.A) { hp = 480; dmg = 34; }
            if (r == Rank.S) { hp = 650; dmg = 42; }

            b.maxHp = hp;
            b.hp = hp;
            b.baseDmg = dmg;
            b.specialChance = 25; // 25% special
            return b;
        }
    }

    static class DungeonRun {
        final long channelId;
        final Rank rank;

        boolean active = false;
        int turn = 1;

        List<Long> team = new ArrayList<>();
        Set<Long> actedThisTurn = new HashSet<>();
        Map<Long, Integer> specialUsed = new HashMap<>();
        Map<Long, Buff> buffs = new HashMap<>();

        int teamShieldPercent = 0;

        MonsterData boss;

        DungeonRun(long channelId, Rank rank) {
            this.channelId = channelId;
            this.rank = rank;
        }

        int bossAttackDamage() {
            int dmg = boss.baseDmg + (int)(Math.random() * 6); // +0..5
            return Math.max(1, dmg);
        }
    }

    static class Buff {
        int bonusDamage = 0;
        boolean negateNextHit = false;
    }

    static class ShopEntry {
        final GameItem item;
        final int price;
        ShopEntry(GameItem item, int price) { this.item = item; this.price = price; }
    }

    static class GameItem {
        final ItemType type;
        final Rarity rarity;
        final String name;
        final int power;

        GameItem(ItemType type, Rarity rarity, String name, int power) {
            this.type = type;
            this.rarity = rarity;
            this.name = name;
            this.power = power;
        }

        String displayName() {
            return name + " [" + rarity + "] (Puissance: " + power + ")";
        }

        GameItem copy() {
            return new GameItem(type, rarity, name, power);
        }

        static GameItem healPotion(Rarity r) {
            int heal = 15;
            String n = "Potion de soin";
            if (r == Rarity.RARE) heal = 30;
            if (r == Rarity.ULTRA_RARE) heal = 45;
            if (r == Rarity.EPIC) heal = 70;
            if (r == Rarity.LEGENDARY) heal = 120;
            return new GameItem(ItemType.HEAL, r, n, heal);
        }

        static GameItem venom(Rarity r) {
            int dmg = 5;
            String n = "Venin";
            if (r == Rarity.RARE) dmg = 10;
            if (r == Rarity.ULTRA_RARE) dmg = 15;
            if (r == Rarity.EPIC) dmg = 25;
            if (r == Rarity.LEGENDARY) dmg = 40;
            return new GameItem(ItemType.VENOM, r, n, dmg);
        }

        static GameItem fortify() {
            return new GameItem(ItemType.FORTIFY, Rarity.RARE, "Potion de Renforcement", 0);
        }
    }

    static class DailyState {
        LocalDate lastClaim = null;
    }

    static class PvPMatch {
        final long channelId;
        boolean active = false;
        long pending = 0;
        int turn = 1;

        List<Long> teamA = new ArrayList<>();
        List<Long> teamB = new ArrayList<>();

        Set<Long> acted = new HashSet<>();
        Map<Long, Integer> specialUsed = new HashMap<>();
        Map<Long, Buff> buffs = new HashMap<>();

        // shield per teamIndex (0 teamA, 1 teamB)
        Map<Integer, Integer> teamShield = new HashMap<>();

        PvPMatch(long channelId) {
            this.channelId = channelId;
        }

        boolean contains(long uid) { return teamA.contains(uid) || teamB.contains(uid); }

        boolean isOpponent(long a, long b) {
            return (teamA.contains(a) && teamB.contains(b)) || (teamB.contains(a) && teamA.contains(b));
        }

        List<Long> teamOf(long uid) {
            if (teamA.contains(uid)) return teamA;
            return teamB;
        }

        int teamIndex(long uid) {
            return teamA.contains(uid) ? 0 : 1;
        }

        List<Long> allPlayers() {
            List<Long> all = new ArrayList<>();
            all.addAll(teamA);
            all.addAll(teamB);
            return all;
        }

        boolean isTeamDead(Map<Long, PlayerData> players, List<Long> team) {
            for (Long uid : team) {
                PlayerData p = players.get(uid);
                if (p != null && p.currentHp > 0) return false;
            }
            return true;
        }
    }
}
