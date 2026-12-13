package de.candycraft.netherevent;

import java.util.function.DoubleUnaryOperator;

/** Easing-Kurven: nichts im Film bewegt sich linear. */
final class Ease {
    private Ease() {}

    static double clamp(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    static final DoubleUnaryOperator LINEAR = u -> clamp(u);
    static final DoubleUnaryOperator SMOOTH = u -> { u = clamp(u); return u * u * (3 - 2 * u); };
    static final DoubleUnaryOperator SMOOTHER = u -> { u = clamp(u); return u * u * u * (u * (u * 6 - 15) + 10); };
    static final DoubleUnaryOperator IN_SINE = u -> 1 - Math.cos(clamp(u) * Math.PI / 2);
    static final DoubleUnaryOperator OUT_SINE = u -> Math.sin(clamp(u) * Math.PI / 2);
    static final DoubleUnaryOperator IN_OUT_SINE = u -> -(Math.cos(Math.PI * clamp(u)) - 1) / 2;
    static final DoubleUnaryOperator IN_CUBIC = u -> { u = clamp(u); return u * u * u; };
    static final DoubleUnaryOperator OUT_CUBIC = u -> { u = clamp(u); return 1 - Math.pow(1 - u, 3); };
    static final DoubleUnaryOperator IN_OUT_CUBIC = u -> {
        u = clamp(u);
        return u < 0.5 ? 4 * u * u * u : 1 - Math.pow(-2 * u + 2, 3) / 2;
    };
    static final DoubleUnaryOperator IN_QUAD = u -> { u = clamp(u); return u * u; };
    static final DoubleUnaryOperator OUT_EXPO = u -> { u = clamp(u); return u >= 1 ? 1 : 1 - Math.pow(2, -10 * u); };
}
