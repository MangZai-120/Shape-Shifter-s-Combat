package net.jackcooper.shape_shifters_combat.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.client.CustomModelCheck;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;
import net.jackcooper.shape_shifters_combat.master.VillageMasterCheck;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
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

    private static Identifier file(String path) {
        return new Identifier(MOD + "shape_shifters_combat/" + path + ".json");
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
        reject("rules", "{\"interest_per\":0}", "interest_per");
        reject("rules", "{\"interest_amount\":-1}", "interest_amount");
        reject("rules", "{\"interest_cap\":-1}", "interest_cap");
    }

    private static JsonObject language(String locale) throws IOException {
        String path = "/assets/shape_shifters_combat/lang/" + locale + ".json";
        try (var stream = CombatDataCheck.class.getResourceAsStream(path)) {
            check(stream != null, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void formFields() {
        Catalog base = Catalog.bundled();
        check(!base.requiresPackClient(), "bundled definitions are readable by old clients");
        for (Form f : base.forms.values()) {
            check(f.range == f.reach.cells && f.attackIntervalSteps == 3 && f.shopWeight == 1, "legacy defaults " + f.id);
        }
        reject("forms/fox", "{\"range\":0}", "range");
        reject("forms/fox", "{\"range\":9}", "range");
        reject("forms/fox", "{\"range\":2.5}", "range");
        reject("forms/fox", "{\"range\":2,\"reach\":\"long\"}", "requires reach ranged");
        reject("forms/fox", "{\"attack_interval_steps\":0}", "attack_interval_steps");
        reject("forms/fox", "{\"attack_interval_steps\":21}", "attack_interval_steps");
        reject("forms/fox", "{\"shop_weight\":0}", "shop_weight");
        reject("forms/fox", "{\"shop_weight\":10001}", "shop_weight");
        for (String patch : List.of("{\"range\":1}", "{\"attack_interval_steps\":3}", "{\"shop_weight\":1}")) {
            var builder = new Catalog.Builder();
            builder.apply(file("forms/ocelot"), patch);
            check(builder.build().requiresPackClient(), "explicit defaults still need new decoder " + patch);
        }
        var style = new Catalog.Builder();
        style.apply(file("styles/unassigned"), """
                {"preset":"custom","model":"test:pieces/cub.geo.json","texture":"test:pieces/cub.png"}
                """);
        check(style.build().requiresPackClient(), "even unreferenced custom styles need new clients");

        var builder = new Catalog.Builder();
        builder.apply(file("forms/ocelot"), "{\"range\":2,\"attack_interval_steps\":1,\"shop_weight\":10000}", "lower.zip");
        builder.apply(file("forms/fox"), "{\"range\":1}");
        builder.apply(file("forms/red"), "{\"reach\":\"long\",\"range\":4}");
        builder.apply(file("forms/new"), """
                {"name":"new","health":41,"attack":5,"price":1,"range":8,
                 "skill":"shape_shifters_combat:pounce","style":"shape_shifters_combat:ocelot",
                 "clan":"shape_shifters_combat:grove","role":"shape_shifters_combat:hunt"}
                """);
        Catalog packed = builder.build();
        check(!packed.encoded.contains("lower.zip"), "pack origin stays on server");
        Catalog copy = Catalog.decode(packed.encoded);
        Form cat = copy.forms.get(MOD + "ocelot");
        check(copy.requiresPackClient() && cat.reach == Form.Reach.RANGED && cat.range == 2
                && cat.attackIntervalSteps == 1 && cat.shopWeight == 10000, "range-only overlay survives synchronization");
        check(copy.forms.get(MOD + "new").reach == Form.Reach.LONG
                && copy.forms.get(MOD + "fox").reach == Form.Reach.MELEE, "infer reach without a preset");
        var overlay = new Catalog.Builder(packed);
        overlay.apply(file("forms/ocelot"), "{\"reach\":\"long\"}", "upper.zip");
        Form changed = overlay.build().forms.get(MOD + "ocelot");
        check(changed.range == 4 && changed.shopWeight == 10000 && packed.forms.get(MOD + "ocelot").range == 2
                && base.forms.get(MOD + "ocelot").range == 1, "legacy reach overrides range without changing other editions");
    }

    private static void origins() {
        var patches = new Catalog.Builder();
        patches.apply(file("skills/sonar"), "{\"params\":{\"damage\":1001}}", "lower.zip");
        patches.apply(file("skills/sonar"), "{\"params\":{\"expose_ticks\":45}}", "upper.zip");
        try {
            patches.build();
            throw new AssertionError("accepted invalid lower-layer skill parameter");
        } catch (IllegalArgumentException e) {
            check(e.getMessage().contains("sonar.json.params.damage in lower.zip"), e.getMessage());
        }
        patches.apply(file("skills/sonar"), "{\"params\":{\"damage\":90}}", "fix.zip");
        patches.apply(file("skills/sonar"), """
                {"effects":[{"on":"attack","actions":[{"op":"summon","form":"shape_shifters_combat:vex","amount":1}]}]}
                """, "summons.zip");
        Catalog server = patches.build();
        var overlay = new Catalog.Builder(server);
        overlay.apply(file("skills/sonar"), "{\"charge\":4}", "room.zip");
        overlay.apply(file("forms/vex"), "{\"enabled\":false}", "room.zip");
        overlay.apply(file("skills/call_vex"), "{\"summon\":\"shape_shifters_combat:wolf_pup\"}", "room.zip");
        try {
            overlay.build();
            throw new AssertionError("accepted missing summon in inherited effect");
        } catch (IllegalArgumentException e) {
            check(e.getMessage().contains("sonar.json.effects[0].actions[0].form in summons.zip"), e.getMessage());
        }
    }

    private static void weightedShop() {
        Catalog base = Catalog.bundled();
        Random reference = new Random(17);
        Squad team = team(base, "legacy");
        Form[] expected = new Form[Board.SHOP_SIZE];
        for (int i = 0; i < expected.length; i++) {
            int tier = base.rules.shopTier(team.level, reference.nextInt(100));
            var pool = base.recruits(tier);
            expected[i] = pool.get(reference.nextInt(pool.size()));
        }
        for (int i = 0; i < base.opening.size(); i++) {
            var pool = base.opening.get(i);
            expected[i] = pool.get(reference.nextInt(pool.size()));
        }
        check(List.of(team.shop).equals(List.of(expected)) && team.random.nextLong() == reference.nextLong(),
                "legacy shop sequence and random cursor");

        var builder = new Catalog.Builder();
        builder.apply(file("forms/axolotl"), "{\"shop_weight\":5}");
        Catalog weighted = builder.build();
        var tier = weighted.recruits(1);
        int total = tier.size() + 4;
        Random rolls = new Random(0) {
            int cursor;
            @Override public int nextInt(int bound) {
                check(bound == total, "one roll over weighted tier");
                return cursor++;
            }
        };
        for (Form form : tier) {
            int weight = form.id.equals(MOD + "axolotl") ? 5 : 1;
            for (int i = 0; i < weight; i++) check(weighted.rollRecruit(1, rolls) == form, "weighted interval " + form.id);
        }
        for (int seed = 0; seed < 16; seed++) {
            Squad original = new Squad(base, "base", false, new Random(seed), (p, slot) -> {});
            Squad custom = new Squad(weighted, "custom", false, new Random(seed), (p, slot) -> {});
            for (int i = 0; i < base.opening.size(); i++) {
                check(original.shop[i].id.equals(custom.shop[i].id), "explicit opening lists remain uniform");
            }
        }
    }

    private static void interest() {
        Catalog book = Catalog.bundled();
        int[][] cases = {{0,0,0}, {9,0,0}, {10,2,3}, {19,2,3}, {20,4,6}, {29,4,6}, {30,6,9}, {100,6,9}};
        for (int[] row : cases) {
            for (int column = 1; column <= 2; column++) {
                Squad s = team(book, "saver");
                s.coins = row[0];
                if (column == 2) s.cards.add(book.cards.get(MOD + "savings"));
                int preview = book.rules.interest(s.coins, 2, s.cards);
                check(preview == row[column], "interest preview at " + row[0] + " column " + column);
                s.nextTurn(2, true, false);
                check(s.coins == row[0] + 7 + 1 + preview, "win payout at " + row[0]);
            }
        }
        Squad s = team(book, "trader");
        s.cards.add(book.cards.get(MOD + "mine"));
        s.cards.add(book.cards.get(MOD + "savings"));
        s.coins = 20;
        check(s.trade(new Wire.Command(UUID.randomUUID(), "buy", 0, 0, s.shop[0].id)) && s.coins == 19,
                "purchase crosses interest threshold");
        s.nextTurn(2, false, true);
        check(s.coins == 19 + 7 + 3 + 1 && s.freeRolls == 1, "mine cannot raise closing balance for interest");
        s.nextTurn(3, false, false);
        check(s.coins == 30 + 7 + 9 && s.freeRolls == 0, "draw earns interest on the new balance");

        var builder = new Catalog.Builder();
        Identifier rules = new Identifier(MOD + "shape_shifters_combat/rules.json");
        builder.apply(rules, "{\"interest_per\":5,\"interest_amount\":3,\"interest_cap\":8}");
        Catalog custom = builder.build();
        check(custom.rules.interest(10, 2, List.of()) == 6 && custom.rules.interest(15, 2, List.of()) == 8,
                "custom rate and cap");
        builder.apply(rules, "{\"interest_cap\":0}");
        builder.apply(new Identifier(MOD + "shape_shifters_combat/cards/savings.json"), """
                {"description":"test","effects":[{"on":"round","once":"player","when":{"every_round":2},
                 "actions":[{"op":"gold","amount":1},{"op":"interest","per":10,"amount":1,"cap":3}]}]}
                """);
        Catalog onlyCards = builder.build();
        s = team(onlyCards, "bonus");
        s.cards.add(onlyCards.cards.get(MOD + "savings"));
        s.coins = 29;
        check(onlyCards.rules.interest(29, 2, s.cards) == 2 && onlyCards.rules.interest(29, 3, s.cards) == 0,
                "disabled base and conditional card");
        s.nextTurn(2, false, false);
        check(s.coins == 29 + 7 + 1 + 2, "mixed effect paid once");
        s.nextTurn(3, false, false);
        check(s.coins == 39 + 7, "odd round skips mixed effect");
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

    private static void lantern(Path data) throws IOException {
        Catalog book = sample(data).build();
        Squad player = team(book, "lantern"), opponent = team(book, "target");
        Form lantern = book.forms.get("lantern:lantern");
        check(book.requiresPackClient() && lantern.style.custom() && lantern.range == 2
                && lantern.shopWeight == 2 && lantern.attackIntervalSteps == 2, "lantern pack bindings");
        check(player.shop[3].id.equals(MOD + "ocelot") && player.shop[4].id.equals(MOD + "allay"), "lantern shop supports");
        UUID id = UUID.randomUUID();
        for (int slot = 0; slot < 3; slot++) player.trade(new Wire.Command(id, "buy", slot, 0, lantern.id));
        player.act(new Wire.Command(id, "move", Board.HOME, 15, ""), 1);
        Piece promoted = player.slots[15];
        check(player.coins == 6 && promoted.equals(new Piece(lantern, 2)) && promoted.hp() == 310 && promoted.power() == 34,
                "first three offers promote the sprite");
        opponent.slots[15] = new Piece(book.forms.get(MOD + "orcafis"), 1);
        Battle fight = new Battle(new Squad[]{player, opponent}, 0, 1, false);
        Random order = fixedOrder();
        for (int step = 1; step <= 5; step++) {
            fight.step(order);
            Wire.Unit sprite = fight.view(0).get(0);
            check((sprite.aim() >= 0) == (step % 2 == 1) && sprite.skill() == (step == 5),
                    "lantern attacks on steps 1, 3 and 5, casting on 5");
        }
        var units = fight.view(0);
        check(units.get(1).hp() == 320 - 4 * 34 && units.get(0).shield() == 31 - 14,
                "lantern skill adds one hit and shields the return attack");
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
        changes.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"), "{\"starting_gold\":19,\"interest_per\":5}");
        Catalog next = changes.build();
        Match fresh = new Match(List.of("one"), List.of(player), next);
        check(old.view(player).coins() == 12 && old.view(player).shop()[0].hp == 156, "old match retained");
        check(fresh.view(player).coins() == 19 && fresh.view(player).shop()[0].hp == 199, "new match refreshed");
        check(next.forms.get(MOD + "spirit").ability.get("damage") == 345, "single parameter override");
        var copy = Catalog.decode(next.encoded);
        String json = Wire.encode(new Wire.State(UUID.randomUUID(), true, null, fresh.view(player)));
        check(!json.contains("params") && !json.contains("health"), "state sends IDs only");
        Wire.View client = Wire.decoder(copy).fromJson(json, Wire.State.class).game();
        check(copy.rules.interest(client.coins(), client.round() + 1, client.cards()) == 6
                && old.catalog.rules.interest(19, 2, List.of()) == 2, "interest sync and per-match rules");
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

    private static Battle duel(Catalog book, String attacker, String defender) {
        Squad a = team(book, "a"), b = team(book, "b");
        a.slots[0] = new Piece(book.forms.get(MOD + attacker), 1);
        b.slots[0] = new Piece(book.forms.get(MOD + defender), 1);
        return new Battle(new Squad[]{a, b}, 0, 1, false);
    }

    private static void timingAndBurn() {
        var builder = new Catalog.Builder();
        builder.apply(file("forms/ocelot"), "{\"attack\":1,\"range\":8,\"attack_interval_steps\":1}");
        builder.apply(file("forms/orcafis"), "{\"health\":5000,\"range\":8,\"attack_interval_steps\":20}");
        Battle fast = duel(builder.build(), "ocelot", "orcafis");
        var order = fixedOrder();
        for (int step = 1; step <= 21; step++) {
            fast.step(order);
            var units = fast.view(0);
            check(units.get(0).aim() == Board.mirror(0) && units.get(0).cell() == 0, "attack every step at maximum range");
            check(units.get(1).aim() == (step == 1 || step == 21 ? 0 : -1), "twenty-step interval at " + step);
        }
        builder.apply(file("forms/red"), "{\"attack\":1,\"range\":8}");
        for (int burn : new int[]{0, 1}) {
            builder.apply(file("rules"), "{\"burn_percent\":" + burn + "}");
            Battle battle = duel(builder.build(), "red", "orcafis");
            battle.step(order);
            var first = battle.view(0).get(1);
            check(first.hp() == 4999 && first.burnTicks() == 40, "ordinary fire hit still ignites");
            battle.step(order);
            check(battle.view(0).get(1).hp() == first.hp(), "no early burn tick");
            battle.step(order);
            var tick = battle.view(0).get(1);
            check(tick.burnTicks() == 20 && tick.hp() == first.hp() - burn, "zero damage or positive burn floor");
            battle.step(order);
            check(battle.view(0).get(0).aim() == Board.mirror(0), "default attack interval remains three steps");
        }
    }

    private static void healingTargets() {
        var builder = new Catalog.Builder();
        builder.apply(file("forms/ocelot"), "{\"range\":8}");
        builder.apply(file("skills/pounce"), """
                {"effects":[{"on":"start","actions":[{"op":"damage","target":"self","amount":100}]}]}
                """);
        builder.apply(file("skills/mend"), """
                {"params":{"heal":100},"effects":[
                 {"on":"passive","actions":[{"op":"charge","amount":2}]},
                 {"on":"cast","actions":[{"op":"damage","target":"nearby_enemies","radius":8,"amount":100},
                                       {"op":"summon","target":"enemy","form":"shape_shifters_combat:vex","amount":1}]},
                 {"on":"attack","actions":[{"op":"summon","target":"self","form":"shape_shifters_combat:wolf_pup","amount":1}]}]}
                """);
        Catalog book = builder.build();
        Squad a = team(book, "healer"), b = team(book, "enemy");
        a.slots[0] = new Piece(book.forms.get(MOD + "allay"), 1);
        a.slots[1] = new Piece(book.forms.get(MOD + "ocelot"), 1);
        b.slots[0] = new Piece(book.forms.get(MOD + "orcafis"), 1);
        Battle battle = new Battle(new Squad[]{a, b}, 0, 1, false);
        var order = fixedOrder();
        battle.step(order);
        var first = battle.view(0);
        check(first.get(0).healing() && first.get(0).skill() && first.get(0).aim() == 1, "charged heal targets the ally");
        check(first.get(2).hp() == first.get(2).max() - a.slots[1].power(), "heal supplies no hostile splash center");
        check(first.size() == 4 && first.get(3).piece().form().id.equals(MOD + "wolf_pup")
                && Board.distance(first.get(3).cell(), 1) == 1, "only the self-centered summon appears");
        battle.step(order);
        var second = battle.view(0);
        check(second.get(3).aim() < 0 && second.get(1).hp() == first.get(1).hp(), "pup never pursues a healed ally");

        builder.apply(file("skills/sonar"), """
                {"effects":[{"on":"kill","actions":[{"op":"summon","target":"enemy","form":"shape_shifters_combat:vex","amount":1}]}]}
                """);
        builder.apply(file("forms/bat"), "{\"range\":8,\"attack\":1000}");
        Battle kill = duel(builder.build(), "bat", "orcafis");
        kill.step(order);
        var result = kill.view(0);
        check(result.size() == 3 && result.get(1).hp() == 0 && result.get(2).cell() == Board.mirror(0),
                "a defeated enemy remains a valid summon center");
    }

    private static void lethalRetaliation() {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/skills/taunt.json"), """
                {"effects":[{"on":"hurt","actions":[{"op":"damage","target":"enemy","amount":1000}]}]}
                """);
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/orcafis.json"), "{\"attack\":20}");
        builder.apply(new Identifier(MOD + "shape_shifters_combat/skills/mend.json"), """
                {"effects":[{"on":"passive","actions":[{"op":"song_percent","amount":40}]}]}
                """);
        builder.apply(new Identifier(MOD + "shape_shifters_combat/skills/ripple.json"), """
                {"effects":[{"on":"passive","actions":[{"op":"charge","amount":2}]}]}
                """);
        Catalog book = builder.build();
        // The ranged attacker acts first. The melee defender can only kill it this step by retaliating.
        for (String name : List.of("allay", "aling")) {
            Squad near = team(book, "near"), far = team(book, "far");
            near.slots[15] = new Piece(book.forms.get(MOD + name), 1);
            far.slots[15] = new Piece(book.forms.get(MOD + "orcafis"), 1);
            var fight = new Battle(new Squad[]{near, far}, 0, 1, false);
            fight.step(fixedOrder());
            var units = fight.view(0);
            Wire.Unit attacker = units.get(0), defender = units.get(1);
            check(attacker.skill() == name.equals("aling") && defender.hp() == defender.max() - near.slots[15].power()
                    && defender.aim() < 0, "opening hit triggers retaliation before defender acts for " + name);
            check(attacker.hp() == 0 && attacker.recovered() == 0 && fight.done() && fight.winner() == 1,
                    "no surviving ally to heal after lethal retaliation for " + name);
        }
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

    private static void lobbyReady() {
        RoomRoster seats = new RoomRoster(Wire.Mode.PRIVATE);
        UUID host = new UUID(0, 1), guest = new UUID(0, 2), other = new UUID(0, 3);
        seats.join(host, "Host");
        seats.join(guest, "Guest");
        check(!seats.due(10000) && !seats.counting(), "second player never auto-starts");
        check(!seats.confirm(host, seats.revision(), 0), "host must wait");
        check(!seats.readyGuest(host, seats.revision()) && !seats.readyGuest(other, seats.revision()), "only seated guests vote");
        check(seats.readyGuest(guest, seats.revision()) && !seats.readyGuest(guest, seats.revision()), "duplicate ready is idempotent");
        int old = seats.revision();
        check(!seats.confirm(guest, old, 1) && !seats.counting(), "guest cannot start");
        check(seats.confirm(host, old, 100), "host can start after guests");
        for (int i = 0; i < 100; i++) {
            check(!seats.due(100 + i) && seats.seconds(100 + i) == 5 - i / 20, "five full seconds");
            check(seats.refreshDue(100 + i) == (i > 0 && i % 20 == 0), "countdown broadcasts");
        }
        check(!seats.confirm(host, seats.revision(), 199), "repeated start cannot extend countdown");
        check(seats.cancel(guest) && !seats.due(200) && seats.size() == 2, "last-tick cancel retains seats");
        check(!seats.confirm(host, seats.revision(), 210), "guest must re-ready");
        check(seats.readyGuest(guest, seats.revision()) && !seats.counting(), "guest re-ready needs a fresh confirmation");
        check(!seats.confirm(host, old, 220), "stale confirmation rejected");
        check(seats.confirm(host, seats.revision(), 230) && seats.cancel(host), "host can cancel");
        check(seats.confirm(host, seats.revision(), 250), "guest vote retained");
        seats.join(other, "Other");
        check(!seats.due(350) && !seats.confirm(host, seats.revision(), 350), "joining cancels countdown");
        check(seats.readyGuest(other, seats.revision()) && seats.confirm(host, seats.revision(), 360), "all three ready");
        seats.leave(host);
        check(seats.host().equals(guest) && !seats.counting(), "host transfer cancels countdown");
        check(seats.confirm(guest, seats.revision(), 400), "new host confirms remaining votes");
        seats.leave(other);
        check(!seats.counting() && seats.confirm(guest, seats.revision(), 500), "leave cancels, solo confirms");
        check(!seats.due(599) && seats.due(600), "solo countdown");

        RoomRoster full = new RoomRoster(Wire.Mode.PRIVATE);
        for (int i = 1; i <= 8; i++) full.join(new UUID(0, i), "Player" + i);
        check(!full.counting() && !full.due(10000), "full lobby never auto-starts");
        int concurrent = full.revision();
        for (int i = 2; i <= 8; i++) check(full.readyGuest(new UUID(0, i), concurrent), "guest ready");
        check(!full.counting() && full.confirm(host, full.revision(), 10000), "host is the final vote");
        check(full.due(10100), "all eight ready");
        check(full.cancel(guest), "guest can unready");
        var lobby = full.view(other, null, 10100, null, new MatchQueue());
        check(lobby.me() == 2 && !lobby.ready(0) && !lobby.ready(1) && lobby.ready(2)
                && !lobby.guestsReady() && lobby.seconds() == -1, "cancel clears only two ready flags");
    }

    private static void openingPairs() {
        List<String> names = new ArrayList<>();
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            names.add("P" + i);
            ids.add(new UUID(0, i));
        }
        Random random = new Random(71313);
        int[] opponents = new int[8];
        int solo = 0, duo = 0;
        for (int n = 0; n < 128; n++) {
            Match game = new Match(names, ids, Catalog.bundled(), random);
            for (int i = 0; i < 8; i++) {
                var view = game.view(ids.get(i));
                int rival = view.opponent();
                check(view.me() == i && !view.echo() && rival != i
                        && game.view(ids.get(rival)).opponent() == i, "reciprocal opening pairs, stable seats");
                opponents[i] |= 1 << rival;
            }
            Match one = new Match(names.subList(0, 1), ids.subList(0, 1), Catalog.bundled(), random);
            Match two = new Match(names.subList(0, 2), ids.subList(0, 2), Catalog.bundled(), random);
            solo |= 1 << one.view(ids.get(0)).opponent();
            duo |= 1 << two.view(ids.get(0)).opponent();
        }
        for (int mask : opponents) check(Integer.bitCount(mask) == 7, "all opening opponents reachable");
        check(solo == 254 && duo == 254, "NPC seats participate equally in opening pairing");
    }

    private static void matchmaking() {
        Random rng = new Random(223);
        MatchQueue queue = new MatchQueue();
        UUID host = new UUID(1, 1), guest = new UUID(1, 2);
        queue.join(host, 0);
        queue.join(host, 300);
        check(queue.size() == 1 && queue.seconds(host, 300) == 15, "no duplicate queue entry");
        check(queue.poll(700, rng).isEmpty() && queue.seconds(host, 700) == 0, "lone player waits");
        queue.join(guest, 702);
        check(queue.poll(702, rng).size() == 2, "second arrival after timeout");
        queue.join(host, 710);
        queue.join(guest, 720);
        check(queue.poll(1309, rng).isEmpty() && queue.poll(1310, rng).size() == 2, "thirty seconds");
        queue.join(host, 1500);
        queue.remove(host);
        for (int i = 0; i < 9; i++) queue.join(new UUID(2,i), 1600);
        var group = queue.poll(1600, rng);
        check(group.size() == 8 && group.stream().distinct().count() == 8 && !group.contains(host)
                && queue.size() == 1 && queue.poll(2400, rng).isEmpty(), "full queue starts, remainder waits");

        RoomRoster master = new RoomRoster(Wire.Mode.MASTER);
        master.join(host, "A");
        master.join(guest, "B");
        int prior = master.revision();
        master.readyGuest(guest, prior);
        check(!master.configure(guest, 0, 1) && master.configure(host, 0, 1), "only host changes speed");
        check(!master.readyGuest(guest, prior), "reject vote sent before settings changed");
        check(!master.confirm(host, master.revision(), 0), "changing rules resets readiness");
        check(master.settings().stepTicks() == 5 && master.capacity() == 7, "reserved seat");
        check(master.readyGuest(guest, master.revision()) && master.confirm(host, master.revision(), 10)
                && !master.configure(host, 0, 1), "rules frozen during countdown");
        for (int i = 3; i <= 7; i++) master.join(new UUID(1,i), "G" + i);
        check(master.size() == master.capacity() && !master.counting(), "seven guests fill master lobby");
        try {
            master.join(new UUID(1,8), "Overflow");
            throw new AssertionError("eighth human took the master's seat");
        } catch (IllegalStateException expected) {
            check(master.size() == 7, "master seat preserved");
        }
        var settings = new RoomSettings(5, 20, 10);
        Catalog book = Catalog.bundled();
        var solo = new Match(List.of("A"), List.of(host), book, rng, settings, true);
        var view = solo.view(host);
        check(view.seats().get(7).name().equals(ShapeShiftersCombat.MASTER_KEY), "master occupies reserved seat");
        check(view.seats().stream().filter(s -> s.name().equals(ShapeShiftersCombat.MASTER_KEY)).count() == 1
                && view.battleSeconds() == 20 && view.seconds() == 10 && view.stepTicks() == 5, "master match settings");
        var publicGame = new Match(List.of("A","B"), List.of(host,guest), book);
        check(publicGame.view(host).seats().stream().noneMatch(s -> s.name().equals(ShapeShiftersCombat.MASTER_KEY))
                && publicGame.view(host).seconds() == 45, "public matches only use ordinary bots and default rules");
    }

    private static void visibleBonds() {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"), """
                {"starting_level":5,"starting_gold":20,"draft_rounds":[],"first_plan_seconds":1,
                 "battle_seconds":3,"result_ticks":2,"opening_shop":[["shape_shifters_combat:axolotl"],
                 ["shape_shifters_combat:aling"],["shape_shifters_combat:snow"],
                 ["shape_shifters_combat:orcafis"],["shape_shifters_combat:axolotl"]]}
                """);
        Catalog book = builder.build();
        Bond tide = book.bonds.get(MOD + "tide");
        Bond ward = book.bonds.get(MOD + "ward");
        check(tide.level(1) == 0 && tide.level(2) == 1 && tide.level(3) == 1 && tide.level(4) == 2,
                "bond display uses tier index, not number of forms");
        check(tide.includes(book.forms.get(MOD + "snow")) && !tide.includes(book.forms.get(MOD + "allay"))
                && !book.forms.get(MOD + "wolf_pup").clan.includes(book.forms.get(MOD + "wolf_pup")),
                "highlight only regular members");
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 8; i++) ids.add(new UUID(8,i));
        var game = new Match(ids.stream().map(UUID::toString).toList(), ids, book, new Random(43));
        for (int i = 0; i < ids.size(); i++) {
            UUID id = ids.get(i);
            var opening = game.view(id);
            check(opening.opponentBonds().isEmpty(), "hidden preparation");
            for (int slot = 0; slot < (i % 2 == 0 ? 5 : 2); slot++)
                game.command(id, new Wire.Command(id, "buy", slot, 0, opening.shop()[slot].id));
        }
        for (int i = 0; i < 20; i++) game.tick();
        for (UUID id : ids) {
            var view = game.view(id);
            check(view.phase() == Wire.Phase.FIGHT, "show bonds in battle");
            var active = view.opponentBonds();
            if (view.opponent() % 2 == 0) {
                check(active.size() == 2 && active.get(tide) == 4 && active.get(ward) == 2,
                        "duplicate forms count once, inactive bonds hidden");
            } else check(active.size() == 1 && active.get(tide) == 2, "counts relative to viewer");
        }
        UUID planner = ids.get(1);
        var opening = game.view(planner);
        check(game.command(planner, new Wire.Command(planner, "buy", 2, 0, opening.shop()[2].id)), "buy during battle");
        Piece reserve = game.view(planner).slots()[Board.HOME];
        check(reserve != null && !game.command(planner, new Wire.Command(planner, "reserve", Board.HOME, 10,
                book.dragTarget(2, reserve))), "reject a stale reservation");
        check(game.command(planner, new Wire.Command(planner, "reserve", Board.HOME, 10,
                book.dragTarget(1, reserve))) && game.view(planner).slots()[10] == null, "reserve for next round only");
        for (int i = 0; i < 65 && game.view(ids.get(0)).phase() == Wire.Phase.FIGHT; i++) game.tick();
        check(game.view(ids.get(0)).phase() == Wire.Phase.RESULT && !game.view(ids.get(0)).opponentBonds().isEmpty(),
                "show starting bonds through results");
        check(game.view(planner).slots()[10] == null && Bond.count(game.view(planner).slots()).get(tide) == 2,
                "settlement keeps the same lineup for both players");
        game.tick();
        game.tick();
        check(game.view(ids.get(0)).phase() == Wire.Phase.PLAN && game.view(ids.get(0)).opponentBonds().isEmpty(),
                "new preparation clears opponent tiers");
        check(game.view(planner).slots()[10] == reserve && Bond.count(game.view(planner).slots()).get(tide) == 3,
                "apply the reservation to the new planning preview");
    }

    private static void spectators() {
        Catalog.Builder builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"),
                "{\"life\":1,\"first_plan_seconds\":1,\"plan_seconds\":1,\"battle_seconds\":1,\"result_ticks\":1}");
        UUID person = new UUID(4, 1);
        Match game = new Match(List.of("A"), List.of(person), builder.build(), new Random(45));
        var watch = new Wire.Command(person, "watch", -1, 0, "");
        check(!game.command(person, watch), "active player cannot spectate");
        for (int i = 0; i < 41; i++) game.tick();
        check(!game.finished() && game.view(person).seats().get(0).rank() > 1, "last human may watch bots");
        check(game.command(person, watch), "start spectating");
        var view = game.view(person);
        check(view.me() == 0 && view.watching() > 0 && view.offers().isEmpty() && view.cards().isEmpty()
                && view.coins() == 0 && view.xp() == 0 && view.freeRolls() == 0 && !view.lock()
                && view.saleBonus() == 0 && view.nextBoard() == 0, "private economy and cards hidden");
        check(view.seats().stream().allMatch(seat -> seat.level() == 0 && !seat.ready())
                && view.seats().get(view.me()).rank() > 1, "spectators only see public standings");
        for (var offer : view.shop()) check(offer == null, "private shop hidden");
        for (int i = Board.HOME; i < view.slots().length; i++) check(view.slots()[i] == null, "private bench hidden");
        check(!game.command(person, new Wire.Command(person,"buy",0,0,FOX)), "spectator cannot trade");
        for (int i = 0; i < 8; i++) {
            boolean living = view.seats().get(i).rank() == 0;
            check(game.command(person, new Wire.Command(person,"watch",i,0,"")) == living, "living seats only");
            if (living) check(game.view(person).watching() == i, "select by seat ID");
        }
        for (int i = 0; i < 500 && !game.finished(); i++) {
            game.tick();
            view = game.view(person);
            if (view.spectating()) check(view.seats().get(view.watching()).rank() == 0, "auto-switch after elimination");
        }
        check(game.finished() && !view.spectating() && view.seats().stream().filter(s -> s.rank() == 1).count() == 1,
                "spectators reach a single champion");
    }

    private static void commandUpdates() {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier(MOD + "shape_shifters_combat/rules.json"),
                "{\"life\":1,\"first_plan_seconds\":1,\"result_ticks\":1,\"draft_rounds\":[]}");
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) ids.add(new UUID(9, i));
        Match game = new Match(ids.stream().map(UUID::toString).toList(), ids, builder.build(), new Random(83));
        UUID actor = ids.get(0);
        int rival = game.view(actor).opponent();
        UUID observer = ids.get(rival);
        // Give exactly one side of each pairing a piece, leaving four observers after round one.
        for (UUID id : ids) {
            Wire.View view = game.view(id);
            if (view.me() < view.opponent()) game.command(id, new Wire.Command(id, "buy", 0, 0, view.shop()[0].id));
        }
        for (int i = 0; i < 21; i++) game.tick();
        check(game.view(actor).phase() == Wire.Phase.PLAN && game.command(observer,
                new Wire.Command(observer, "watch", 0, 0, "")), "watch a human during planning");
        var deployed = game.view(actor).units();
        var shared = game.standings();
        check(game.view(actor, shared).seats() != game.view(observer, shared).seats()
                && game.view(actor, shared).seats() == game.view(actor, shared).seats(),
                "a broadcast shares standings only within the same visibility scope");
        game.command(actor, new Wire.Command(actor, "buy", 0, 0, game.view(actor).shop()[0].id));
        check(game.pendingViews.isEmpty() && game.view(actor).slots()[Board.HOME] != null
                && game.view(observer).slots()[Board.HOME] == null, "bench purchase stays private");
        check(game.view(actor).units() == deployed, "bench purchase reuses deployed preview");
        Piece piece = game.view(actor).slots()[0];
        Catalog remote = Catalog.decode(game.catalog.encoded);
        Piece seen = new Piece(remote.forms.get(piece.form().id), piece.stars());
        game.command(actor, new Wire.Command(actor, "move", 0, 1, remote.dragTarget(1, seen)));
        game.command(actor, new Wire.Command(actor, "move", 0, 1, remote.dragTarget(2, new Piece(seen.form(), 2))));
        check(game.view(actor).slots()[0] == piece, "ignore a drag from another round or star level");
        game.command(actor, new Wire.Command(actor, "move", 0, 1, remote.dragTarget(2, seen)));
        check(game.view(actor).slots()[1] == piece, "client and server agree on the drag target");
        game.command(actor, new Wire.Command(actor, "move", 1, 2, ""));
        check(!game.tick() && game.pendingViews.cardinality() == 1 && game.pendingViews.get(rival)
                && game.view(observer).units().get(0).cell() == 2, "coalesce moves for the watcher before the next clock update");
        var visible = new Wire.Promotion(0, piece, 2);
        game.promotions.addAll(List.of(visible, new Wire.Promotion(0, piece, Board.HOME),
                new Wire.Promotion(0, piece, -1), new Wire.Promotion(0, piece, 1), new Wire.Promotion(7, piece, 2)));
        check(game.promotionsFor(rival).equals(List.of(visible)), "only show the watched board's current promotion");
        game.promotions.clear();
        game.pendingViews.clear();
        game.command(actor, new Wire.Command(actor, "level", 0, 0, ""));
        check(game.pendingViews.isEmpty(), "partial XP stays private");
        game.command(actor, new Wire.Command(actor, "level", 0, 0, ""));
        check(game.pendingViews.cardinality() == 6 && !game.pendingViews.get(0) && !game.pendingViews.get(rival)
                && game.view(actor).seats().get(0).level() == 4 && game.view(observer).seats().get(0).level() == 0,
                "level updates exclude spectators");
        game.pendingViews.clear();
        game.command(actor, new Wire.Command(actor, "ready", 0, 0, ""));
        check(game.pendingViews.cardinality() == 6 && !game.pendingViews.get(0) && !game.pendingViews.get(rival)
                && game.view(actor).seats().get(0).ready() && !game.view(observer).seats().get(0).ready(),
                "readiness updates exclude spectators");
        game.pendingViews.set(rival);
        game.takeOver(observer);
        check(!game.pendingViews.get(rival), "discard updates on disconnect");
    }

    public static void main(String[] args) throws IOException {
        check(language("en_us").keySet().equals(language("zh_cn").keySet()), "English and Chinese translation keys");
        defaults();
        formFields();
        origins();
        weightedShop();
        timingAndBurn();
        healingTargets();
        System.out.println("Pack origins, range, attack timing, shop weights, burn and healing target checks passed.");
        VillageMasterCheck.run();
        interest();
        System.out.println("Interest tiers, stacking, shop spending, round rewards and overrides passed.");
        lobbyReady();
        openingPairs();
        matchmaking();
        visibleBonds();
        spectators();
        commandUpdates();
        lethalRetaliation();
        deer();
        crowdedFront();
        summonsKeepFighting();
        Path path = Path.of(args[0]);
        Path lanternData = Path.of(args[1]);
        lantern(lanternData);
        CustomModelCheck.run(lanternData.getParent());
        PackDistributionCheck.run(lanternData.getParent());
        var builder = sample(path);
        Catalog pack = builder.build();
        shop(pack);
        battle(pack);
        editions(path, pack);
        builder.apply(new Identifier(MOD + "shape_shifters_combat/forms/spider.json"), "{\"health\":1}");
        rewards(builder.build());
        System.out.println("Matchmaking, room readiness, random pairs, master seat, settings and spectating passed.");
        System.out.println("Combat definitions, sample pack, battle, upgrade, validation, reload and wire checks passed.");
    }
}
