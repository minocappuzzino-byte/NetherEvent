package de.candycraft.netherevent;

import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Orientable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** Ein beliebiges Nether-Portal als Mittelpunkt des Events. Alles passt sich Groesse, Ort und Richtung an. */
final class PortalFrame {

    final World world;
    final double bx, by, bz;      // Mitte der Unterkante der Portalflaeche
    final double nx, nz;          // Blickrichtung (Vorderseite), horizontal, Einheitsvektor (achsenparallel)
    final int width, height;
    final double sc;              // Groessenfaktor (1.0 = Standardportal 2x3)

    PortalFrame(World world, double bx, double by, double bz, double nx, double nz, int width, int height) {
        this.world = world; this.bx = bx; this.by = by; this.bz = bz; this.nx = nx; this.nz = nz;
        this.width = width; this.height = height;
        this.sc = Math.max(0.8, Math.min(4.0, Math.max(width, height * 0.66) / 2.0));
    }

    /** Punkt in Portal-Koordinaten: a = rechts, b = oben, c = vor dem Portal. */
    Vector at(double a, double b, double c) {
        return new Vector(bx + nz * a + nx * c, by + b, bz - nx * a + nz * c);
    }

    Vector mid() { return at(0, height * 0.55, 0); }

    Location loc(Vector v) { return new Location(world, v.getX(), v.getY(), v.getZ()); }

    boolean axisX() { return Math.abs(nz) > 0.5; } // Portalflaeche liegt in X-Richtung

    static PortalFrame detect(Block start, Location viewer) {
        if (start == null || start.getType() != Material.NETHER_PORTAL) return null;
        Set<Block> seen = new HashSet<>();
        ArrayDeque<Block> q = new ArrayDeque<>();
        q.add(start); seen.add(start);
        int minX = start.getX(), maxX = minX, minY = start.getY(), maxY = minY, minZ = start.getZ(), maxZ = minZ;
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!q.isEmpty() && seen.size() < 800) {
            Block b = q.poll();
            minX = Math.min(minX, b.getX()); maxX = Math.max(maxX, b.getX());
            minY = Math.min(minY, b.getY()); maxY = Math.max(maxY, b.getY());
            minZ = Math.min(minZ, b.getZ()); maxZ = Math.max(maxZ, b.getZ());
            for (int[] d : dirs) {
                Block n = b.getRelative(d[0], d[1], d[2]);
                if (n.getType() == Material.NETHER_PORTAL && seen.add(n)) q.add(n);
            }
        }
        Axis axis = Axis.X;
        if (start.getBlockData() instanceof Orientable o) axis = o.getAxis();
        int w = axis == Axis.X ? maxX - minX + 1 : maxZ - minZ + 1;
        int h = maxY - minY + 1;
        double cx = (minX + maxX + 1) / 2.0, cz = (minZ + maxZ + 1) / 2.0;
        double nx = axis == Axis.X ? 0 : 1, nz = axis == Axis.X ? 1 : 0;
        World world = start.getWorld();
        int solidPos = 0, solidNeg = 0;
        for (int dist = 3; dist <= 14; dist++) {
            for (int dy = 1; dy <= 3; dy++) {
                if (!world.getBlockAt((int) Math.floor(cx + nx * dist), minY + dy, (int) Math.floor(cz + nz * dist)).isPassable()) solidPos++;
                if (!world.getBlockAt((int) Math.floor(cx - nx * dist), minY + dy, (int) Math.floor(cz - nz * dist)).isPassable()) solidNeg++;
            }
        }
        boolean flip = solidNeg < solidPos;
        if (solidNeg == solidPos && viewer != null) {
            flip = ((viewer.getX() - cx) * nx + (viewer.getZ() - cz) * nz) < 0;
        }
        if (flip) { nx = -nx; nz = -nz; }
        return new PortalFrame(world, cx, minY, cz, nx, nz, w, h);
    }

    void save(ConfigurationSection s) {
        s.set("world", world.getName());
        s.set("x", bx); s.set("y", by); s.set("z", bz);
        s.set("nx", nx); s.set("nz", nz);
        s.set("width", width); s.set("height", height);
    }

    static PortalFrame load(ConfigurationSection s, org.bukkit.Server server) {
        if (s == null) return null;
        World w = server.getWorld(s.getString("world", ""));
        if (w == null) return null;
        return new PortalFrame(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                s.getDouble("nx"), s.getDouble("nz"), s.getInt("width", 2), s.getInt("height", 3));
    }
}
