package com.yunqi.sweepneo;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 战绩记录：胜场次数与最快胜利用时（毫秒，0 表示暂无）。 */
public class StatsManager {

    private final YunqiSweepNeo plugin;
    // [0] 胜场 [1] 最快胜利毫秒（0 = 暂无）
    private final Map<UUID, long[]> stats = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private boolean loadSuccessful = true;
    private String lastSaved;

    public StatsManager(YunqiSweepNeo plugin) {
        this.plugin = plugin;
    }

    public void load() {
        stats.clear();
        names.clear();
        loadSuccessful = true;
        File file = new File(plugin.getDataFolder(), "stats.yml");
        try {
            YamlConfiguration yaml = YamlStore.load(file, "stats.yml", plugin);
            lastSaved = yaml.saveToString();
            ConfigurationSection root = yaml.getConfigurationSection("stats");
            if (root == null) return;
            for (String key : root.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    stats.put(uuid, new long[]{root.getLong(key + ".wins"), root.getLong(key + ".best-ms")});
                    names.put(uuid, root.getString(key + ".name", "???"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
            loadSuccessful = false;
        }
    }

    public void save() {
        if (!loadSuccessful) return;
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, long[]> entry : stats.entrySet()) {
            String path = "stats." + entry.getKey();
            long[] value = entry.getValue();
            yaml.set(path + ".name", names.get(entry.getKey()));
            yaml.set(path + ".wins", value[0]);
            yaml.set(path + ".best-ms", value[1]);
        }
        String contents = yaml.saveToString();
        if (contents.equals(lastSaved)) return;
        try {
            YamlStore.save(new File(plugin.getDataFolder(), "stats.yml"), contents);
            lastSaved = contents;
        } catch (IOException e) {
            plugin.getLogger().warning("无法保存战绩文件: " + e.getMessage());
        }
    }

    public long[] get(UUID uuid) {
        return stats.computeIfAbsent(uuid, k -> new long[2]);
    }

    public String name(UUID uuid) {
        return names.get(uuid);
    }

    /** 胜利结算：胜场 +1，刷新最快用时。返回 [胜场, 最快毫秒]。 */
    public long[] win(UUID uuid, String name, long timeMs) {
        long[] value = get(uuid);
        value[0]++;
        if (value[1] <= 0 || timeMs < value[1]) value[1] = timeMs;
        names.put(uuid, name);
        save();
        return value.clone();
    }

    /** 按名字查询 UUID（大小写不敏感），找不到返回 null。 */
    public UUID findByName(String name) {
        for (Map.Entry<UUID, String> entry : names.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(name)) return entry.getKey();
        }
        return null;
    }

    /** 胜场榜（按胜场降序、最快用时升序），limit 为条数上限。 */
    public List<Map.Entry<UUID, long[]>> top(int limit) {
        List<Map.Entry<UUID, long[]>> list = new ArrayList<>(stats.entrySet());
        list.sort(Comparator.<Map.Entry<UUID, long[]>>comparingLong(e -> -e.getValue()[0])
                .thenComparingLong(e -> e.getValue()[1] <= 0 ? Long.MAX_VALUE : e.getValue()[1]));
        return list.subList(0, Math.min(limit, list.size()));
    }

    /** 速度榜（仅统计有最快用时记录的玩家，按用时升序），limit 为条数上限。 */
    public List<Map.Entry<UUID, long[]>> topBest(int limit) {
        List<Map.Entry<UUID, long[]>> list = new ArrayList<>();
        for (Map.Entry<UUID, long[]> entry : stats.entrySet()) {
            if (entry.getValue()[1] > 0) list.add(entry);
        }
        list.sort(Comparator.comparingLong(e -> e.getValue()[1]));
        return list.subList(0, Math.min(limit, list.size()));
    }

    /** 玩家在速度榜的名次（比他快的人数 + 1）；无最快用时记录返回 0。 */
    public int bestRank(UUID uuid) {
        long[] mine = stats.get(uuid);
        if (mine == null || mine[1] <= 0) return 0;
        int rank = 1;
        for (Map.Entry<UUID, long[]> entry : stats.entrySet()) {
            if (!entry.getKey().equals(uuid) && entry.getValue()[1] > 0 && entry.getValue()[1] < mine[1]) rank++;
        }
        return rank;
    }

    /** 胜场榜（仅统计有胜场的玩家，按胜场降序、最快用时升序），limit 为条数上限。 */
    public List<Map.Entry<UUID, long[]>> topWins(int limit) {
        List<Map.Entry<UUID, long[]>> list = new ArrayList<>();
        for (Map.Entry<UUID, long[]> entry : stats.entrySet()) {
            if (entry.getValue()[0] > 0) list.add(entry);
        }
        list.sort(Comparator.<Map.Entry<UUID, long[]>>comparingLong(e -> -e.getValue()[0])
                .thenComparingLong(e -> e.getValue()[1] <= 0 ? Long.MAX_VALUE : e.getValue()[1]));
        return list.subList(0, Math.min(limit, list.size()));
    }

    /** 玩家在胜场榜的名次（胜场更多的玩家数 + 1，并列时比最快用时）；无胜场返回 0。 */
    public int winsRank(UUID uuid) {
        long[] mine = stats.get(uuid);
        if (mine == null || mine[0] <= 0) return 0;
        int rank = 1;
        for (Map.Entry<UUID, long[]> entry : stats.entrySet()) {
            if (entry.getKey().equals(uuid)) continue;
            long[] other = entry.getValue();
            if (other[0] > mine[0]) rank++;
            else if (other[0] == mine[0] && mine[1] > 0 && other[1] > 0 && other[1] < mine[1]) rank++;
        }
        return rank;
    }
}
