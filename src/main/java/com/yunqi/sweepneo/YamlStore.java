package com.yunqi.sweepneo;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

final class YamlStore {
    private YamlStore() {}

    static YamlConfiguration load(File file, String label, YunqiSweepNeo plugin) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!file.exists()) return yaml;
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("无法加载 " + label + "，已禁止覆盖: " + e.getMessage());
            throw e;
        }
    }

    static void save(File file, String contents) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("无法创建目录 " + parent);
        File temp = new File(parent, file.getName() + ".tmp");
        Files.writeString(temp.toPath(), contents, StandardCharsets.UTF_8);
        if (file.exists()) Files.copy(file.toPath(), new File(parent, file.getName() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
