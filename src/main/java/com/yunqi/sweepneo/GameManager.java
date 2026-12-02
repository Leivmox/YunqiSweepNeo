package com.yunqi.sweepneo;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 全部扫雷对局的总管理：查找、每刻调度、残局落盘与生命周期。 */
public class GameManager {

    private final YunqiSweepNeo plugin;
    private final Map<String, Game> games = new LinkedHashMap<>();
    private BukkitTask tickTask;
    private BukkitTask saveTask;
    private boolean gamesLoadSuccessful = true;
    private String lastSavedGames;

    public GameManager(YunqiSweepNeo plugin) {
        this.plugin = plugin;
    }

    public Game getOrCreate(Board board) {
        Game game = games.get(board.getName());
        if (game == null) {
            game = new Game(plugin, board);
            games.put(board.getName(), game);
            game.initVisuals();
        }
        return game;
    }

    public Game byBoard(Board board) {
        return games.get(board.getName());
    }

    public void removeBoard(String boardName, boolean notify) {
        Game game = games.remove(boardName);
        if (game != null) game.voidGame(notify);
    }

    /** 对局对象是否仍被管理（棋盘未被删除；防止菜单残留点击生成幽灵实体）。 */
    public boolean isManaged(Game game) {
        return games.containsValue(game);
    }

    /** 烟花实体是否为本插件胜利时生成的（BoardListener 据此取消其伤害）。 */
    public boolean isPluginFirework(UUID fireworkId) {
        if (fireworkId == null) return false;
        for (Game game : games.values()) {
            if (game.ownsFirework(fireworkId)) return true;
        }
        return false;
    }

    public void startTickTask() {
        if (tickTask != null) tickTask.cancel();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Game game : new ArrayList<>(games.values())) {
                game.tick();
            }
        }, 1L, 1L);
    }

    /**
     * 读档恢复：每张棋盘建立对局对象；games.yml 里的残局只重建棋盘展示，
     * 状态一律为无对局（离座时间不记录，重启后本人也无法继续）。
     */
    public void loadGames() {
        gamesLoadSuccessful = true;
        lastSavedGames = null;
        if (!plugin.getBoardManager().isLoadSuccessful()) {
            gamesLoadSuccessful = false;
            return;
        }
        for (Board board : plugin.getBoardManager().all()) {
            getOrCreate(board);
        }
        File file = new File(plugin.getDataFolder(), "games.yml");
        YamlConfiguration yaml;
        try {
            yaml = YamlStore.load(file, "games.yml", plugin);
            lastSavedGames = yaml.saveToString();
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
            gamesLoadSuccessful = false;
            return;
        }
        ConfigurationSection root = yaml.getConfigurationSection("games");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            Board board = plugin.getBoardManager().get(name);
            if (board == null) continue;
            ConfigurationSection section = root.getConfigurationSection(name);
            if (section == null) continue;
            getOrCreate(board).restoreFrom(section);
        }
    }

    /** 启动棋盘内容定期落盘（game.save-interval-seconds，默认 10 秒）。 */
    public void restartSaveTask() {
        if (saveTask != null) saveTask.cancel();
        saveTask = null;
        startSaveTask();
    }

    public void startSaveTask() {
        if (saveTask != null) saveTask.cancel();
        long interval = plugin.getConfig().getLong("game.save-interval-seconds", 10) * 20L;
        if (interval < 100L) interval = 200L;
        saveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveGames, interval, interval);
    }

    /** 把棋盘内容写入 games.yml（进行中与残局一并保存，空盘跳过）。 */
    public void saveGames() {
        if (!gamesLoadSuccessful || !plugin.getBoardManager().isLoadSuccessful()) return;
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<String, Game> entry : games.entrySet()) {
            Game game = entry.getValue();
            if (!game.hasSaveData()) continue;
            game.saveTo(yaml.createSection("games." + entry.getKey()));
        }
        String contents = yaml.saveToString();
        if (contents.equals(lastSavedGames)) return;
        try {
            YamlStore.save(new File(plugin.getDataFolder(), "games.yml"), contents);
            lastSavedGames = contents;
        } catch (IOException e) {
            plugin.getLogger().warning("无法保存对局文件: " + e.getMessage());
        }
    }

    /** 关服清理：先落盘一次再清实体。 */
    public void shutdown() {
        if (tickTask != null) tickTask.cancel();
        if (saveTask != null) saveTask.cancel();
        saveGames();
        for (Game game : games.values()) {
            game.voidGame(false);
        }
        games.clear();
    }
}
