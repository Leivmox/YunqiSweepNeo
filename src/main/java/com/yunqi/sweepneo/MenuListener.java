package com.yunqi.sweepneo;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 菜单点击：新游戏 / 我的战绩。 */
public class MenuListener implements Listener {

    private final YunqiSweepNeo plugin;

    public MenuListener(YunqiSweepNeo plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menus.Holder holder)) return;
        // 本插件菜单一律禁止取出/放入物品
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        int raw = event.getRawSlot();
        if (raw < 0 || raw >= event.getView().getTopInventory().getSize()) return;
        // 棋盘可能已被管理员删除：对局脱离管理后关闭菜单并提示，防止幽灵实体
        if (!plugin.getGameManager().isManaged(holder.game)) {
            player.closeInventory();
            plugin.send(player, "messages.board.gone");
            return;
        }
        if (holder.type != Menus.Type.MAIN) return;
        Game game = holder.game;
        if (holder.newGameSlots.contains(raw)) {
            player.closeInventory();
            // 菜单可能是闲置时打开的旧界面：开局前重新校验占用状态
            if (game.getState() == Game.State.PLAYING
                    && (game.getOwner() == null || !game.getOwner().equals(player.getUniqueId()))
                    && !game.isHijackable()) {
                plugin.send(player, "messages.game.in-use",
                        "%player%", game.getOwnerName() == null ? "?" : game.getOwnerName());
                return;
            }
            game.startNew(player);
        } else if (holder.statsSlots.contains(raw)) {
            // 扫雷统计：左键速度榜 / 右键胜场榜（聊天栏展示）并关闭菜单
            player.closeInventory();
            if (event.isRightClick()) {
                sendWinsTop(player);
            } else {
                sendSpeedTop(player);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menus.Holder)) return;
        int size = event.getView().getTopInventory().getSize();
        for (int slot : event.getRawSlots()) {
            if (slot < size) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** 全服最快用时排行榜（前 10，末行显示自己的名次），发送到聊天栏。 */
    private void sendSpeedTop(Player player) {
        plugin.sendRaw(player, "messages.game.speed-header");
        List<Map.Entry<UUID, long[]>> top = plugin.getStatsManager().topBest(10);
        for (int i = 0; i < 10; i++) {
            if (i < top.size()) {
                Map.Entry<UUID, long[]> entry = top.get(i);
                String name = plugin.getStatsManager().name(entry.getKey());
                plugin.sendRaw(player, "messages.game.speed-entry",
                        "%rank%", String.valueOf(i + 1),
                        "%player%", name == null ? "?" : name,
                        "%time%", Text.duration(entry.getValue()[1]));
            } else {
                plugin.sendRaw(player, "messages.game.speed-empty",
                        "%rank%", String.valueOf(i + 1));
            }
        }
        long[] mine = plugin.getStatsManager().get(player.getUniqueId());
        int rank = plugin.getStatsManager().bestRank(player.getUniqueId());
        if (rank > 0 && mine[1] > 0) {
            plugin.sendRaw(player, "messages.game.speed-self",
                    "%rank%", String.valueOf(rank),
                    "%player%", player.getName(),
                    "%time%", Text.duration(mine[1]));
        } else {
            plugin.sendRaw(player, "messages.game.speed-self-empty");
        }
    }

    /** 全服胜场排行榜（前 10，末行显示自己的名次），发送到聊天栏。 */
    private void sendWinsTop(Player player) {
        plugin.sendRaw(player, "messages.game.wins-header");
        List<Map.Entry<UUID, long[]>> top = plugin.getStatsManager().topWins(10);
        for (int i = 0; i < 10; i++) {
            if (i < top.size()) {
                Map.Entry<UUID, long[]> entry = top.get(i);
                String name = plugin.getStatsManager().name(entry.getKey());
                plugin.sendRaw(player, "messages.game.wins-entry",
                        "%rank%", String.valueOf(i + 1),
                        "%player%", name == null ? "?" : name,
                        "%wins%", String.valueOf(entry.getValue()[0]));
            } else {
                plugin.sendRaw(player, "messages.game.wins-empty",
                        "%rank%", String.valueOf(i + 1));
            }
        }
        long[] mine = plugin.getStatsManager().get(player.getUniqueId());
        int rank = plugin.getStatsManager().winsRank(player.getUniqueId());
        if (rank > 0 && mine[0] > 0) {
            plugin.sendRaw(player, "messages.game.wins-self",
                    "%rank%", String.valueOf(rank),
                    "%player%", player.getName(),
                    "%wins%", String.valueOf(mine[0]));
        } else {
            plugin.sendRaw(player, "messages.game.wins-self-empty");
        }
    }
}
