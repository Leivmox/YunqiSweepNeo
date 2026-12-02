package com.yunqi.sweepneo;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 一张铺在地上的扫雷棋盘：实体拼装，参考云栖连珠的桌面机制。
 * 底盘 + 格线由 BlockDisplay 构成，16x16 的格子盖板/数字/旗/雷由 Game 管理
 * （盖板是覆盖在格子上的 BlockDisplay，数字是平铺的 TextDisplay）。
 * 交互由一个贴地的 Interaction 实体承接（右键打开菜单）。
 * 所有实体不持久化：插件加载时重建、卸载时销毁，不占用任何真实方块。
 */
public class Board {

    private final String name;
    private final String worldName;
    // 棋盘中心所在的地面方块（groundY = cy + 1 为地面高度）
    private final int cx, cy, cz;
    private final int size;
    // 棋盘朝向（创建时吸附到 90 度倍数）
    private final float yaw;

    private final List<Entity> parts = new ArrayList<>();
    private UUID interactionId;
    private UUID ticketWorldId;
    private final Set<Long> ticketChunks = new HashSet<>();
    /** 棋盘上方悬浮字（非持久化，随棋盘重建）。 */
    private TextDisplay hologram;

    public Board(String name, String worldName, int cx, int cy, int cz, int size, float yaw) {
        this.name = name;
        this.worldName = worldName;
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.size = size;
        this.yaw = yaw;
    }

    public String getName() {
        return name;
    }

    public String getWorldName() {
        return worldName;
    }

    public int getCx() {
        return cx;
    }

    public int getCy() {
        return cy;
    }

    public int getCz() {
        return cz;
    }

    public int getSize() {
        return size;
    }

    public float getYaw() {
        return yaw;
    }

    public World world() {
        return Bukkit.getWorld(worldName);
    }

    /** 是否为本棋盘的交互实体。 */
    public boolean ownsInteraction(UUID entityId) {
        return entityId != null && entityId.equals(interactionId);
    }

    // ==================== 尺寸参数（table 配置段） ====================

    /** 单个格子的边长（格）。 */
    public double cellSize(YunqiSweepNeo plugin) {
        double v = plugin.getConfig().getDouble("table.cell-size", 0.105);
        if (v < 0.08) v = 0.105;
        if (v > 1.5) v = 1.5;
        return v;
    }

    /** 底盘厚度（格）。 */
    public double baseThickness(YunqiSweepNeo plugin) {
        double v = plugin.getConfig().getDouble("table.base-thickness", 0.013);
        if (v < 0.01) v = 0.013;
        if (v > 0.3) v = 0.3;
        return v;
    }

    /** 底盘外扩留白（格），决定底盘大小。 */
    public double margin(YunqiSweepNeo plugin) {
        double v = plugin.getConfig().getDouble("table.margin", 0.10);
        if (v < 0.05) v = 0.10;
        return v;
    }

    /** 棋盘总宽度 = 格子边长 * 路数 + 2 * 留白。 */
    public double tableWidth(YunqiSweepNeo plugin) {
        return size * cellSize(plugin) + 2 * margin(plugin);
    }

    /** 地面高度。 */
    public double groundY() {
        return cy + 1.0;
    }

    /** 底盘顶面高度（盖板/数字的基准面）。 */
    public double baseTop(YunqiSweepNeo plugin) {
        return groundY() + 0.002 + baseThickness(plugin);
    }

    /** 棋盘朝向象限（0-3，每 90 度一档）。 */
    public int quadrant() {
        return Math.round(yaw / 90f) & 3;
    }

    /** 布局坐标 -> 世界坐标偏移（棋盘按 yaw 旋转摆放）。 */
    private double[] rotate(double lx, double lz) {
        return switch (quadrant()) {
            case 1 -> new double[]{-lz, lx};
            case 2 -> new double[]{-lx, -lz};
            case 3 -> new double[]{lz, -lx};
            default -> new double[]{lx, lz};
        };
    }

