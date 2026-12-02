package com.yunqi.sweepneo;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * 云栖扫雷 Neo：无座位点击版。
 * 左键棋盘 = 开雷（数字格上为和弦开圈），右键 = 插旗/拔旗；棋盘闲置或局主闲置时右键弹菜单。
 */
public final class YunqiSweepNeo extends JavaPlugin {

    private BoardManager boardManager;
    private GameManager gameManager;
    private StatsManager statsManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        statsManager = new StatsManager(this);
        statsManager.load();
        boardManager = new BoardManager(this);
        boardManager.load();
        gameManager = new GameManager(this);
        gameManager.loadGames();
        gameManager.startTickTask();
        gameManager.startSaveTask();

        SweepCommand command = new SweepCommand(this);
        PluginCommand saoleineo = getCommand("saoleineo");
        if (saoleineo != null) {
            saoleineo.setExecutor(command);
            saoleineo.setTabCompleter(command);
        }

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new BoardListener(this), this);
        pm.registerEvents(new MenuListener(this), this);

        getLogger().info("云栖扫雷Neo v" + getPluginMeta().getVersion() + " 已启用！");
    }

    @Override
    public void onDisable() {
        // 先清对局（格子显示/任务），再销毁棋盘实体（防热重载后残留双份），最后落盘
        if (gameManager != null) gameManager.shutdown();
        if (boardManager != null) {
            boardManager.destroyAll();
            boardManager.save();
        }
        if (statsManager != null) statsManager.save();
    }

    public BoardManager getBoardManager() {
        return boardManager;
    }

    public GameManager getGameManager() {
        return gameManager;
    }

    public StatsManager getStatsManager() {
        return statsManager;
    }

    /** 读取配置原文。 */
    public String raw(String path) {
        return getConfig().getString(path, path);
    }

    /** 发送带前缀的消息，kv 为成对出现的 %key% 占位符替换值。 */
    public void send(org.bukkit.command.CommandSender to, String path, String... kv) {
        String prefix = getConfig().getString("prefix", "");
        to.sendMessage(Text.color(prefix + Text.format(raw(path), kv)));
    }

    /** 发送不带前缀的消息。 */
    public void sendRaw(org.bukkit.command.CommandSender to, String path, String... kv) {
        to.sendMessage(Text.color(Text.format(raw(path), kv)));
    }

    /** 发送消息列表（如帮助）。 */
    public void sendList(org.bukkit.command.CommandSender to, String path) {
        List<String> lines = getConfig().getStringList(path);
        for (String line : lines) {
            to.sendMessage(Text.color(line));
        }
    }

    /** 热重载：重读配置并按新参数重建全部棋盘与格子显示（保留对局状态）。 */
    public void hotReload() {
        reloadConfig();
        for (Board board : boardManager.all()) {
            board.setForceLoaded(this, true);
            board.spawnTable(this);
            Game game = gameManager.byBoard(board);
            if (game != null) game.rebuildVisuals();
        }
        gameManager.restartSaveTask();
    }
}
