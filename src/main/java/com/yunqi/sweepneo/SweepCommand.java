package com.yunqi.sweepneo;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** /saoleineo 命令：创建、删除、查看棋盘、战绩、排行榜与热重载。 */
public class SweepCommand implements CommandExecutor, TabCompleter {

    // 名称允许：中文、字母、数字、下划线、连字符，最长 16 位
    private static final Pattern NAME = Pattern.compile("^[\\w\\u4e00-\\u9fa5-]{1,16}$");

    private final YunqiSweepNeo plugin;

    public SweepCommand(YunqiSweepNeo plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            plugin.sendList(sender, "messages.help");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "create" -> create(sender, args);
            case "delete" -> delete(sender, args);
            case "list" -> list(sender);
            case "stats" -> stats(sender, args);
            case "top" -> top(sender);
            case "reload" -> reload(sender);
            default -> plugin.sendList(sender, "messages.help");
        }
        return true;
    }

    private void create(CommandSender sender, String[] args) {
        if (!sender.hasPermission("sweepneo.admin")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            plugin.send(sender, "messages.players-only");
            return;
        }
        if (args.length < 2) {
            plugin.sendList(sender, "messages.help");
            return;
        }
        String name = args[1];
        if (!NAME.matcher(name).matches()) {
            plugin.send(sender, "messages.board.invalid-name");
            return;
        }
        if (plugin.getBoardManager().get(name) != null) {
            plugin.send(sender, "messages.board.exists", "%name%", name);
            return;
        }
        int size = plugin.getBoardManager().boardSize();
        Location loc = player.getLocation();
        String world = loc.getWorld().getName();
        int cx = loc.getBlockX();
        int cy = loc.getBlockY() - 1;
        int cz = loc.getBlockZ();
        if (plugin.getBoardManager().overlaps(world, cx, cy, cz, size)) {
            plugin.send(sender, "messages.board.overlapping");
            return;
        }
        // 棋盘朝向吸附到玩家朝向最近的 90 度倍数
        float yaw = Math.round(loc.getYaw() / 90f) * 90f;
        Board board = new Board(name, world, cx, cy, cz, size, yaw);
        board.setForceLoaded(plugin, true);
        board.spawnTable(plugin);
        plugin.getBoardManager().add(board);
        plugin.getGameManager().getOrCreate(board);
        plugin.send(sender, "messages.board.created",
                "%name%", name,
                "%size%", String.valueOf(size),
                "%mines%", String.valueOf(plugin.getConfig().getInt("game.mines", 40)));
    }

    private void delete(CommandSender sender, String[] args) {
        if (!sender.hasPermission("sweepneo.admin")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        if (args.length < 2) {
            plugin.sendList(sender, "messages.help");
            return;
        }
        Board board = plugin.getBoardManager().get(args[1]);
        if (board == null) {
            plugin.send(sender, "messages.board.not-found", "%name%", args[1]);
            return;
        }
        plugin.getGameManager().removeBoard(args[1], true);
        board.setForceLoaded(plugin, false);
        board.destroy();
        plugin.getBoardManager().remove(args[1]);
        plugin.send(sender, "messages.board.deleted", "%name%", args[1]);
    }

    private void list(CommandSender sender) {
        if (!sender.hasPermission("sweepneo.stats")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        if (plugin.getBoardManager().all().isEmpty()) {
            plugin.send(sender, "messages.board.list-empty");
            return;
        }
        int amount = plugin.getBoardManager().all().size();
        plugin.sendRaw(sender, "messages.board.list-header", "%amount%", String.valueOf(amount));
        for (Board board : plugin.getBoardManager().all()) {
            Game game = plugin.getGameManager().byBoard(board);
            String state = plugin.raw("messages.board.state-idle");
            if (game != null) {
                String who = game.getOwnerName() == null ? "" : game.getOwnerName();
                switch (game.getState()) {
                    case PLAYING -> state = Text.format(plugin.raw("messages.board.state-playing"), "%player%", who);
                    default -> {
                        if (game.isFinished()) {
                            state = Text.format(plugin.raw("messages.board.state-finished"), "%player%", who);
                        }
                    }
                }
            }
            plugin.sendRaw(sender, "messages.board.list-entry",
                    "%name%", board.getName(),
                    "%size%", String.valueOf(board.getSize()),
                    "%state%", state,
                    "%x%", String.valueOf(board.getCx()),
                    "%y%", String.valueOf(board.getCy()),
                    "%z%", String.valueOf(board.getCz()));
        }
    }

    private void stats(CommandSender sender, String[] args) {
        if (!sender.hasPermission("sweepneo.stats")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        UUID target;
        String targetName;
        if (args.length >= 2) {
            target = plugin.getStatsManager().findByName(args[1]);
            if (target == null) {
                Player online = Bukkit.getPlayerExact(args[1]);
                if (online != null) {
                    target = online.getUniqueId();
                    targetName = online.getName();
                } else {
                    plugin.send(sender, "messages.game.stats-unknown");
                    return;
                }
            } else {
                targetName = plugin.getStatsManager().name(target);
            }
        } else if (sender instanceof Player player) {
            target = player.getUniqueId();
            targetName = player.getName();
        } else {
            plugin.send(sender, "messages.players-only");
            return;
        }
        long[] value = plugin.getStatsManager().get(target);
        String recorded = plugin.getStatsManager().name(target);
        if (value[0] == 0 && value[1] == 0) {
            plugin.send(sender, "messages.game.stats-none");
            return;
        }
        plugin.sendRaw(sender, "messages.game.stats-header",
                "%player%", recorded != null ? recorded : targetName);
        plugin.sendRaw(sender, "messages.game.stats-line",
                "%wins%", String.valueOf(value[0]),
                "%best%", value[1] > 0 ? Text.duration(value[1]) : plugin.raw("messages.game.stats-no-record"));
    }

    private void top(CommandSender sender) {
        if (!sender.hasPermission("sweepneo.stats")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        List<Map.Entry<UUID, long[]>> top = plugin.getStatsManager().top(10);
        if (top.isEmpty()) {
            plugin.send(sender, "messages.game.top-empty");
            return;
        }
        plugin.sendRaw(sender, "messages.game.top-header");
        int rank = 1;
        for (Map.Entry<UUID, long[]> entry : top) {
            String name = plugin.getStatsManager().name(entry.getKey());
            long[] value = entry.getValue();
            plugin.sendRaw(sender, "messages.game.top-entry",
                    "%rank%", String.valueOf(rank++),
                    "%player%", name == null ? "?" : name,
                    "%wins%", String.valueOf(value[0]),
                    "%best%", value[1] > 0 ? Text.duration(value[1]) : plugin.raw("messages.game.stats-no-record"));
        }
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("sweepneo.admin")) {
            plugin.send(sender, "messages.no-permission");
            return;
        }
        plugin.hotReload();
        plugin.send(sender, "messages.reloaded");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String sub : List.of("create", "delete", "list", "stats", "top", "reload", "help")) {
                if (!sub.startsWith(args[0].toLowerCase())) continue;
                boolean admin = sub.equals("create") || sub.equals("delete") || sub.equals("reload");
                if (!admin || sender.hasPermission("sweepneo.admin")) out.add(sub);
            }
        } else if (args.length == 2) {
            if (args[0].equalsIgnoreCase("delete")) {
                for (String name : plugin.getBoardManager().names()) {
                    if (name.toLowerCase().startsWith(args[1].toLowerCase())) out.add(name);
                }
            } else if (args[0].equalsIgnoreCase("stats")) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                        out.add(online.getName());
                    }
                }
            }
        }
        return out;
    }
}