    /**
     * 第 (row, col) 个格子中心的世界坐标，hover 为离底盘顶面的高度。
     * 座位一侧是布局 -Z，玩家面朝 +Z。
     * 返回纯格子坐标（盖板/光标共用）；数字/符号的微调偏移见 Game#spawnFlatText。
     */
    public Location cellCenter(YunqiSweepNeo plugin, int row, int col, double hover) {
        World world = world();
        double cell = cellSize(plugin);
        double lx = (col - (size - 1) / 2.0) * cell;
        double lz = (row - (size - 1) / 2.0) * cell;
        double[] r = rotate(lx, lz);
        return new Location(world, cx + 0.5 + r[0], baseTop(plugin) + hover, cz + 0.5 + r[1]);
    }

    /**
     * 由玩家视线反算所点击的格子：视线与盖板顶面平面的交点 -> 棋盘布局坐标 -> (row, col)。
     * 视线未落到棋盘格子上（太平/太远/落在盘外）时返回 null。
     */
    public int[] cellFromEye(Player player, YunqiSweepNeo plugin) {
        double[] hit = surfaceHit(player, plugin);
        if (hit == null) return null;
        double lx = hit[0], lz = hit[1];
        double cell = cellSize(plugin);
        double half = size * cell / 2.0;
        double u = lx + half, v = lz + half;
        int col = (int) Math.floor(u / cell);
        int row = (int) Math.floor(v / cell);
        if (row < 0 || row >= size || col < 0 || col >= size) return null;
        return new int[]{row, col};
    }

    /**
     * 视线落点是否在顶部笑脸按钮区（信息条中央，宽 0.8 格）。
     * 笑脸不使用独立交互实体（会与整盘交互盒抢射线），统一由视线落点判定。
     */
    public boolean faceFromEye(Player player, YunqiSweepNeo plugin) {
        double[] hit = surfaceHit(player, plugin);
        if (hit == null) return false;
        double lx = hit[0], lz = hit[1];
        double shift = headerShift(plugin);
        double half = size * cellSize(plugin) / 2.0;
        double far = half + headerWidth(plugin) + shift;
        return Math.abs(lx) <= 0.4 && lz >= half + shift && lz <= far;
    }

    /** 视线与盖板顶面平面的交点（棋盘布局坐标）；太平/太远/背向时返回 null。 */
    private double[] surfaceHit(Player player, YunqiSweepNeo plugin) {
        Location eye = player.getEyeLocation();
        org.bukkit.util.Vector dir = eye.getDirection();
        double surface = surfaceY(plugin);
        if (Math.abs(dir.getY()) < 1.0E-4) return null;
        double t = (surface - eye.getY()) / dir.getY();
        if (t < 0 || t > 8.0) return null;
        double hx = eye.getX() + dir.getX() * t;
        double hz = eye.getZ() + dir.getZ() * t;
        // 世界偏移 -> 棋盘布局坐标（rotate 的逆变换）
        double dx = hx - (cx + 0.5), dz = hz - (cz + 0.5);
        switch (quadrant()) {
            case 1 -> { return new double[]{dz, -dx}; }
            case 2 -> { return new double[]{-dx, -dz}; }
            case 3 -> { return new double[]{-dz, dx}; }
            default -> { return new double[]{dx, dz}; }
        }
    }

    /** 顶部信息条宽度（远侧加宽的格带，为格子+留白的一半，避免盘身显得太长）。 */
    public double headerWidth(YunqiSweepNeo plugin) {
        return (cellSize(plugin) + margin(plugin)) / 2.0;
    }

    /** 顶部信息条中心的布局 Z 坐标（远离玩家一侧）。 */
    public double stripCenterZ(YunqiSweepNeo plugin) {
        return size * cellSize(plugin) / 2.0 + headerWidth(plugin) / 2.0;
    }

    /** 信息条内容（盖板/笑脸/数字）向远端再偏移的量（半格，视觉上更靠上）。 */
    public double headerShift(YunqiSweepNeo plugin) {
        return cellSize(plugin) / 2.0;
    }

