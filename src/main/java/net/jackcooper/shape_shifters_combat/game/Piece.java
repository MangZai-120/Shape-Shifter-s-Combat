package net.jackcooper.shape_shifters_combat.game;

public record Piece(Form form, int stars) {
    public int hp() { return form.rules.scale(form.hp, stars); }
    public int power() { return form.rules.scale(form.power, stars); }
    public int value() { return form.price * form.rules.copies(stars); }
}
