package de.candycraft.netherevent;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Plant im Nether einen Kameraflug ueber mehrere Orte und laedt die Chunks vorab. */
final class NetherPlanner {

    private NetherPlanner() {}

    static final class Plan {
        World world;
        final List<Vector> path = new ArrayList<>();   // durchgehender Kameraflug
        PortalFrame finalPortal;                       // Portal, das am Ende angeflogen wird
        final List<long[]> chunks = new ArrayList<>();
    }

    static World findNether() {
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == World.Environment.NETHER) return w;
        return null;
    }

    static void plan(NetherEvent plugin, PortalFrame f, Consumer<Plan> done) {
        World nether = findNether();
        if (nether == null) { done.accept(null); return; }
        Random rnd = new Random();
        double sx = f.world.getEnvironment() == World.Environment.NORMAL ? f.bx / 8.0 : f.bx;
        double sz = f.world.getEnvironment() == World.Environment.NORMAL ? f.bz / 8.0 : f.bz;
        double ang = rnd.nextDouble() * Math.PI * 2;
        List<double[]> pts = new ArrayList<>();       // x, z
        double x = sx, z = sz;
        pts.add(new double[]{x, z});
        for (int leg = 0; leg < 3; leg++) {
            ang += (rnd.nextBoolean() ? 1 : -1) * (0.6 + rnd.nextDouble() * 0.5);
            for (int i = 0; i < 9; i++) {
                ang += (rnd.nextDouble() - 0.5) * 0.25;
                x += Math.cos(ang) * 15; z += Math.sin(ang) * 15;
                pts.add(new double[]{x, z});
            }
        }
        // Richtung des letzten Abschnitts -> achsenparallel
        double dx = x - pts.get(pts.size() - 4)[0], dz = z - pts.get(pts.size() - 4)[1];
        double ax, az;
        if (Math.abs(dx) > Math.abs(dz)) { ax = Math.signum(dx); az = 0; } else { ax = 0; az = Math.signum(dz); }
        double fpx = x + ax * 60, fpz = z + az * 60;

        Set<Long> seen = new HashSet<>();
        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        Plan plan = new Plan();
        plan.world = nether;
        for (double[] p : pts) addChunks(plugin, nether, (int) Math.floor(p[0]), (int) Math.floor(p[1]), 2, seen, futures, plan);
        addChunks(plugin, nether, (int) Math.floor(fpx), (int) Math.floor(fpz), 3, seen, futures, plan);

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).whenComplete((v, ex) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    double prevY = 72;
                    for (double[] p : pts) {
                        int y = safeY(nether, (int) Math.floor(p[0]), (int) Math.floor(p[1]), prevY);
                        y = (int) Math.max(prevY - 9, Math.min(prevY + 9, y));
                        prevY = y;
                        plan.path.add(new Vector(p[0], y, p[1]));
                    }
                    int gx = (int) Math.floor(fpx), gz = (int) Math.floor(fpz);
                    int gy = groundY(nether, gx, gz, (int) prevY);
                    plan.finalPortal = new PortalFrame(nether, fpx, gy, fpz, -ax, -az, 4, 6);
                    done.accept(plan);
                }));
    }

    private static void addChunks(NetherEvent plugin, World w, int bx, int bz, int r, Set<Long> seen, List<CompletableFuture<Chunk>> out, Plan plan) {
        int cx = bx >> 4, cz = bz >> 4;
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                long key = ((long) (cx + dx) << 32) ^ ((cz + dz) & 0xffffffffL);
                if (!seen.add(key)) continue;
                w.addPluginChunkTicket(cx + dx, cz + dz, plugin);
                plan.chunks.add(new long[]{cx + dx, cz + dz});
                out.add(w.getChunkAtAsync(cx + dx, cz + dz));
            }
    }

    private static boolean clear(World w, int x, int y, int z) {
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dy = -1; dy <= 2; dy++) {
                    Block b = w.getBlockAt(x + dx, y + dy, z + dz);
                    if (!b.getType().isAir()) return false;
                }
        return true;
    }

    private static int safeY(World w, int x, int z, double pref) {
        int best = -1; double bd = 1e9;
        for (int y = 104; y >= 40; y--) {
            if (clear(w, x, y, z)) {
                double d = Math.abs(y - pref);
                if (d < bd) { bd = d; best = y; }
            }
        }
        return best < 0 ? (int) pref : best;
    }

    private static int groundY(World w, int x, int z, int pref) {
        for (int y = Math.min(110, pref + 25); y > 34; y--) {
            Block b = w.getBlockAt(x, y, z);
            if (b.getType().isSolid() && b.getType() != Material.BEDROCK
                    && w.getBlockAt(x, y + 1, z).getType().isAir() && w.getBlockAt(x, y + 2, z).getType().isAir()) {
                return y + 1;
            }
        }
        return Math.max(40, pref - 12);
    }

    static void release(NetherEvent plugin, Plan plan) {
        if (plan == null) return;
        for (long[] c : plan.chunks) plan.world.removePluginChunkTicket((int) c[0], (int) c[1], plugin);
    }
}
