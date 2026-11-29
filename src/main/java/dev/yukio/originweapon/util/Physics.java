package dev.yukio.originweapon.util;

/** Физика игрока для расчёта подбросов. */
public final class Physics {

    private Physics() {
    }

    /**
     * Начальная вертикальная скорость, чтобы подняться на height блоков.
     * Физика игрока за тик: y += v; v = (v - 0.08) * 0.98.
     */
    public static double velocityForHeight(double height) {
        if (height <= 0) {
            return 0;
        }
        double lo = 0;
        double hi = 20;
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            if (apex(mid) < height) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return hi;
    }

    private static double apex(double velocity) {
        double y = 0;
        double v = velocity;
        while (v > 0) {
            y += v;
            v = (v - 0.08) * 0.98;
        }
        return y;
    }
}