    /** 顶部信息条内指定布局 X 的世界坐标（hover 为离底盘顶面的高度），用于笑脸/雷数/计时显示。 */
    public Location headerCenter(YunqiSweepNeo plugin, double localX, double hover) {
        World world = world();
        double[] r = rotate(localX, stripCenterZ(plugin) + headerShift(plugin));
        return new Location(world, cx + 0.5 + r[0], baseTop(plugin) + hover, cz + 0.5 + r[1]);
    }

    /** 盖板顶面高度（点击判定的表面）。 */
    public double surfaceY(YunqiSweepNeo plugin) {
        double h = plugin.getConfig().getDouble("table.cover-height", 0.025);
        if (h < 0.005) h = 0.025;
        if (h > 0.5) h = 0.5;
        return baseTop(plugin) + h;
    }

    void releaseTickets(YunqiSweepNeo plugin, World world) {
        if (!world.getUID().equals(ticketWorldId)) return;
        for (long chunk : ticketChunks) plugin.getBoardManager().releaseChunk(world, chunk);
        ticketChunks.clear();
        ticketWorldId = null;
    }

    /** 通过插件票据保持棋盘区块加载，不修改世界的全局强制加载标记。 */
    public void setForceLoaded(YunqiSweepNeo plugin, boolean on) {
        BoardManager manager = plugin.getBoardManager();
        World world = on ? world() : null;
        if (!on || world == null || (ticketWorldId != null && !world.getUID().equals(ticketWorldId))) {
            if (ticketWorldId != null) {
                for (long chunk : ticketChunks) manager.releaseChunk(ticketWorldId, chunk);
            }
            ticketChunks.clear();
            ticketWorldId = null;
        }
        if (!on || world == null) return;
        Set<Long> required = new HashSet<>();
        double half = tableWidth(plugin) / 2 + headerWidth(plugin) + headerShift(plugin) + 1.0;
        double centerX = cx + 0.5, centerZ = cz + 0.5;
        int minX = (int) Math.floor((centerX - half) / 16.0);
        int maxX = (int) Math.floor((centerX + half) / 16.0);
        int minZ = (int) Math.floor((centerZ - half) / 16.0);
        int maxZ = (int) Math.floor((centerZ + half) / 16.0);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                required.add(((long) x << 32) | (z & 0xffffffffL));
            }
        }
        if (ticketWorldId == null) ticketWorldId = world.getUID();
        for (long chunk : required) {
            if (ticketChunks.contains(chunk)) continue;
            manager.retainChunk(world, chunk);
            ticketChunks.add(chunk);
        }
        var iterator = ticketChunks.iterator();
        while (iterator.hasNext()) {
            long chunk = iterator.next();
            if (required.contains(chunk)) continue;
            manager.releaseChunk(ticketWorldId, chunk);
            iterator.remove();
        }
    }

    /**
     * 平铺文字（数字/旗/雷）的朝向：文字正面朝向座位一侧的 yaw 值。
     * 配合 TextDisplay 的 -90 度 X 轴旋转，文字平躺在格子上、从座位方向可读。
     */
    public float textYaw() {
        double[] d = rotate(0, -1);
        return (float) Math.toDegrees(Math.atan2(-d[0], d[1]));
    }

    /** 平铺文字"面向玩家"的单位向量（世界坐标 xz，随棋盘朝向旋转）。 */
    public double[] textFacing() {
        return rotate(0, -1);
    }

    // ==================== 实体拼装 ====================

    /**
     * 在棋盘中心 spawn 一块 BlockDisplay：
     * 尺寸 (w,h,d)，布局中心偏移 (offX,offZ)，bottomY 为相对地面的底部高度。
     */
    private void addBlock(World world, Location center, Material material,
                          double w, double h, double d, double offX, double offZ, double bottomY) {
        double[] r = rotate(offX, offZ);
        // 90/270 度象限时布局 X 轴与世界 Z 轴对齐，交换长宽，让格线的伸展方向随棋盘一起旋转
        if (quadrant() % 2 == 1) {
            double swap = w;
            w = d;
            d = swap;
        }
        final double fw = w, fd = d;
        BlockDisplay display = world.spawn(center, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f((float) (r[0] - fw / 2), (float) bottomY, (float) (r[1] - fd / 2)),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f((float) fw, (float) h, (float) fd),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setInvulnerable(true);
            disp.setShadowRadius(0f);
        });
        parts.add(display);
    }

    /** 生成棋盘全部实体（先清理旧实体再重建）。 */
    public void spawnTable(YunqiSweepNeo plugin) {
        setForceLoaded(plugin, true);
        destroy();
        World world = world();
        if (world == null) return;
        Location center = new Location(world, cx + 0.5, groundY(), cz + 0.5);
        double w = tableWidth(plugin);
        double cell = cellSize(plugin);
        double thickness = baseThickness(plugin);

        Material base = material(plugin, "table.base-material", "LIGHT_GRAY_CONCRETE");
        Material line = material(plugin, "table.line-material", "BLACK_CONCRETE");
        double lineWidth = clamp(plugin.getConfig().getDouble("table.line-width", 0.007), 0.004, 0.08);
        double lineHeight = clamp(plugin.getConfig().getDouble("table.line-height", 0.005), 0.004, 0.1);

        // 贴地底盘（翻开后格子的底色）：远处一侧加宽一格格带，用于顶部信息条（笑脸/雷数/计时）
        addBlock(world, center, base, w, thickness, w + headerWidth(plugin), 0, headerWidth(plugin) / 2.0, 0.002);
        // 格线：(size+1) 条横线 + (size+1) 条竖线，浮在底盘顶面上
        double gridLen = size * cell;
        double lineBottom = 0.002 + thickness + 0.001;
        for (int i = 0; i <= size; i++) {
            double l = (i - size / 2.0) * cell;
            addBlock(world, center, line, gridLen, lineHeight, lineWidth, 0, l, lineBottom);
            addBlock(world, center, line, lineWidth, lineHeight, gridLen, l, 0, lineBottom);
        }
        // 交互实体：覆盖整块棋盘，右键它打开菜单
        Interaction interaction = world.spawn(center, Interaction.class, e -> {
            e.setInteractionWidth((float) w);
            e.setInteractionHeight(0.5f);
            e.setResponsive(true);
            e.setPersistent(false);
        });
        parts.add(interaction);
        interactionId = interaction.getUniqueId();
        // 棋盘上方悬浮字（hologram.height 可自定义高度），初始显示"等待开局"
        double holoHeight = plugin.getConfig().getDouble("hologram.height", 2.0);
        if (holoHeight < 0.5) holoHeight = 2.5;
        Location holoLoc = new Location(world, cx + 0.5, groundY() + holoHeight, cz + 0.5);
        hologram = world.spawn(holoLoc, TextDisplay.class, e -> {
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
            e.setShadowed(false);
            e.setSeeThrough(false);
            e.setText(Text.color(plugin.raw("hologram.no-game")));
        });
        parts.add(hologram);
    }

    /** 更新悬浮字内容（raw 为未染色文本，实体已销毁时忽略）。 */
    public void updateHologram(String raw) {
        if (hologram == null || !hologram.isValid()) return;
        hologram.setText(Text.color(raw));
    }

    /** 销毁棋盘全部实体。 */
    public void destroy() {
        for (Entity part : parts) {
            if (part.isValid()) part.remove();
        }
        parts.clear();
        interactionId = null;
        hologram = null;
    }

    private Material material(YunqiSweepNeo plugin, String path, String def) {
        Material m = Material.matchMaterial(plugin.getConfig().getString(path, def));
        return (m != null && m.isBlock()) ? m : Material.matchMaterial(def);
    }

    private double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }
}
