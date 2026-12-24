package net.jackcooper.shape_shifters_combat.game;

import java.util.List;

/** Zero seconds means follow the pack that is active when the match begins. */
public record RoomSettings(int stepTicks, int battleSeconds, int planSeconds) {
    private static final List<Integer> SPEEDS = List.of(20, 10, 5);
    private static final List<Integer> BATTLES = List.of(0, 15, 20, 30, 45, 60, 90, 120);
    private static final List<Integer> PLANS = List.of(0, 10, 15, 20, 25, 30, 35, 45, 60, 90);
    public static final RoomSettings DEFAULT = new RoomSettings(Board.STEP_TICKS, 0, 0);

    public RoomSettings {
        if (!SPEEDS.contains(stepTicks) || !BATTLES.contains(battleSeconds) || !PLANS.contains(planSeconds))
            throw new IllegalArgumentException("Invalid room settings");
    }

    public RoomSettings change(int option, int direction) {
        if (direction != 1 && direction != -1) return this;
        return switch (option) {
            case 0 -> new RoomSettings(cycle(SPEEDS, stepTicks, direction), battleSeconds, planSeconds);
            case 1 -> new RoomSettings(stepTicks, cycle(BATTLES, battleSeconds, direction), planSeconds);
            case 2 -> new RoomSettings(stepTicks, battleSeconds, cycle(PLANS, planSeconds, direction));
            default -> this;
        };
    }

    private static int cycle(List<Integer> options, int value, int direction) {
        return options.get(Math.floorMod(options.indexOf(value) + direction, options.size()));
    }

    public int battleSeconds(MatchRules rules) {
        return battleSeconds == 0 ? rules.battleSeconds : battleSeconds;
    }

    public int planTicks(MatchRules rules, boolean first) {
        if (planSeconds > 0) return planSeconds * 20;
        return first ? rules.firstPlanTicks : rules.planTicks;
    }
}
