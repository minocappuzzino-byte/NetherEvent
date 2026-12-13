package de.candycraft.netherevent;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

public final class NetherEvent extends JavaPlugin {

    static final UUID PACK_ID = UUID.nameUUIDFromBytes("candycraft-nether-event-pack".getBytes());

    private File dataFile;
    private PortalFrame portal;
    private boolean open;
    private Director running;
    NamespacedKey toolKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        toolKey = new NamespacedKey(this, "portal_wand");
        loadData();
        Cmds cmds = new Cmds(this);
        for (String name : new String[]{"start", "seteventportal", "eventportaltool", "netherevent"}) {
            PluginCommand c = getCommand(name);
            if (c != null) { c.setExecutor(cmds); c.setTabCompleter(cmds); }
        }
        getServer().getPluginManager().registerEvents(new EventListener(this), this);
        getLogger().info("NetherEvent bereit. Portal gewaehlt: " + (portal != null) + ", Nether geoeffnet: " + open);
    }

    @Override
    public void onDisable() {
        if (running != null) running.abort(false);
    }

    private void loadData() {
        dataFile = new File(getDataFolder(), "data.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        open = y.getBoolean("open", false);
        portal = PortalFrame.load(y.getConfigurationSection("portal"), getServer());
    }

    void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("open", open);
        if (portal != null) portal.save(y.createSection("portal"));
        try {
            getDataFolder().mkdirs();
            y.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("data.yml konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    PortalFrame portal() { return portal; }
    void setPortal(PortalFrame p) { portal = p; saveData(); }
    boolean isOpen() { return open; }
    void setOpen(boolean v) { open = v; saveData(); }
    Director running() { return running; }
    void setRunning(Director d) { running = d; }

    boolean packEnabled() {
        return getConfig().getBoolean("resourcepack.enabled", false) && !getConfig().getString("resourcepack.url", "").isEmpty();
    }

    void sendPack(Player p) {
        String sha = getConfig().getString("resourcepack.sha1", "");
        byte[] hash = null;
        if (sha != null && sha.length() == 40) {
            hash = new byte[20];
            for (int i = 0; i < 20; i++) hash[i] = (byte) Integer.parseInt(sha.substring(i * 2, i * 2 + 2), 16);
        }
        p.addResourcePack(PACK_ID, getConfig().getString("resourcepack.url", ""), hash,
                "§5Nether Event §7- Cinematic Pack", getConfig().getBoolean("resourcepack.required", true));
    }

    static Component msg(String text, NamedTextColor c) { return Component.text(text, c); }

    static void say(org.bukkit.command.CommandSender s, String text, NamedTextColor c) { s.sendMessage(msg(text, c)); }

}
