    package de.candycraft.netherevent;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;

/** Die Regie: Timeline, Kamera, Untertitel, Overlays, Effekte und Ton des Nether-Events. */
final class Director {

    record Seg(int start, int end, Function<Double, Pose> shot, DoubleUnaryOperator ease) {}
    record Cue(int tick, Runnable run) {}
    record Sub(int start, int end, String text) {}
    record Saved(GameMode gm, Location loc, boolean allowFlight, boolean flying) {}

    static int S(double s) { return (int) Math.round(s * 20); }

    private static final Key SUB_FONT = Key.key("nether", "subtitle");
    private static final Key CD_FONT = Key.key("nether", "countdown");
    private static final Key RUNE_FONT = Key.key("nether", "runes");
    private static final Key TITLE_FONT = Key.key("nether", "title");
    private static final int END = S(139);

    private final NetherEvent plugin;
    private final PortalFrame f;
    private final List<Player> viewers = new ArrayList<>();
    private final Map<UUID, Saved> saved = new HashMap<>();
    private final List<Seg> segs = new ArrayList<>();
    private final List<Cue> cues = new ArrayList<>();
    private final List<Sub> subs = new ArrayList<>();
    private final Random rnd = new Random();

    private BukkitTask task;
    private int t = 0, cueIdx = 0;
    private ArmorStand cam;
    private World camWorld;
    private Pose last;
    private double lift = 0, impulse = 0;
    private boolean switching, silence, unstable, finished, started;
    private int chromaUntil = -1, flareUntil = -1, lastSubShown = -1;
    private NetherPlanner.Plan plan;
    private double baseTime;

    // Effekte
    private TextDisplay countdown;
    private final List<TextDisplay> runes = new ArrayList<>();
    private final List<BlockDisplay> rocks = new ArrayList<>();
    private final List<double[]> rockState = new ArrayList<>();
    private final List<BlockDisplay> netherDisplays = new ArrayList<>();
    private final List<List<Vector>> cracks = new ArrayList<>();
    private int runeLevel = 0;
    private int crackStart = -1, waveStart = -1;
    private boolean pulling;

    Director(NetherEvent plugin, PortalFrame f) {
        this.plugin = plugin;
        this.f = f;
        buildShots();
        buildSubtitles();
        buildCues();
        cues.sort(Comparator.comparingInt(Cue::tick));
    }

    // ================================================================== Start / Ende

