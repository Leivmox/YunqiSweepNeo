package com.yunqi.sweepneo;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 菜单构建：右键棋盘的主菜单（新游戏 / 我的战绩）。 */
public final class Menus {

    public enum Type { MAIN }

    /** 菜单持有者：点击事件据此识别本插件菜单。 */
    public static class Holder implements InventoryHolder {
        public final Type type;
        public final Game game;
        public final Set<Integer> newGameSlots = new HashSet<>();
        public final Set<Integer> statsSlots = new HashSet<>();
        private Inventory inventory;

        Holder(Type type, Game game) {
            this.type = type;
            this.game = game;
        }

        void inventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private Menus() {
    }

    private static ItemStack item(YunqiSweepNeo plugin, Material material, String namePath, String lorePath, String... kv) {
        ItemStack item = new ItemStack(material == null ? Material.STONE : material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.color(Text.format(plugin.raw(namePath), kv)));
            List<String> lore = new ArrayList<>(plugin.getConfig().getStringList(lorePath));
            if (!lore.isEmpty()) {
                lore.replaceAll(line -> Text.color(Text.format(line, kv)));
                meta.setLore(lore);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private static int rows(YunqiSweepNeo plugin, String path, int def) {
        return Math.max(1, Math.min(6, plugin.getConfig().getInt(path, def)));
    }

    private static Material material(YunqiSweepNeo plugin, String path, String def) {
        Material m = Material.matchMaterial(plugin.getConfig().getString(path, def));
        return m == null ? Material.matchMaterial(def) : m;
    }

    private static int firstAvailableSlot(int size, Set<Integer> occupied) {
        for (int slot = 0; slot < size; slot++) {
            if (!occupied.contains(slot)) return slot;
        }
        return -1;
    }

    /** 主菜单：新游戏 / 我的战绩（lore 展示查看者本人的战绩预览）。 */
    public static Inventory mainMenu(YunqiSweepNeo plugin, Game game, Player player) {
        int size = rows(plugin, "menu.rows", 3) * 9;
        Holder holder = new Holder(Type.MAIN, game);
        Inventory inv = Bukkit.createInventory(holder, size, Text.color(plugin.raw("menu.title")));
        holder.inventory(inv);
        ItemStack background = item(plugin,
                material(plugin, "menu.items.background.material", "GRAY_STAINED_GLASS_PANE"),
                "menu.items.background.display-name", "menu.items.background.lore");
        for (int i = 0; i < size; i++) inv.setItem(i, background);
        // 新游戏（所有人可用；进行中的棋局会被强行结束）
        int newSlot = plugin.getConfig().getInt("menu.items.new-game.slot", 11);
        if (newSlot < 0 || newSlot >= size) {
            plugin.getLogger().warning("menu.items.new-game.slot is outside the menu; using an available slot.");
            newSlot = firstAvailableSlot(size, Set.of());
        }
        if (newSlot < 0 || newSlot >= size) newSlot = 0;
        holder.newGameSlots.add(newSlot);
        inv.setItem(newSlot, item(plugin,
                material(plugin, "menu.items.new-game.material", "TNT"),
                "menu.items.new-game.display-name", "menu.items.new-game.lore"));
        // 我的战绩（查看者本人的胜利次数与最快纪录，实时生成 lore）
        long[] stats = plugin.getStatsManager().get(player.getUniqueId());
        String wins = String.valueOf(stats[0]);
        String best = stats[1] > 0 ? Text.duration(stats[1]) : plugin.raw("messages.game.stats-no-record");
        int statsSlot = plugin.getConfig().getInt("menu.items.stats.slot", 15);
        if (statsSlot < 0 || statsSlot >= size || statsSlot == newSlot) {
            plugin.getLogger().warning("menu.items.stats.slot is invalid or collides with new-game; using an available slot.");
            Set<Integer> occupied = new HashSet<>(holder.newGameSlots);
            statsSlot = firstAvailableSlot(size, occupied);
        }
        holder.statsSlots.add(statsSlot);
        inv.setItem(statsSlot, item(plugin,
                material(plugin, "menu.items.stats.material", "WRITABLE_BOOK"),
                "menu.items.stats.display-name", "menu.items.stats.lore",
                "%wins%", wins, "%best%", best));
        return inv;
    }
}
