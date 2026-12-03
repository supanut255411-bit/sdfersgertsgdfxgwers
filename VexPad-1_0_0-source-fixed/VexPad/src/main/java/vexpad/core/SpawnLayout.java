package vexpad.core;

/**
 * Where slot i spawns relative to the pad origin. Spots form a near-square grid centred on the origin;
 * when a pad has more bots than spots, extra bots fan out in a golden-angle spiral around their spot
 * so nobody spawns inside another bot.
 */
public final class SpawnLayout {
    private static final double GOLDEN_ANGLE = 2.399963229728653;
    private static final double STACK_STEP = 0.75;

    private SpawnLayout() {
    }

    /** @return {dx, dz} in blocks */
    public static double[] offset(int spots, double spacing, int slotIndex) {
        int n = Math.max(1, spots);
        int spot = slotIndex % n;
        int stack = slotIndex / n;

        int cols = (int) Math.ceil(Math.sqrt(n));
        int rows = (int) Math.ceil(n / (double) cols);
        double gx = (spot % cols - (cols - 1) / 2.0) * spacing;
        double gz = (spot / cols - (rows - 1) / 2.0) * spacing;

        if (stack == 0) return new double[]{gx, gz};
        double angle = stack * GOLDEN_ANGLE;
        double radius = STACK_STEP * Math.sqrt(stack);
        return new double[]{gx + Math.cos(angle) * radius, gz + Math.sin(angle) * radius};
    }
}
