package com.yunqi.sweepneo;

import org.bukkit.entity.Firework;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * 棋盘点击：右键棋盘 Interaction 实体 -> 插旗/菜单，左键（攻击）-> 开雷。
 * 点击落点由 Game#onLeftClick / onRightClick 内的视线反算得出。
 */
public class BoardListener implements Listener {

    private final YunqiSweepNeo plugin;

    public BoardListener(YunqiSweepNeo plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        plugin.getBoardManager().loadWorld(event.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        plugin.getGameManager().saveGames();
        plugin.getBoardManager().unloadWorld(event.getWorld());
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (plugin.getServer().getWorld(event.getWorld().getUID()) == event.getWorld()) {
                plugin.getBoardManager().loadWorld(event.getWorld());
            }
        });
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!(event.getRightClicked() instanceof Interaction interaction)) return;
        Board board = plugin.getBoardManager().byInteraction(interaction);
        if (board == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!player.hasPermission("sweepneo.use")) {
            plugin.send(player, "messages.no-permission");
            return;
        }
        plugin.getGameManager().getOrCreate(board).onRightClick(player);
    }

    @EventHandler
    public void onAttack(EntityDamageByEntityEvent event) {
        // 本插件胜利时生成的烟花不造成任何伤害
        if (event.getDamager() instanceof Firework firework
                && plugin.getGameManager().isPluginFirework(firework.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Interaction interaction)) return;
        if (!(event.getDamager() instanceof Player player)) return;
        Board board = plugin.getBoardManager().byInteraction(interaction);
        if (board == null) return;
        event.setCancelled(true);
        if (!player.hasPermission("sweepneo.use")) return;
        plugin.getGameManager().getOrCreate(board).onLeftClick(player);
    }
}
