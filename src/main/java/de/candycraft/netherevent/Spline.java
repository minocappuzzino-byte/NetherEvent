package de.candycraft.netherevent;

import org.bukkit.util.Vector;

import java.util.List;

/** Catmull-Rom-Kamerapfade. */
final class Spline {
    private Spline() {}

    static Vector at(List<Vector> pts, double u) {
        int n = pts.size();
        if (n == 1) return pts.get(0).clone();
        double f = Ease.clamp(u) * (n - 1);
        int i = (int) Math.min(Math.floor(f), n - 2);
        double t = f - i, t2 = t * t, t3 = t2 * t;
        Vector p0 = pts.get(Math.max(i - 1, 0)), p1 = pts.get(i), p2 = pts.get(i + 1), p3 = pts.get(Math.min(i + 2, n - 1));
        return new Vector(
                cr(p0.getX(), p1.getX(), p2.getX(), p3.getX(), t, t2, t3),
                cr(p0.getY(), p1.getY(), p2.getY(), p3.getY(), t, t2, t3),
                cr(p0.getZ(), p1.getZ(), p2.getZ(), p3.getZ(), t, t2, t3));
    }

    private static double cr(double a, double b, double c, double d, double t, double t2, double t3) {
        return 0.5 * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t2 + (-a + 3 * b - 3 * c + d) * t3);
    }

    static Vector lerp(Vector a, Vector b, double t) {
        return new Vector(a.getX() + (b.getX() - a.getX()) * t, a.getY() + (b.getY() - a.getY()) * t,
                a.getZ() + (b.getZ() - a.getZ()) * t);
    }
}
