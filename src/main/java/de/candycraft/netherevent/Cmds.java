package de.candycraft.netherevent;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

final class Cmds implements CommandExecutor, TabCompleter {

    private final NetherEvent plugin;

    Cmds(NetherEvent plugin) { this.plugin = plugin; }

    /** Sucht entlang des Blicks (und in der Naehe) einen Portalblock. */
    static Block findPortalBlock(Player p) {
        Location eye = p.getEyeLocation();
        org.bukkit.util.Vector dir = eye.getDirection().normalize();
        for (double d = 0.5; d <= 14; d += 0.25) {
            Block b = eye.clone().add(dir.clone().multiply(d)).getBlock();
            if (b.getType() == Material.NETHER_PORTAL) return b;
        }
        Block c = p.getLocation().getBlock();
        for (int dx = -5; dx <= 5; dx++)
            for (int dy = -3; dy <= 4; dy++)
                for (int dz = -5; dz <= 5; dz++) {
                    Block b = c.getRelative(dx, dy, dz);
                    if (b.getType() == Material.NETHER_PORTAL) return b;
                }
        return null;
    }

    static boolean selectPortal(NetherEvent plugin, Player p, Block start) {
        PortalFrame f = PortalFrame.detect(start, p.getLocation());
        if (f == null) {
            NetherEvent.say(p, "Kein Nether-Portal gefunden. Schau direkt auf ein aktiviertes Portal.", NamedTextColor.RED);
            return false;
        }
        plugin.setPortal(f);
        NetherEvent.say(p, "Event-Portal gesetzt: " + f.width + "x" + f.height + " bei "
                + Math.round(f.bx) + ", " + Math.round(f.by) + ", " + Math.round(f.bz) + " (" + f.world.getName() + ").",
                NamedTextColor.GREEN);
        return true;
    }

    static ItemStack wand(NetherEvent plugin) {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text("Event Portal Wand", NamedTextColor.LIGHT_PURPLE));
        m.lore(List.of(Component.text("Rechtsklick auf ein Nether-Portal,", NamedTextColor.GRAY),
                Component.text("um es als Event-Zentrum zu waehlen.", NamedTextColor.GRAY)));
        m.getPersistentDataContainer().set(plugin.toolKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("netherevent.admin")) {
            NetherEvent.say(s, "Keine Rechte.", NamedTextColor.RED);
            return true;
        }
        String name = cmd.getName().toLowerCase();
        switch (name) {
            case "start" -> {
                if (a.length < 1 || !a[0].equalsIgnoreCase("netherevent")) {
                    NetherEvent.say(s, "Benutzung: /start netherevent", NamedTextColor.GRAY);
                    return true;
                }
                if (plugin.running() != null) {
                    NetherEvent.say(s, "Das Event laeuft bereits. Abbrechen mit /netherevent stop", NamedTextColor.RED);
                    return true;
                }
                PortalFrame f = plugin.portal();
                if (f == null) {
                    NetherEvent.say(s, "Es ist noch kein Portal gewaehlt. Nutze /seteventportal oder /eventportaltool.", NamedTextColor.RED);
                    return true;
                }
                new Director(plugin, f).start();
            }
            case "seteventportal" -> {
                if (!(s instanceof Player p)) { NetherEvent.say(s, "Nur im Spiel.", NamedTextColor.RED); return true; }
                Block b = findPortalBlock(p);
                selectPortal(plugin, p, b);
            }
            case "eventportaltool" -> {
                if (!(s instanceof Player p)) { NetherEvent.say(s, "Nur im Spiel.", NamedTextColor.RED); return true; }
                p.getInventory().addItem(wand(plugin));
                NetherEvent.say(p, "Du hast die Event Portal Wand erhalten.", NamedTextColor.LIGHT_PURPLE);
            }
            case "netherevent" -> {
                String sub = a.length > 0 ? a[0].toLowerCase() : "status";
                switch (sub) {
                    case "stop" -> {
                        if (plugin.running() != null) { plugin.running().abort(true); NetherEvent.say(s, "Event abgebrochen.", NamedTextColor.YELLOW); }
                        else NetherEvent.say(s, "Es laeuft kein Event.", NamedTextColor.GRAY);
                    }
                    case "reset" -> { plugin.setOpen(false); NetherEvent.say(s, "Nether wieder versiegelt.", NamedTextColor.YELLOW); }
                    case "unseal" -> { plugin.setOpen(true); NetherEvent.say(s, "Nether geoeffnet.", NamedTextColor.GREEN); }
                    case "seal" -> { plugin.setOpen(false); NetherEvent.say(s, "Nether versiegelt.", NamedTextColor.YELLOW); }
                    default -> {
                        PortalFrame f = plugin.portal();
                        NetherEvent.say(s, "Portal: " + (f == null ? "nicht gewaehlt" : f.width + "x" + f.height + " @ "
                                + Math.round(f.bx) + "/" + Math.round(f.by) + "/" + Math.round(f.bz))
                                + " | Nether geoeffnet: " + plugin.isOpen() + " | Event laeuft: " + (plugin.running() != null),
                                NamedTextColor.YELLOW);
                    }
                }
            }
            default -> { }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        List<String> out = new ArrayList<>();
        if (!s.hasPermission("netherevent.admin")) return out;
        if (cmd.getName().equalsIgnoreCase("start") && a.length == 1) out.add("netherevent");
        if (cmd.getName().equalsIgnoreCase("netherevent") && a.length == 1) out.addAll(List.of("stop", "status", "reset", "seal", "unseal"));
        return out;
    }
}
