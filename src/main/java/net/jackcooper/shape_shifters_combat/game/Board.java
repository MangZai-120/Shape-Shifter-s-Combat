package net.jackcooper.shape_shifters_combat.game;

import java.util.Arrays;
import java.util.stream.IntStream;

public final class Board {
    // Four staggered home rows, a neutral row, and their 180 degree reflection.
    public static final int HOME = 18;
    public static final int SIZE = 41;
    public static final int SLOTS = HOME + 8;
    public static final int SHOP_SIZE = 5;
    public static final int MAX_LEVEL = 6;
    public static final int LIFE = 30;
    public static final int STEP_TICKS = 10;
    public static final float STEP_SECONDS = STEP_TICKS / 20f;
    public static final int FIGHT_SECONDS = 30;
    public static final int TAUNT_TICKS = 3 * 20;
    private static final int[][] SHOP_CHANCES = {
            {62, 32, 6, 0},
            {45, 36, 17, 2},
            {28, 36, 27, 9},
            {14, 28, 36, 22}
    };
    public static final int[][] NEIGHBORS = new int[SIZE][];

    static {
        for (int i = 0; i < SIZE; i++) {
            int cell = i;
            NEIGHBORS[i] = IntStream.range(0, SIZE).filter(j -> distance(cell, j) == 1).toArray();
        }
    }

    private Board() {}

    /** Percentage of a single shop slot rolling the given cost (1 to 4). */
    public static int shopChance(int level, int tier) {
        return SHOP_CHANCES[level - 3][tier - 1];
    }

    public static int shopTier(int level, int roll) {
        if (roll < 0 || roll >= 100) throw new IllegalArgumentException("Invalid shop roll: " + roll);
        int[] chances = SHOP_CHANCES[level - 3];
        for (int i = 0; i < chances.length; i++) {
            if (roll < chances[i]) return i + 1;
            roll -= chances[i];
        }
        throw new IllegalStateException("Incomplete shop chances for level " + level);
    }

    public static int mirror(int i) { return SIZE - 1 - i; }
    public static int row(int i) { return 2 * (i / 9) + (i % 9 >= 5 ? 1 : 0); }
    public static int x(int i) { return i % 9 < 5 ? i % 9 * 2 - 4 : (i % 9 - 5) * 2 - 3; }

    public static int distance(int a, int b) {
        int dr = Math.abs(row(a) - row(b));
        return Math.max(dr, (Math.abs(x(a) - x(b)) + dr) / 2);
    }

    // Hex centres are spaced two units horizontally and sqrt(3) vertically.
    public static int dot(int origin, int a, int b) {
        return (x(a) - x(origin)) * (x(b) - x(origin)) + 3 * (row(a) - row(origin)) * (row(b) - row(origin));
    }

    /** Two rows of hexes inside a 120-degree cone facing an adjacent melee target. */
    public static boolean inFan(int origin, int target, int cell) {
        if (distance(origin, cell) > 2) return false;
        int facing = dot(origin, target, cell);
        return facing > 0 && facing * facing >= dot(origin, cell, cell);
    }

    public static int[] line(int from, int target, int length) {
        int[] path = new int[length];
        int previous = from;
        int distance = distance(from, target);
        for (int i = 1; i <= length; i++) {
            int best = -1, error = Integer.MAX_VALUE;
            for (int cell : NEIGHBORS[previous]) {
                if (distance(from, cell) != i) continue;
                int dx = (x(cell) - x(from)) * distance - (x(target) - x(from)) * i;
                int dy = (row(cell) - row(from)) * distance - (row(target) - row(from)) * i;
                int score = dx * dx + 3 * dy * dy;
                // Pick the opposite tie direction after a 180-degree rotation of the board.
                if (score < error || score == error && (from < target ? cell < best : cell > best)) {
                    best = cell;
                    error = score;
                }
            }
            // A ray that has left the board must not bend back along its edge.
            if (best < 0 || i > distance && 3 * error > 4 * distance * distance) return Arrays.copyOf(path, i - 1);
            previous = path[i - 1] = best;
        }
        return path;
    }

    public static int xpNeeded(int level) { return level == MAX_LEVEL ? 0 : 4 * (level - 1); }
}
