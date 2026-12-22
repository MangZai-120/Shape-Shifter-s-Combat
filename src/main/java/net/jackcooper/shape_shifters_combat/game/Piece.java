package net.jackcooper.shape_shifters_combat.game;

public record Piece(Form form, int stars) {
    public int hp() { return scale(form.hp); }
    public int power() { return scale(form.power); }
    public int value() { return form.price * (stars == 1 ? 1 : stars == 2 ? 3 : 9); }
    private int scale(int base) { return Math.round(base * (stars == 1 ? 1 : stars == 2 ? 1.72f : 2.95f)); }
}