    void start() {
        plugin.setRunning(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.getConfig().getString("viewers", "all").equalsIgnoreCase("world") && p.getWorld() != f.world) continue;
            viewers.add(p);
        }
        if (viewers.isEmpty()) { plugin.setRunning(null); return; }
        camWorld = f.world;
        baseTime = f.world.getTime();
        Pose p0 = segs.get(0).shot().apply(0.0);
        Location cl = toLoc(p0.pos(), p0.look());
        spawnCamera(cl);
        NetherPlanner.plan(plugin, f, pl -> plan = pl);
        List<CompletableFuture<Boolean>> tps = new ArrayList<>();
        for (Player p : viewers) {
            saved.put(p.getUniqueId(), new Saved(p.getGameMode(), p.getLocation(), p.getAllowFlight(), p.isFlying()));
            tps.add(p.teleportAsync(cl));
        }
        CompletableFuture.allOf(tps.toArray(new CompletableFuture[0])).whenComplete((v, ex) ->
                Bukkit.getScheduler().runTask(plugin, this::begin));
        last = p0;
    }

    private void begin() {
        if (finished) return;
        for (Player p : viewers) {
            p.setGameMode(GameMode.SPECTATOR);
            p.setSpectatorTarget(cam);
        }
        started = true;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
    }

    void addViewer(Player p) {
        if (finished || !started || viewers.contains(p)) return;
        viewers.add(p);
        saved.put(p.getUniqueId(), new Saved(p.getGameMode(), p.getLocation(), p.getAllowFlight(), p.isFlying()));
        p.teleportAsync(cam.getLocation()).thenAccept(ok -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || finished) return;
            p.setGameMode(GameMode.SPECTATOR);
            p.setSpectatorTarget(cam);
        }));
    }

    void removeViewer(Player p) {
        if (!viewers.remove(p)) return;
        restore(p, false);
    }

    void abort(boolean async) { shutdown(false, async); }

    private void finish() { shutdown(true, true); }

    private void shutdown(boolean announce, boolean async) {
        if (finished) return;
        finished = true;
        if (task != null) task.cancel();
        for (Player p : new ArrayList<>(viewers)) restore(p, async);
        viewers.clear();
        cleanupEntities();
        NetherPlanner.release(plugin, plan);
        plugin.setRunning(null);
        if (announce) {
            plugin.setOpen(true);
            Bukkit.broadcast(Component.text("Der Nether ist jetzt geöffnet.", NamedTextColor.DARK_PURPLE));
        }
    }

    private void restore(Player p, boolean async) {
        Saved s = saved.remove(p.getUniqueId());
        if (!p.isOnline()) return;
        p.setSpectatorTarget(null);
        p.stopSound(SoundStop.all());
        p.clearTitle();
        p.sendActionBar(Component.empty());
        p.removePotionEffect(PotionEffectType.NAUSEA);
        p.removePotionEffect(PotionEffectType.DARKNESS);
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        p.resetPlayerTime();
        p.resetPlayerWeather();
        if (s != null) {
            p.setGameMode(s.gm());
            if (async) p.teleportAsync(s.loc()); else p.teleport(s.loc());
            p.setAllowFlight(s.allowFlight());
            p.setFlying(s.flying() && s.allowFlight());
        } else {
            p.setGameMode(GameMode.SURVIVAL);
        }
    }

    private void cleanupEntities() {
        if (cam != null && cam.isValid()) cam.remove();
        if (countdown != null) countdown.remove();
        runes.forEach(Entity::remove);
        rocks.forEach(Entity::remove);
        netherDisplays.forEach(Entity::remove);
        runes.clear(); rocks.clear(); netherDisplays.clear();
    }

    private void spawnCamera(Location loc) {
        cam = loc.getWorld().spawn(loc, ArmorStand.class, a -> {
            a.setInvisible(true);
            a.setGravity(false);
            a.setMarker(true);
            a.setSilent(true);
            a.setInvulnerable(true);
            a.setPersistent(false);
            a.setBasePlate(false);
            a.addScoreboardTag("netherevent_cam");
        });
    }

    private void switchWorld(World w, Location at) {
        switching = true;
        Entity old = cam;
        camWorld = w;
        spawnCamera(at);
        List<CompletableFuture<Boolean>> tps = new ArrayList<>();
        for (Player p : viewers) {
            p.setSpectatorTarget(null);
            tps.add(p.teleportAsync(at));
        }
        CompletableFuture.allOf(tps.toArray(new CompletableFuture[0])).whenComplete((v, ex) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    for (Player p : viewers) if (p.isOnline()) p.setSpectatorTarget(cam);
                    if (old != null) old.remove();
                    switching = false;
                }));
    }

    private void jumpTo(int newT) {
        t = newT;
        while (cueIdx < cues.size() && cues.get(cueIdx).tick() < t) cueIdx++;
    }

    // ================================================================== Hauptschleife

    private void run() {
        try {
            tick();
        } catch (Exception ex) {
            plugin.getLogger().warning("Fehler im Event: " + ex);
            ex.printStackTrace();
            shutdown(false, true);
        }
    }

    private void tick() {
        t++;
        while (cueIdx < cues.size() && cues.get(cueIdx).tick() <= t) cues.get(cueIdx++).run().run();
        viewers.removeIf(p -> !p.isOnline());
        updateCamera();
        updateSubtitles();
        updateOverlay();
        updateFx();
        if (t >= END) finish();
    }

    // ================================================================== Kamera

    private Location toLoc(Vector pos, Vector look) {
        double dx = look.getX() - pos.getX(), dy = look.getY() - pos.getY(), dz = look.getZ() - pos.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        return new Location(camWorld, pos.getX(), pos.getY(), pos.getZ(), yaw, pitch);
    }

    private void updateCamera() {
        if (switching || cam == null || !cam.isValid()) return;
        Seg s = null;
        for (Seg g : segs) if (t >= g.start() && t < g.end()) { s = g; break; }
        Pose p;
        if (s != null) {
            double u = (t - s.start()) / (double) (s.end() - s.start());
            p = s.shot().apply(s.ease().applyAsDouble(u));
            last = p;
        } else if (last != null) {
            p = new Pose(last.pos(), last.look(), 0.0);
        } else {
            return;
        }
        double sh = p.shake() + 0.12;
        double n1 = Math.sin(t * 0.91 + 1.3) + 0.6 * Math.sin(t * 1.73 + 0.4) + 0.4 * Math.sin(t * 3.31);
        double n2 = Math.sin(t * 1.07 + 2.1) + 0.6 * Math.sin(t * 1.91 + 1.1) + 0.4 * Math.sin(t * 2.87);
        double n3 = Math.sin(t * 0.83 + 0.2) + 0.6 * Math.sin(t * 2.11 + 3.1);
        double n4 = Math.sin(t * 1.13 + 0.7) + 0.5 * Math.sin(t * 2.5);
        double n5 = Math.sin(t * 0.97 + 1.9) + 0.5 * Math.sin(t * 2.3);
        double amp = 0.05 * sh + impulse * 0.18;
        Vector pos = p.pos().clone().add(new Vector(n1 * amp, n2 * amp * 0.7, n3 * amp));
        // nie in Bloecken filmen
        int fx = pos.getBlockX(), fy = (int) Math.floor(pos.getY()), fz = pos.getBlockZ();
        int yy = fy, guard = 0;
        while (guard < 12 && !camWorld.getBlockAt(fx, yy, fz).isPassable()) { yy++; guard++; }
        double target = guard > 0 ? (yy - fy) + 1.0 : 0.0;
        lift += (target - lift) * 0.2;
        pos.setY(pos.getY() + lift);
        Location l = toLoc(pos, p.look());
        l.setYaw(l.getYaw() + (float) (n4 * (0.25 * sh + impulse * 1.5)));
        l.setPitch(l.getPitch() + (float) (n5 * (0.2 * sh + impulse * 1.2)));
        cam.teleport(l);
        impulse *= 0.93;
        for (Player v : viewers) {
            if (v.getSpectatorTarget() != cam && v.getWorld() == camWorld) v.setSpectatorTarget(cam);
        }
    }

    private static Vector lerp(Vector a, Vector b, double t) { return Spline.lerp(a, b, t); }

    private void buildShots() {
        final double sc = f.sc, D = 15 * sc, H = f.height;
        // A: Drohnenflug von oben heran (0:00 - 0:12)
        Vector a0 = f.at(-0.35 * D, 0.78 * D, 1.9 * D), a1 = f.at(0.18 * D, 0.36 * D, 1.36 * D);
        segs.add(new Seg(0, S(12), u -> new Pose(lerp(a0, a1, u), f.at(0, H * 0.6, 0), 0.0), Ease.IN_OUT_SINE));
        // B: Orbit um das Portal (0:12 - 0:35)
        segs.add(new Seg(S(12), S(35), u -> {
            double th = 0.1316 + (1.25 - 0.1316) * u;
            double r = D * (1.3718 + (1.0 - 1.3718) * u);
            double b = D * (0.36 + (0.30 - 0.36) * u) + 0.02 * D * Math.sin(u * 6.0);
            return new Pose(f.at(r * Math.sin(th), b, r * Math.cos(th)), f.at(0, H * 0.55, 0), 0.05);
        }, Ease.SMOOTH));
        // C: extremer Low Angle, das Portal beherrscht den Himmel (0:35 - 0:50)
        List<Vector> cp = List.of(f.at(0.949 * D, 0.30 * D, 0.3153 * D), f.at(0.62 * D, 0.14 * D, 0.50 * D), f.at(0.30 * D, 0.10 * D + 0.45, 0.62 * D));
        segs.add(new Seg(S(35), S(50), u -> new Pose(Spline.at(cp, u), f.at(0, H * (0.55 + 1.35 * u), 0), 0.12), Ease.IN_OUT_SINE));
        // D: Instabilitaet, unruhiger Handheld-Orbit (0:50 - 0:56)
        Vector d0 = f.at(0.30 * D, 0.10 * D + 0.45, 0.62 * D), d1 = f.at(-0.42 * D, 0.22 * D, 0.95 * D);
        segs.add(new Seg(S(50), S(56), u -> {
            Vector p = lerp(d0, d1, u);
            p.add(f.at(0.05 * D * Math.sin(u * 12), 0, 0).subtract(f.at(0, 0, 0)));
            return new Pose(p, f.at(0, H * 0.7, 0), 0.85);
        }, Ease.SMOOTH));
        // Stille: fast Standbild (0:56 - 1:00)
        segs.add(new Seg(S(56), S(60), u -> new Pose(lerp(d1, f.at(-0.40 * D, 0.21 * D, 0.92 * D), u), f.at(0, H * 0.7, 0), 0.0), Ease.IN_OUT_SINE));
        // E: Das Portal zieht die Kamera hinein (1:00 - 1:08)
        List<Vector> ep = List.of(f.at(-0.40 * D, 0.21 * D, 0.92 * D), f.at(0.12 * D, H * 0.7, 0.50 * D),
                f.at(0.03 * D, H * 0.6, 0.20 * D), f.at(0, H * 0.55, 0.02 * D), f.at(0, H * 0.55, -0.20 * D), f.at(0, H * 0.55, -0.95 * D));
        Vector far = f.at(0, H * 0.55, -2.5 * D);
        segs.add(new Seg(S(60), S(68), u -> {
            Vector pos = Spline.at(ep, u);
            Vector look = lerp(f.mid(), far, Ease.SMOOTH.applyAsDouble((u - 0.5) / 0.4));
            return new Pose(pos, look, 0.3 + u * 1.0);
        }, Ease.IN_CUBIC));
    }

    private void enterNether() {
        if (plan == null || plan.world == null || plan.path.size() < 4 || plan.finalPortal == null) { jumpTo(S(125)); return; }
        List<Vector> path = plan.path;
        Vector p0 = path.get(0);
        // durchgehender Flug ueber mehrere Orte (1:10 - 1:50)
        segs.add(new Seg(S(70), S(110), u -> {
            Vector pos = Spline.at(path, u);
            Vector ahead = Spline.at(path, Math.min(1.0, u + 0.06));
            Vector fw = ahead.clone().subtract(pos);
            Vector lat = new Vector(-fw.getZ(), 0, fw.getX());
            if (lat.lengthSquared() > 1e-6) lat.normalize();
            Vector look = ahead.clone().add(lat.multiply(Math.sin(u * 7.0) * 5.0)).add(new Vector(0, -2.5 + Math.sin(u * 9.0) * 1.5, 0));
            return new Pose(pos, look, 0.22);
        }, Ease.IN_OUT_SINE));
        PortalFrame fp = plan.finalPortal;
        double Dn = 15 * fp.sc;
        List<Vector> fpts = List.of(path.get(path.size() - 1), fp.at(-0.10 * Dn, 0.25 * Dn, 1.10 * Dn), fp.at(0.12 * Dn, 0.10 * Dn + 1.0, 0.42 * Dn));
        segs.add(new Seg(S(110), S(120), u -> {
            Vector pos = Spline.at(fpts, u);
            Vector ahead = Spline.at(fpts, Math.min(1.0, u + 0.1));
            return new Pose(pos, lerp(ahead, fp.mid(), Ease.SMOOTH.applyAsDouble(u)), 0.15);
        }, Ease.IN_OUT_SINE));
        // Blick zurueck (2:00 - 2:05)
        Vector end = fpts.get(2);
        double yaw0 = Math.atan2(fp.mid().getX() - end.getX(), fp.mid().getZ() - end.getZ());
        double pitch0 = Math.atan2(fp.mid().getY() - end.getY(), Math.hypot(fp.mid().getX() - end.getX(), fp.mid().getZ() - end.getZ()));
        segs.add(new Seg(S(120), S(125), u -> {
            double yaw = yaw0 + Math.PI * u;
            double pitch = pitch0 + (0.06 - pitch0) * u;
            Vector dir = new Vector(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            Vector pos = end.clone().add(dir.clone().multiply(-0.4 * u));
            return new Pose(pos, pos.clone().add(dir.multiply(20)), 0.10);
        }, Ease.IN_OUT_CUBIC));
        spawnFinalPortal(fp);
        switchWorld(plan.world, new Location(plan.world, p0.getX(), p0.getY(), p0.getZ()));
    }

    // ================================================================== Untertitel

    private void buildSubtitles() {
        subs.add(new Sub(S(15), S(19.5), "You forgot..."));
        subs.add(new Sub(S(25), S(29.5), "Why this place..."));
        subs.add(new Sub(S(30), S(35), "...was sealed."));
        subs.add(new Sub(S(40), S(44), "You believed..."));
        subs.add(new Sub(S(48), S(53), "...that I was imprisoned."));
        subs.add(new Sub(S(54), S(56), "I was waiting."));
        subs.add(new Sub(S(59), S(60), "You cannot stop..."));
        subs.add(new Sub(S(60), S(65.5), "...what has already begun."));
        subs.add(new Sub(S(125), S(129), "See you in the End."));
    }

    private void updateSubtitles() {
        for (Sub s : subs) {
            if (t >= s.start() && t <= s.end()) {
                double a = Math.min(Ease.clamp((t - s.start()) / 8.0), Ease.clamp((s.end() - t) / 10.0));
                int v = (int) Math.round(a * 255);
                lastSubShown = t;
                if (v < 6) return;
                Component c = Component.text(s.text()).font(SUB_FONT).color(TextColor.color(v, v, v));
                for (Player p : viewers) p.sendActionBar(c);
                return;
            }
        }
        if (lastSubShown == t - 1) for (Player p : viewers) p.sendActionBar(Component.empty());
    }

    // ================================================================== Overlays

    private double whiteAmount() {
        if (t >= S(65) && t < S(68)) return Ease.IN_QUAD.applyAsDouble((t - S(65)) / (double) S(3));
        if (t >= S(68) && t < S(70)) return 1.0;
        if (t >= S(70) && t < S(72.5)) return 1.0 - Ease.SMOOTH.applyAsDouble((t - S(70)) / (double) S(2.5));
        return 0.0;
    }

    private double blackAmount() {
        if (t < S(2)) return 1.0 - t / (double) S(2);
        if (t >= S(125)) return Ease.SMOOTH.applyAsDouble((t - S(125)) / (double) S(2));
        return 0.0;
    }

    private static int level(double a) { return a < 0.05 ? -1 : (int) Math.min(7, Math.round(a * 7)); }

    private void updateOverlay() {
        if (t >= S(129)) return;
        boolean chroma = t < chromaUntil || (unstable && !silence && rnd.nextInt(9) == 0);
        boolean flare = t < flareUntil;
        boolean bloom = (t >= S(12) && t < S(56)) || (t >= S(72) && t < S(125));
        boolean rays = (t >= S(35) && t < S(56)) || (t >= S(62) && t < S(70));
        Component c = Overlay.build(true, t, chroma, flare, bloom, rays, level(whiteAmount()), level(blackAmount()));
        Title title = Title.title(c, Component.empty(), Title.Times.times(Duration.ZERO, Duration.ofMillis(250), Duration.ZERO));
        for (Player p : viewers) p.showTitle(title);
    }

    // ================================================================== Ton

    private void play(String event, float vol, Sound.Source src) {
        Sound s = Sound.sound(Key.key("nether", event), src, vol, 1f);
        for (Player p : viewers) p.playSound(s);
    }

    private void stopAll() { for (Player p : viewers) p.stopSound(SoundStop.all()); }

    // ================================================================== Timeline

    private void buildCues() {
        // 0:00 Alles friert ein, Musik stoppt, Wind kommt langsam auf
        cue(0, () -> { stopAll(); play("event.wind", 0.35f, Sound.Source.AMBIENT); });
        cue(S(29), () -> { if (!silence && t < S(56)) play("event.wind", 0.45f, Sound.Source.AMBIENT); });
        // 0:03 Himmel wird dunkler, Partikel, Score beginnt
        cue(S(3), () -> play("event.score_build", 0.9f, Sound.Source.MUSIC));
        // 0:06 Pulse
        cue(S(6), () -> { play("event.impact", 0.7f, Sound.Source.MASTER); pulse(1.0); impulse = Math.max(impulse, 0.6); });
        // 0:10 Hologramm-Countdown
        cue(S(10), this::spawnCountdown);
        cue(S(10), this::spawnRunes);
        cue(S(12), () -> flareUntil = S(14.5));
        cue(S(15), () -> voice(1));
        cue(S(20), () -> { runeLevel = 1; flareUntil = S(22); sparks(); });
        cue(S(25), () -> voice(2));
        cue(S(30), () -> { voice(3); crackStart = t; makeCracks(); runeLevel = 2; });
        cue(S(35), () -> { spawnRocks(); play("event.wind", 0.6f, Sound.Source.AMBIENT); });
        cue(S(40), () -> voice(4));
        cue(S(44), () -> { waveStart = t; chromaUntil = S(45); impulse = 1.4; flareUntil = S(46);
            for (Player p : viewers) p.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 50, 0, false, false, false)); });
        cue(S(48), () -> voice(5));
        cue(S(50), () -> { unstable = true; runeLevel = 3; });
        cue(S(54), () -> voice(6));
        // 0:56 Stille
        cue(S(56), () -> { silence = true; unstable = false; stopAll(); for (Player p : viewers) p.setPlayerTime(14000, false); });
        cue(S(57), () -> play("event.heartbeat", 0.45f, Sound.Source.MASTER));
        cue(S(58), () -> play("event.heartbeat", 0.9f, Sound.Source.MASTER));
        cue(S(59), () -> voice(7));
        // 1:00 Das Portal zieht die Kamera hinein
        cue(S(60), () -> { voice(8); play("event.pull", 1.0f, Sound.Source.MASTER); pulling = true; removeCountdown(); });
        cue(S(68.6), () -> { stopAll(); pulling = false; });
        // 1:10 Nether
        cue(S(70), () -> { enterNether(); play("event.nether", 0.95f, Sound.Source.MUSIC); removeOverworldFx(); });
        // 2:05 Schwarz, letzter Schlag, Text
        cue(S(124.5), () -> {
            PotionEffect blind = new PotionEffect(PotionEffectType.BLINDNESS, 400, 0, false, false, false);
            for (Player p : viewers) p.addPotionEffect(blind);
            if (cam != null && cam.isValid()) cam.addPotionEffect(blind);
        });
        cue(S(125), () -> voice(9));
        cue(S(126), () -> { stopAll(); play("event.final", 1.0f, Sound.Source.MASTER); });
        cue(S(129), this::showFinalTitle);
    }

    private void cue(int tick, Runnable r) { cues.add(new Cue(tick, r)); }

    private void voice(int i) { play("voice." + i, 1.0f, Sound.Source.VOICE); }

    private void showFinalTitle() {
        String txt = "SEE YOU IN THE END.";
        Component main = Component.empty();
        for (int i = 0; i < txt.length(); i++) {
            double k = i / (double) (txt.length() - 1);
            int r = (int) Math.round(255 * (1 - k) + 175 * k), g = (int) Math.round(242 * (1 - k) + 95 * k);
            main = main.append(Component.text(String.valueOf(txt.charAt(i))).font(TITLE_FONT).color(TextColor.color(r, g, 255)));
        }
        Title title = Title.title(main,
                Component.text("The beginning has only just begun.").font(SUB_FONT).color(TextColor.color(220, 215, 235)),
                Title.Times.times(Duration.ofMillis(2000), Duration.ofMillis(7000), Duration.ofMillis(1500)));
        for (Player p : viewers) p.showTitle(title);
    }

    // ================================================================== Effekte

    private Location at(double a, double b, double c) { return f.loc(f.at(a, b, c)); }

    private void spawnCountdown() {
        double cs = plugin.getConfig().getDouble("countdown-scale", 5.0) * f.sc;
        countdown = f.world.spawn(at(0, f.height + 2.6 * f.sc, 0.3), TextDisplay.class, e -> {
            e.text(Component.text("01:00").font(CD_FONT).color(NamedTextColor.WHITE));
            e.setBillboard(Display.Billboard.CENTER);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(false);
            e.setSeeThrough(true);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(8f);
            e.setLineWidth(400);
            e.setPersistent(false);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f((float) cs, (float) cs, (float) cs), new AxisAngle4f()));
        });
    }

    private void removeCountdown() {
        if (countdown != null) { countdown.remove(); countdown = null; }
    }

    private void updateCountdown() {
        if (countdown == null || !countdown.isValid()) return;
        double prog = Ease.clamp((t - S(10)) / (double) (S(60) - S(10)));
        int remaining = (int) Math.ceil(60 * (1.0 - prog));
        int fade = (int) Math.round(Ease.clamp((t - S(10)) / 20.0) * 255);
        countdown.text(Component.text(String.format("%02d:%02d", remaining / 60, remaining % 60)).font(CD_FONT).color(NamedTextColor.WHITE));
        countdown.setTextOpacity((byte) Math.max(26, fade));
        double bob = Math.sin(t * 0.06) * 0.25 * f.sc;
        Location l = at(0, f.height + 2.6 * f.sc, 0.3);
        l.add(0, bob, 0);
        countdown.teleport(l);
    }

    private void spawnRunes() {
        int n = 8;
        double r = 4.0 * f.sc;
        for (int i = 0; i < n; i++) {
            double ang = i * 2 * Math.PI / n;
            Location l = new Location(f.world, f.bx + Math.cos(ang) * r, f.by + 0.03, f.bz + Math.sin(ang) * r);
            final int idx = i;
            TextDisplay e = f.world.spawn(l, TextDisplay.class, d -> {
                d.text(Component.text(String.valueOf((char) (0xE100 + idx))).font(RUNE_FONT).color(NamedTextColor.WHITE));
                d.setBillboard(Display.Billboard.FIXED);
                d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                d.setShadowed(false);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setViewRange(6f);
                d.setPersistent(false);
                Quaternionf q = new Quaternionf().rotateY((float) (-ang + Math.PI / 2)).rotateX((float) (-Math.PI / 2));
                float sc = (float) (3.2 * f.sc);
                d.setTransformation(new Transformation(new Vector3f(), q, new Vector3f(sc, sc, sc), new Quaternionf()));
                d.setTextOpacity((byte) 26);
            });
            runes.add(e);
        }
    }

    private void spawnRocks() {
        Material[] mats = {Material.BLACKSTONE, Material.OBSIDIAN, Material.CRYING_OBSIDIAN, Material.BASALT, Material.DEEPSLATE};
        for (int i = 0; i < 26; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2, r = (3.5 + rnd.nextDouble() * 9) * f.sc;
            Location l = new Location(f.world, f.bx + Math.cos(ang) * r, f.by + rnd.nextDouble() * 2, f.bz + Math.sin(ang) * r);
            float s = (float) (0.5 + rnd.nextDouble() * 1.3);
            BlockDisplay d = f.world.spawn(l, BlockDisplay.class, e -> {
                e.setBlock(mats[rnd.nextInt(mats.length)].createBlockData());
                e.setBrightness(new Display.Brightness(10, 10));
                e.setViewRange(8f);
                e.setPersistent(false);
                e.setTransformation(new Transformation(new Vector3f(-s / 2, 0, -s / 2), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
            });
            rocks.add(d);
            rockState.add(new double[]{0, rnd.nextDouble() * 6, s});
        }
    }

    private void updateRocks() {
        if (rocks.isEmpty() || t % 40 != 0) return;
        for (int i = 0; i < rocks.size(); i++) {
            BlockDisplay d = rocks.get(i);
            if (!d.isValid()) continue;
            double[] st = rockState.get(i);
            st[0] += 0.5 + rnd.nextDouble() * 1.4;
            float s = (float) st[2];
            Quaternionf q = new Quaternionf().rotateXYZ((float) (rnd.nextDouble() * 0.9), (float) (rnd.nextDouble() * 1.6), (float) (rnd.nextDouble() * 0.9));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(40);
            d.setTransformation(new Transformation(new Vector3f(-s / 2, (float) st[0], -s / 2), q, new Vector3f(s, s, s), new Quaternionf()));
        }
    }

    private void removeOverworldFx() {
        removeCountdown();
        runes.forEach(Entity::remove); runes.clear();
        rocks.forEach(Entity::remove); rocks.clear(); rockState.clear();
        for (Player p : viewers) { p.resetPlayerTime(); }
    }

    private void makeCracks() {
        cracks.clear();
        for (int k = 0; k < 8; k++) {
            List<Vector> line = new ArrayList<>();
            double ang = k * Math.PI / 4 + rnd.nextDouble() * 0.5;
            double x = f.bx, z = f.bz;
            int steps = (int) (24 * f.sc);
            for (int i = 0; i < steps; i++) {
                ang += (rnd.nextDouble() - 0.5) * 0.55;
                x += Math.cos(ang) * 1.1; z += Math.sin(ang) * 1.1;
                double y = f.world.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z)) + 1.05;
                line.add(new Vector(x, y, z));
            }
            cracks.add(line);
        }
    }

    private static final Particle.DustOptions PURPLE = new Particle.DustOptions(Color.fromRGB(170, 70, 255), 1.7f);
    private static final Particle.DustOptions LILAC = new Particle.DustOptions(Color.fromRGB(230, 200, 255), 1.1f);

    private void pulse(double power) {
        Location c = at(0, f.height * 0.5, 0.3);
        f.world.spawnParticle(Particle.REVERSE_PORTAL, c, (int) (160 * power), 1.2 * f.sc, 1.6 * f.sc, 1.2 * f.sc, 0.4, null, true);
        f.world.spawnParticle(Particle.PORTAL, c, (int) (120 * power), 1.0 * f.sc, 1.4 * f.sc, 1.0 * f.sc, 0.8, null, true);
        for (int i = 0; i < 70; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2, r = rnd.nextDouble() * 6 * f.sc;
            f.world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, f.bx + Math.cos(ang) * r, f.by + 0.2, f.bz + Math.sin(ang) * r, 0, 0, 0.1, 0, 1.0, null, true);
            f.world.spawnParticle(Particle.BLOCK, f.bx + Math.cos(ang) * r, f.by + 0.1, f.bz + Math.sin(ang) * r, 3, 0.2, 0.1, 0.2, 0.05,
                    f.world.getBlockAt((int) Math.floor(f.bx + Math.cos(ang) * r), (int) Math.floor(f.by) - 1, (int) Math.floor(f.bz + Math.sin(ang) * r)).getBlockData(), true);
        }
    }

    private void sparks() {
        for (int i = 0; i < 30; i++) {
            Location c = at((rnd.nextDouble() - 0.5) * f.width, rnd.nextDouble() * f.height, 0.2);
            f.world.spawnParticle(Particle.ELECTRIC_SPARK, c, 6, 0.4, 0.4, 0.4, 0.3, null, true);
        }
    }

    private void updateFx() {
        updateCountdown();
        updateRocks();
        double sec = t / 20.0;
        // Atmosphaere: Himmel dunkelt sich ab, Wolken wirken schneller (0:03 - 0:50)
        if (t % 10 == 0 && t >= S(3) && t < S(56) && f.world.getEnvironment() == World.Environment.NORMAL) {
            double prog = Ease.SMOOTH.applyAsDouble((t - S(3)) / (double) (S(50) - S(3)));
            long delta = ((14000 - (long) baseTime) + 24000) % 24000;
            if (delta > 12000) delta = 0;
            long time = (long) (baseTime + delta * prog);
            if (unstable && rnd.nextInt(3) == 0) time = 18500;
            for (Player p : viewers) p.setPlayerTime(time, false);
        }
        if (switching || camWorld != f.world) {
            netherAmbience();
            return;
        }
        if (silence && t < S(60)) return;
        // schwebende Partikel
        if (t >= S(3) && t < S(56) && t % 3 == 0) {
            int n = (int) (6 + 22 * Ease.clamp((sec - 3) / 40.0));
            f.world.spawnParticle(Particle.WHITE_ASH, at(0, 3, 4 * f.sc), n, 12 * f.sc, 5 * f.sc, 12 * f.sc, 0.01, null, true);
        }
        // Energie am Portal
        if (t >= S(20) && t < S(56)) {
            int n = 3 + (unstable ? 8 : 3);
            for (int i = 0; i < n; i++) {
                Location c = at((rnd.nextDouble() - 0.5) * f.width * 1.2, rnd.nextDouble() * f.height * 1.1, 0.2 + rnd.nextDouble() * 0.5);
                f.world.spawnParticle(Particle.DUST, c, 1, 0.05, 0.05, 0.05, 0, rnd.nextBoolean() ? PURPLE : LILAC, true);
            }
            if (t % 6 == 0) f.world.spawnParticle(Particle.ELECTRIC_SPARK, at((rnd.nextDouble() - 0.5) * f.width, rnd.nextDouble() * f.height, 0.3), 4, 0.3, 0.3, 0.3, 0.2, null, true);
        }
        // Runen leuchten auf
        if (!runes.isEmpty() && t < S(60)) {
            double base = runeLevel == 0 ? 0.12 : runeLevel == 1 ? 0.4 : runeLevel == 2 ? 0.65 : 0.9;
            for (int i = 0; i < runes.size(); i++) {
                TextDisplay r = runes.get(i);
                if (!r.isValid()) continue;
                double pulse = 0.5 + 0.5 * Math.sin(t * 0.11 + i * 0.8);
                int v = (int) Math.round(255 * Math.min(1.0, base * (0.7 + 0.3 * pulse)));
                r.setTextOpacity((byte) Math.max(26, v));
            }
        }
        // Risse im Boden mit lila Energie
        if (crackStart >= 0 && t < S(56)) {
            double prog = Ease.clamp((t - crackStart) / (double) S(14));
            for (List<Vector> line : cracks) {
                int upto = (int) (line.size() * prog);
                for (int k = 0; k < 4 && upto > 0; k++) {
                    Vector v = line.get(rnd.nextInt(upto));
                    f.world.spawnParticle(Particle.DUST, v.getX(), v.getY(), v.getZ(), 1, 0.15, 0.02, 0.15, 0, PURPLE, true);
                }
                if (upto > 0 && t % 7 == 0) {
                    Vector v = line.get(rnd.nextInt(upto));
                    f.world.spawnParticle(Particle.ELECTRIC_SPARK, v.getX(), v.getY() + 0.1, v.getZ(), 3, 0.2, 0.1, 0.2, 0.1, null, true);
                }
            }
        }
        // Energiewelle (0:44)
        if (waveStart >= 0 && t < waveStart + S(3)) {
            double u = Ease.OUT_CUBIC.applyAsDouble((t - waveStart) / (double) S(3));
            double radius = u * 46 * f.sc;
            for (int i = 0; i < 90; i++) {
                double ang = i * Math.PI * 2 / 90;
                f.world.spawnParticle(Particle.DUST, f.bx + Math.cos(ang) * radius, f.by + 0.4, f.bz + Math.sin(ang) * radius, 1, 0.1, 0.3, 0.1, 0, PURPLE, true);
                if (i % 5 == 0) f.world.spawnParticle(Particle.END_ROD, f.bx + Math.cos(ang) * radius, f.by + 1.0, f.bz + Math.sin(ang) * radius, 1, 0, 0.2, 0, 0.02, null, true);
            }
        }
        // Instabilitaet: Blitze
        if (unstable && !silence && t % 11 == 0 && rnd.nextInt(2) == 0) {
            double ang = rnd.nextDouble() * Math.PI * 2, r = (30 + rnd.nextDouble() * 40);
            f.world.strikeLightningEffect(new Location(f.world, f.bx + Math.cos(ang) * r, f.by, f.bz + Math.sin(ang) * r));
            impulse = Math.max(impulse, 0.5);
            chromaUntil = t + 3;
        }
        // Sog: Energieringe und Partikel fliegen vorbei
        if (pulling && cam != null && cam.isValid()) {
            Location c = cam.getLocation();
            Vector fw = c.getDirection();
            for (int i = 0; i < 24; i++) {
                double ang = rnd.nextDouble() * Math.PI * 2, r = 2 + rnd.nextDouble() * 5;
                Vector ofs = new Vector(0, 0, 0);
                Vector side = fw.clone().crossProduct(new Vector(0, 1, 0));
                if (side.lengthSquared() < 1e-6) side = new Vector(1, 0, 0); else side.normalize();
                Vector up = side.clone().crossProduct(fw).normalize();
                ofs.add(side.multiply(Math.cos(ang) * r)).add(up.multiply(Math.sin(ang) * r)).add(fw.clone().multiply(4 + rnd.nextDouble() * 10));
                f.world.spawnParticle(Particle.DUST, c.getX() + ofs.getX(), c.getY() + ofs.getY(), c.getZ() + ofs.getZ(), 1, 0, 0, 0, 0, rnd.nextBoolean() ? PURPLE : LILAC, true);
            }
            if (t % 3 == 0) f.world.spawnParticle(Particle.REVERSE_PORTAL, c.add(fw.clone().multiply(6)), 30, 3, 3, 3, 0.5, null, true);
        }
    }

    private void netherAmbience() {
        if (camWorld == f.world || cam == null || !cam.isValid() || t % 2 != 0) return;
        Location c = cam.getLocation();
        camWorld.spawnParticle(Particle.ASH, c, 12, 14, 8, 14, 0.02, null, true);
        camWorld.spawnParticle(Particle.WHITE_ASH, c, 10, 14, 8, 14, 0.02, null, true);
        camWorld.spawnParticle(Particle.FLAME, c, 4, 12, 6, 12, 0.01, null, true);
        if (plan != null && plan.finalPortal != null && t >= S(105)) {
            PortalFrame fp = plan.finalPortal;
            for (int i = 0; i < 6; i++) {
                Location pl = fp.loc(fp.at((rnd.nextDouble() - 0.5) * 4, rnd.nextDouble() * 6, 0));
                camWorld.spawnParticle(Particle.REVERSE_PORTAL, pl, 3, 0.4, 0.4, 0.4, 0.2, null, true);
            }
        }
    }

    // ================================================================== Portal auf der Nether-Seite

    private void piece(PortalFrame fp, Material m, double a0, double a1, double b0, double b1, double c0, double c1) {
        Vector p0 = fp.at(a0, b0, c0), p1 = fp.at(a1, b1, c1);
        double x = Math.min(p0.getX(), p1.getX()), y = Math.min(p0.getY(), p1.getY()), z = Math.min(p0.getZ(), p1.getZ());
        float sx = (float) Math.abs(p1.getX() - p0.getX()), sy = (float) Math.abs(p1.getY() - p0.getY()), sz = (float) Math.abs(p1.getZ() - p0.getZ());
        BlockData data = m.createBlockData();
        if (m == Material.NETHER_PORTAL && data instanceof Orientable o) o.setAxis(fp.axisX() ? Axis.X : Axis.Z);
        BlockDisplay d = fp.world.spawn(new Location(fp.world, x, y, z), BlockDisplay.class, e -> {
            e.setBlock(data);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(12f);
            e.setPersistent(false);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(sx, sy, sz), new AxisAngle4f()));
        });
        netherDisplays.add(d);
    }

    private void spawnFinalPortal(PortalFrame fp) {
        piece(fp, Material.BLACKSTONE, -18, 18, -4, -2, -18, 18);
        piece(fp, Material.OBSIDIAN, -4, 4, -2, 0, -1, 1);
        piece(fp, Material.OBSIDIAN, -4, 4, 6, 8, -1, 1);
        piece(fp, Material.CRYING_OBSIDIAN, -4, -2, 0, 6, -1, 1);
        piece(fp, Material.CRYING_OBSIDIAN, 2, 4, 0, 6, -1, 1);
        piece(fp, Material.NETHER_PORTAL, -2, 2, 0, 6, -1, 1);
    }
}

    
