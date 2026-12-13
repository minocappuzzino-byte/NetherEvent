package de.candycraft.netherevent;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class EventListener implements Listener {

    private final NetherEvent plugin;

    EventListener(NetherEvent plugin) { this.plugin = plugin; }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (plugin.packEnabled()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) plugin.sendPack(p); }, 10L);
        }
        if (plugin.running() != null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && plugin.running() != null) plugin.running().addViewer(p);
            }, 40L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (plugin.running() != null) plugin.running().removeViewer(e.getPlayer());
    }

    /** Solange das Event nicht gelaufen ist, ist der Nether versiegelt. */
    @EventHandler
    public void onPortal(PlayerPortalEvent e) {
        if (!plugin.getConfig().getBoolean("seal-nether", true) || plugin.isOpen()) return;
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            e.setCancelled(true);
            NetherEvent.say(e.getPlayer(), "Das Portal rührt sich nicht ... etwas hält es verschlossen.", NamedTextColor.DARK_PURPLE);
        }
    }

    @EventHandler
    public void onWand(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_AIR) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()) return;
        Byte b = it.getItemMeta().getPersistentDataContainer().get(plugin.toolKey, PersistentDataType.BYTE);
        if (b == null || !e.getPlayer().hasPermission("netherevent.admin")) return;
        e.setCancelled(true);
        Block target = e.getClickedBlock() != null && e.getClickedBlock().getType() == org.bukkit.Material.NETHER_PORTAL
                ? e.getClickedBlock() : Cmds.findPortalBlock(e.getPlayer());
        Cmds.selectPortal(plugin, e.getPlayer(), target);
    }
}
