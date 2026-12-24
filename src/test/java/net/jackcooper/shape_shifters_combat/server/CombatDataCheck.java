package net.jackcooper.shape_shifters_combat.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.util.Identifier;

public final class CombatDataCheck {
    private static final String MOD = "shape_shifters_combat:";
    private static final String FOX = "frostbound:bell_fox";
    private static final String GUARD = "frostbound:howler";

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }

    private static Catalog.Builder sample(Path path) throws IOException {
        var builder = new Catalog.Builder();
        try (var files = Files.walk(path)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList()) {
                String id = path.relativize(file).toString().replace('\\', '/').replaceFirst("/", ":");
                builder.apply(new Identifier(id), Files.readString(file));
            }
        }
        return builder;
    }

    private static void reject(String path, String patch, String message) {
        try {
            var builder = new Catalog.Builder();
            builder.apply(new Identifier(MOD + "shape_shifters_combat/" + path + ".json"), patch);
            builder.build();
            throw new AssertionError("accepted invalid " + path);
        } catch (IllegalArgumentException error) {
            check(error.getMessage().contains(message), error.toString());
        }
    }

    private static Squad team(Catalog book, String name) {
        return new Squad(book, name, false, new Random(17), (piece, slot) -> {});
    }

    private static void defaults() {
        Catalog base = Catalog.bundled();
        check(base.forms.size() == 29 && base.cards.size() == 21 && base.bonds.size() == 8, "bundled content");
        for (int level = 3; level <= 5; level++) check(base.rules.xpNeeded(level) == 4 * (level - 1), "XP table");
        check(base.rules.life == 30 && base.rules.startingGold == 12, "opening");
        Form vex = base.forms.get(MOD + "vex");
        check(vex.hp == 60 && vex.power == 15 && vex.ability.get("first_damage") == 150, "Vex balance");
        check(base.forms.get(MOD + "spirit").ability.get("damage") == 250, "backstab");
        check(base.forms.get(MOD + "orcafis").ability.get("damage") == 110, "taunt");
        reject("forms/vex", "{\"health\":-1}", "health");
        reject("forms/wolf", "{\"skill\":\"example:missing\"}", "example:missing");
        reject("skills/pack", "{\"summon\":\"shape_shifters_combat:red\"}", "summon");
        reject("cards/market", "{\"effects\":[{\"on\":\"sell\",\"actions\":[{\"op\":\"run\",\"amount\":1}]}],\"description\":\"bad\"}", "unknown op");
        reject("rules", "{\"shop_chances\":[]}", "shop_chances");
    }

    private static void shop(Catalog pack) {
        List<Piece> upgrades = new ArrayList<>();
        Squad team = new Squad(pack, "one", false, new Random(18), (p, slot) -> upgrades.add(p));
        Form fox = pack.forms.get(FOX);
        Form snow = pack.forms.get(MOD + "snow");
        check(fox.style == snow.style && fox != snow, "shared style, independent identity");
        team.slots[0] = new Piece(snow, 1);
        UUID player = UUID.randomUUID();
        team.trade(new Wire.Command(player, "buy", 0, 0, snow.id));
        check(team.coins == 12 && team.shop[0] == fox, "reject wrong client identity");
        for (int i : new int[]{0, 3, 4}) team.trade(new Wire.Command(player, "buy", i, 0, fox.id));
        check(upgrades.equals(List.of(new Piece(fox, 2))) && team.slots[0].form() == snow, "promotion by stable ID");
        team.slots[1] = new Piece(fox, 1);
        team.slots[2] = new Piece(fox, 2);
        check(Bond.count(team.slots).get(fox.clan) == 1, "no duplicate bond");
        team.slots[3] = new Piece(pack.forms.get(GUARD), 1);
        check(Battle.preview(team).get(1).max() == 187, "custom tier");
    }

    private static void battle(Catalog book) {
        Squad left = team(book, "one"), right = team(book, "two");
        left.slots[15] = new Piece(book.forms.get(GUARD), 2);
        left.slots[10] = new Piece(book.forms.get(FOX), 2);
        right.slots[15] = new Piece(book.forms.get(MOD + "orcafis"), 3);
        var fight = new Battle(new Squad[]{left, right}, 0, 1, false);
        var rng = new Random(42);
        boolean shield = false, wolves = false, vex = false;
        while (!fight.done()) {
            fight.step(rng);
            for (Wire.Unit u : fight.view(0)) {
                if (u.enemy()) continue;
                String id = u.piece().form().id;
                shield |= id.equals(FOX) && u.shield() > 0;
                wolves |= id.equals(MOD + "wolf_pup");
                vex |= id.equals(MOD + "vex");
            }
        }
        check(wolves && vex && shield, "reused pack skill, custom shield and summon");
    }

    private static void rewards(Catalog pack) {
        Squad a = team(pack, "a"), b = team(pack, "b");
        a.cards.add(pack.cards.get("frostbound:bounty"));
        a.slots[15] = new Piece(pack.forms.get(FOX), 3);
        for (int i = 13; i < 16; i++) b.slots[i] = new Piece(pack.forms.get(MOD + "spider"), 1);
        Battle fight = new Battle(new Squad[]{a,b}, 0, 1, false);
        var rng = new Random(123);
        while (!fight.done()) fight.step(rng);
        check(fight.winner() == 0 && a.coins == 13, "three kills, one player reward");
    }

    private static void editions(Path path, Catalog initial) throws IOException {
        UUID player = UUID.randomUUID();
        Match old = new Match(List.of("one"), List.of(player), initial);
        var changes = sample(path);
        changes.apply(new Identifier("frostbound:shape_shifters_combat/forms/bell_fox.json"), "{\"health\":199}");
        changes.apply(new Identifier(MOD + "shape_shifters_combat/skills/blink.json"), "{\"params\":{\"damage\":345}}");
        changes.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"), "{\"starting_gold\":19}");
        Catalog next = changes.build();
        Match fresh = new Match(List.of("one"), List.of(player), next);
        check(old.view(player).coins() == 12 && old.view(player).shop()[0].hp == 156, "old match retained");
        check(fresh.view(player).coins() == 19 && fresh.view(player).shop()[0].hp == 199, "new match refreshed");
        check(next.forms.get(MOD + "spirit").ability.get("damage") == 345, "single parameter override");
        var copy = Catalog.decode(next.encoded);
        String json = Wire.encode(new Wire.State(UUID.randomUUID(), true, null, fresh.view(player)));
        check(!json.contains("params") && !json.contains("health"), "state sends IDs only");
        Wire.View client = Wire.decoder(copy).fromJson(json, Wire.State.class).game();
        check(client.shop()[0] == copy.forms.get(FOX), "canonical client reference");
        check(client.units().isEmpty(), "opponent formation hidden");
    }

    private static Piece recruit(String name) {
        return new Piece(Catalog.bundled().forms.get(MOD + name), 1);
    }

    // Keep the first actor first to make range/position assertions independent of initiative.
    private static Random fixedOrder() {
        return new Random(0) {
            @Override public int nextInt(int bound) { return bound - 1; }
        };
    }

    private static void deer() {
        Catalog book = Catalog.bundled();
        Random order = fixedOrder();
        Squad a = team(book, "near"), b = team(book, "far");
        a.slots[15] = recruit("mistveil");
        b.slots[15] = recruit("orcafis");
        b.slots[0] = recruit("snow");
        b.slots[10] = recruit("red");
        Battle duel = new Battle(new Squad[]{a,b}, 0, 1, false);
        duel.step(order);
        var before = duel.view(0);
        duel.step(order);
        var after = duel.view(0);
        check(after.get(0).skill() && after.get(0).goal() == 0, "exchange on first strike");
        check(after.get(3).cell() == before.get(1).cell() && after.get(1).cell() == before.get(3).cell(),
                "exchange the first target with the farthest ranged enemy");
        check(after.get(1).exchanged() && !after.get(2).exchanged() && after.get(3).exchanged(), "only two move");
        check(before.get(3).hp() - after.get(3).hp() == a.slots[15].power() && after.get(1).hp() == before.get(1).hp(),
                "damage stays on the original target");
        check(duel.view(1).get(0).trajectory().equals(after.get(0).trajectory().stream().map(Board::mirror).toList()),
                "opponent sees mirrored portals");
        while (!duel.done()) {
            duel.step(order);
            check(!duel.view(0).get(0).skill(), "exchange only once");
        }

        a = team(book, "near");
        b = team(book, "far");
        a.slots[14] = recruit("sika_deer");
        a.slots[15] = recruit("snow");
        a.slots[17] = recruit("fox");
        b.slots[17] = new Piece(book.forms.get(MOD + "orcafis"), 3);
        duel = new Battle(new Squad[]{a,b}, 0, 1, false);
        while (!duel.done() && !duel.view(0).get(0).skill()) duel.step(order);
        var shield = duel.view(0);
        check(shield.get(0).shield() > 0 && shield.get(1).shield() == shield.get(1).max() * 12 / 100,
                "guard shields self and a nearby ally");
        check(shield.get(2).shield() == 0 && shield.get(3).shield() == 0, "guard excludes distant allies and enemies");

        a = team(book, "near");
        b = team(book, "far");
        a.slots[14] = recruit("crownwood");
        a.slots[17] = recruit("snow");
        b.slots[14] = b.slots[17] = recruit("red");
        check(a.slots[14].form().grade.equals("S") && a.slots[14].form().price == 4, "S-tier healer");
        duel = new Battle(new Squad[]{a,b}, 0, 1, false);
        while (!duel.done() && !duel.view(0).get(0).skill()) duel.step(order);
        var healed = duel.view(0);
        check(healed.get(0).recovered() == 41 && healed.get(1).recovered() == 41, "team-wide healing");
        check(healed.get(2).recovered() == 0 && healed.get(3).recovered() == 0, "no enemy healing");
    }

    private static void crowdedFront() {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/fox.json"),
                "{\"health\":5000,\"attack\":1}");
        Catalog book = builder.build();
        Piece fox = new Piece(book.forms.get(MOD + "fox"), 1);
        Piece melee = new Piece(book.forms.get(MOD + "axolotl"), 1);
        for (boolean wall : new boolean[]{true, false}) {
            Squad a = team(book, "near"), b = team(book, "far");
            if (wall) {
                a.slots[10] = a.slots[11] = melee;
                for (int i = 14; i <= 17; i++) a.slots[i] = b.slots[i] = fox;
            } else {
                for (int i : new int[]{0, 1, 2, 5, 6, 9}) a.slots[i] = melee;
                b.slots[4] = fox;
            }
            Battle fight = new Battle(new Squad[]{a,b}, 0, 1, false);
            Random rng = new Random(312321);
            var before = fight.view(0);
            boolean[] attacked = new boolean[6];
            for (int i = 0; i < 20; i++) {
                fight.step(rng);
                var near = fight.view(0);
                var far = fight.view(1);
                boolean[] occupied = new boolean[Board.SIZE];
                for (var unit : near) {
                    if (unit.hp() == 0) continue;
                    check(!occupied[unit.cell()], "handoff cannot stack pieces");
                    occupied[unit.cell()] = true;
                    check(Board.distance(before.get(unit.id()).cell(), unit.cell()) <= 1, "one step per fighter");
                    check(Board.mirror(unit.cell()) == far.get(unit.id()).cell(), "mirrored movement");
                    if (unit.aim() >= 0 && !unit.enemy()) {
                        check(Board.distance(unit.cell(), unit.aim()) <= unit.piece().form().range, "attack range");
                        attacked[unit.id()] = true;
                    }
                }
                before = near;
            }
            for (boolean acted : attacked) check(acted, wall ? "rear line trapped" : "no turn at the front");
        }
    }

    private static Battle summonDuel(String summoner, int health, String opponent, int enemyHealth, int seconds) {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/" + summoner + ".json"), "{\"health\":" + health + "}");
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/" + opponent + ".json"), "{\"health\":" + enemyHealth + "}");
        builder.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"), "{\"battle_seconds\":" + seconds + "}");
        Catalog book = builder.build();
        Squad a = team(book, "near"), b = team(book, "far");
        a.slots[15] = new Piece(book.forms.get(MOD + summoner), 1);
        b.slots[15] = new Piece(book.forms.get(MOD + opponent), 1);
        return new Battle(new Squad[]{a,b}, 0, 1, false);
    }

    private static void summonsKeepFighting() {
        Random order = fixedOrder();
        for (Battle fight : List.of(summonDuel("wolf", 100, "mistveil", 90, 30),
                                    summonDuel("fallen", 90, "mistveil", 140, 30))) {
            while (!fight.done() && fight.survivingPieces(false) > 0) fight.step(order);
            check(!fight.done() && fight.survivingPieces(true) == 1, "summoner death must not end battle");
            boolean attacked = false;
            while (!fight.done()) {
                fight.step(order);
                for (var u : fight.view(0)) {
                    if (!u.enemy() && u.piece().form().summon() && u.aim() >= 0) attacked = true;
                }
            }
            check(attacked && fight.winner() == 0, "summons can win after their owner dies");
            check(fight.survivingPieces(false) == 0, "no extra player damage for surviving summons");
        }

        Battle both = summonDuel("wolf", 80, "wolf", 80, 30);
        for (int i = 0; i < 12; i++) both.step(order);
        check(!both.done() && both.survivingPieces(false) == 0 && both.survivingPieces(true) == 0,
                "both teams can keep fighting with just summons");
        while (!both.done()) both.step(order);
        check(both.winner() == 1, "far-side summons can win");
        Battle timeout = summonDuel("wolf", 80, "wolf", 80, 6);
        for (int i = 0; i < 12; i++) timeout.step(order);
        check(timeout.done() && timeout.winner() == 1, "summon-only timeout uses remaining health");
    }

    public static void main(String[] args) throws IOException {
        defaults();
        deer();
        crowdedFront();
        summonsKeepFighting();
        Path path = Path.of(args[0]);
        var builder = sample(path);
        Catalog pack = builder.build();
        shop(pack);
        battle(pack);
        editions(path, pack);
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/spider.json"), "{\"health\":1}");
        rewards(builder.build());
        System.out.println("Combat definitions, sample pack, battle, upgrade, validation, reload and wire checks passed.");
    }
}
