package com.yunqi.sweepneo;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 一张扫雷棋盘上的单人对局（无座位版）。
 * 玩家不坐座位：左键棋盘格 = 翻开（数字格上为和弦开圈），右键 = 插旗/拔旗（数字格上同样和弦开圈）。
 * 点击落点由玩家视线与棋盘表面的交点反算得出（Board#cellFromEye）。
 * 局主闲置超过 game.hijack-after-seconds 后，其他人右键棋盘可打开菜单强行开局；
 * 闲置超过 game.abandon-after-seconds 则自动作废（不计胜负，棋盘保留展示）。
 */
public class Game {

    public enum State { IDLE, PLAYING }

    public enum Outcome { NONE, WIN, LOSE }

    private final YunqiSweepNeo plugin;
    private final Board board;
    private final Random random = new Random();

    private State state = State.IDLE;
    private Outcome outcome = Outcome.NONE;

    // 当前棋局主人（开新局的人）；IDLE 残局态保留 ownerName 用于提示
    private UUID owner;
    private String ownerName;

    // ==================== 棋盘数据 ====================
    private boolean[][] mines;
    private int[][] numbers;        // 相邻雷数
    private boolean[][] revealed;
    private boolean[][] flagged;
    private boolean minesPlaced;    // 首次翻开后才布雷（首击必安全）
    private int revealedCount;
    private int flagCount;
    private int gameMineCount;
    private int[] exploded;         // 踩雷点 {r,c}，null 表示未踩雷

    // ==================== 对局计时 ====================
    private long startedAt;        // 本局开始时间戳（持续计时到分出胜负或作废）
    private long lastActionAt;     // 最近一次有效点击（闲置判定基准）
    private long lastBarAt;
    private long frozenMs = -1L;   // 用时定格值（胜负/作废/退出后保持，-1 表示计时中）

    // ==================== 格子显示实体 ====================
    // 盖板（未翻开的格子）与文字（数字/旗/雷），同一格同一时刻只有其中一种
    private BlockDisplay[][] covers;
    private TextDisplay[][] texts;
    private final Map<UUID, Long> chordHintVersions = new HashMap<>();
    private long chordHintVersion;

    // ==================== 顶部信息条显示 ====================
    // 棋盘远端加宽的一格格带：中间笑脸（点击可退出/重开），左侧剩余雷数，右侧计时
    private BlockDisplay faceCover;     // 笑脸盖板（与未翻开的雷格同样式，emoji 浮在其上）
    private TextDisplay faceDisplay;   // 表情：☺ 进行中 / ☻ 胜利 / ☠ 踩雷
    private TextDisplay minesDisplay;  // 剩余雷数
    private TextDisplay timeDisplay;   // 本局用时（秒）
    /** 胜利烟花的实体 ID（BoardListener 据此取消其爆炸伤害）。 */
    private final Set<UUID> fireworks = new HashSet<>();

    Game(YunqiSweepNeo plugin, Board board) {
        this.plugin = plugin;
        this.board = board;
        gameMineCount = configuredMineCount();
    }

    /** 空棋盘的初始外观：全部格子盖上盖板。 */
    public void initVisuals() {
        clearCellDisplays();
        removeHeaderDisplays();
        int size = board.getSize();
        mines = new boolean[size][size];
        numbers = new int[size][size];
        revealed = new boolean[size][size];
        flagged = new boolean[size][size];
        covers = new BlockDisplay[size][size];
        texts = new TextDisplay[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                spawnCover(r, c);
            }
        }
        outcome = Outcome.NONE;
        exploded = null;
        frozenMs = -1L;
        spawnHeaderDisplays();
        updateHologram();
    }

    public Board getBoard() {
        return board;
    }

    public State getState() {
        return state;
    }

    public UUID getOwner() {
        return owner;
    }

    public String getOwnerName() {
        return ownerName;
    }

    /** 是否存在进行中的棋局。 */
    public boolean hasGame() {
        return state == State.PLAYING;
    }

    /**
     * 局主是否已闲置到可以被其他人强行开局
     * （闲置时长 >= game.hijack-after-seconds）。
     */
    public boolean isHijackable() {
        if (state != State.PLAYING) return true;
        long seconds = plugin.getConfig().getLong("game.hijack-after-seconds", 60);
        if (seconds <= 0) return false;
        return System.currentTimeMillis() - lastActionAt >= seconds * 1000L;
    }

    /** 棋局是否已分出胜负（残局展示态）。 */
    public boolean isFinished() {
        return state == State.IDLE && outcome != Outcome.NONE;
    }

    private Player ownerPlayer() {
        return owner == null ? null : Bukkit.getPlayer(owner);
    }

    // ==================== 开局 / 点击入口 ====================

    /**
     * 开新局：强行结束进行中的棋局（菜单已校验闲置条件），清盘重置并由该玩家接管。
     */
    public void startNew(Player player) {
        // 棋盘已被删除（菜单残留点击）时不生成任何实体
        if (plugin.getBoardManager().get(board.getName()) != board) return;
        // 通知被顶替的原局主
        if (state == State.PLAYING && owner != null && !owner.equals(player.getUniqueId())) {
            Player old = ownerPlayer();
            if (old != null) {
                plugin.send(old, "messages.game.ended-by-other", "%player%", player.getName());
            }
        }
        owner = player.getUniqueId();
        ownerName = player.getName();
        minesPlaced = false;
        revealedCount = 0;
        flagCount = 0;
        outcome = Outcome.NONE;
        exploded = null;
        state = State.PLAYING;
        long now = System.currentTimeMillis();
        startedAt = now;
        lastActionAt = now;
        lastBarAt = 0L;
        frozenMs = -1L;
        gameMineCount = configuredMineCount();
        initVisuals();
        playSound(player, plugin.raw("sounds.join"));
        plugin.send(player, "messages.game.started",
                "%size%", String.valueOf(board.getSize()),
                "%mines%", String.valueOf(gameMineCount));
        updateHologram();
    }

    /**
     * 左键棋盘：局主开雷（数字格上为和弦开圈）、点顶部笑脸主动退出本局；
     * 残局/空闲时点笑脸打开菜单；他人点击提示占用。
     */
    public void onLeftClick(Player player) {
        if (state == State.PLAYING) {
            if (owner == null || !owner.equals(player.getUniqueId())) {
                if (!isHijackable()) {
                    denyInUse(player);
                }
                return;
            }
            lastActionAt = System.currentTimeMillis();
            int[] cell = board.cellFromEye(player, plugin);
            if (cell == null) {
                if (board.faceFromEye(player, plugin)) {
                    quitGame(player);
                }
                return;
            }
            if (revealed[cell[0]][cell[1]]) {
                tryChord(cell[0], cell[1]);
            } else {
                tryReveal(cell[0], cell[1]);
            }
            return;
        }
        if (board.faceFromEye(player, plugin)) {
            openMenuFor(player);
        }
    }

    /**
     * 右键棋盘：局主插旗（数字格上为和弦开圈）、点顶部笑脸主动退出；
     * 无对局（空闲/残局）时打开菜单，新游戏会清盘重置。
     */
    public void onRightClick(Player player) {
        if (state == State.PLAYING) {
            if (owner != null && owner.equals(player.getUniqueId())) {
                lastActionAt = System.currentTimeMillis();
                int[] cell = board.cellFromEye(player, plugin);
                if (cell == null) {
                    if (board.faceFromEye(player, plugin)) {
                        quitGame(player);
                    }
                    return;
                }
                if (revealed[cell[0]][cell[1]]) {
                    tryChord(cell[0], cell[1]);
                } else {
                    toggleFlag(cell[0], cell[1]);
                }
                return;
            }
            if (!isHijackable()) {
                denyInUse(player);
                return;
            }
            // 局主已闲置：允许打开菜单强行开局
            plugin.send(player, "messages.game.hijack-hint",
                    "%player%", ownerName == null ? "?" : ownerName);
            openMenuFor(player);
            return;
        }
        if (board.faceFromEye(player, plugin)) {
            openMenuFor(player);
            return;
        }
        openMenuFor(player);
    }

    private void denyInUse(Player player) {
        plugin.send(player, "messages.game.in-use",
                "%player%", ownerName == null ? "?" : ownerName);
    }

    private void openMenuFor(Player player) {
        player.openInventory(Menus.mainMenu(plugin, this, player));
    }

    /** 局主点击顶部笑脸主动退出：棋局作废（不计胜负），棋盘内容保留展示，表情回到 ☺。 */
    public void quitGame(Player player) {
        if (state != State.PLAYING) return;
        frozenMs = elapsedMs();
        state = State.IDLE;
        outcome = Outcome.NONE;
        updateFaceDisplay();
        updateTimeDisplay();
        plugin.send(player, "messages.game.quit", "%time%", Text.duration(frozenMs));
        updateHologram();
    }

    /** 棋盘被移除或插件关闭时清场（不计胜负）：只清理实体，不重新生成盖板。 */
    public void voidGame(boolean notify) {
        Player player = ownerPlayer();
        if (notify && state == State.PLAYING && player != null) {
            plugin.send(player, "messages.board.removed-while-playing");
        }
        owner = null;
        ownerName = null;
        state = State.IDLE;
        outcome = Outcome.NONE;
        clearVisuals();
    }

    /** 仅清理显示实体，保留棋局数据与逻辑状态，供世界卸载时调用。 */
    public void clearVisuals() {
        clearCellDisplays();
        removeHeaderDisplays();
        for (UUID id : fireworks) {
            org.bukkit.entity.Entity entity = Bukkit.getEntity(id);
            if (entity != null) entity.remove();
        }
        fireworks.clear();
    }

    // ==================== 主循环 ====================

    public void tick() {
        if (state != State.PLAYING) return;
        long now = System.currentTimeMillis();
        // 闲置超时：棋局作废（不计胜负，棋盘保留展示）
        long limit = plugin.getConfig().getLong("game.abandon-after-seconds", 180) * 1000L;
        if (limit > 0 && now - lastActionAt >= limit) {
            abandonGame();
            return;
        }
        if (now - lastBarAt >= 1000) {
            lastBarAt = now;
            // 顶部计时每秒刷新（不受局主在线/距离影响）
            updateTimeDisplay();
            // action bar：仅棋盘 10 格内的局主可见
            Player player = ownerPlayer();
            if (player != null && player.isOnline()) {
                World world = board.world();
                if (player.getWorld().equals(world)) {
                    Location center = new Location(world, board.getCx() + 0.5, board.groundY(), board.getCz() + 0.5);
                    if (player.getLocation().distanceSquared(center) <= 100.0) {
                        sendActionBar(player);
                    }
                }
            }
        }
    }

    private void sendActionBar(Player player) {
        String bar = Text.format(plugin.raw("messages.game.actionbar"),
                "%mines%", String.valueOf(remainingMines()),
                "%time%", Text.duration(elapsedMs()));
        player.sendActionBar(Text.color(bar));
    }

    // ==================== 扫雷逻辑 ====================

    private int configuredMineCount() {
        int v = plugin.getConfig().getInt("game.mines", 40);
        return Math.max(1, Math.min(v, board.getSize() * board.getSize() - 9));
    }

    private int remainingMines() {
        return gameMineCount - flagCount;
    }

    /** 本局用时（毫秒）。自开局起持续计时，胜负/作废/退出后定格（frozenMs）。 */
    private long elapsedMs() {
        if (frozenMs >= 0L) return frozenMs;
        return startedAt <= 0L ? 0L : System.currentTimeMillis() - startedAt;
    }

    /** 本局用时（秒，顶部信息条显示用）。 */
    private int elapsedSeconds() {
        return (int) (elapsedMs() / 1000L);
    }

    /** 闲置超时：棋局作废（不计胜负），棋盘内容原样保留作展示，仅"新游戏"会重置。 */
    private void abandonGame() {
        Player player = ownerPlayer();
        if (player != null) {
            long seconds = plugin.getConfig().getLong("game.abandon-after-seconds", 180);
            plugin.send(player, "messages.game.abandoned",
                    "%seconds%", String.valueOf(seconds),
                    "%time%", Text.duration(elapsedMs()));
        }
        frozenMs = elapsedMs();
        state = State.IDLE;
        // 棋盘内容（盖板/数字/旗）原样保留，表情回 ☺
        updateFaceDisplay();
        updateTimeDisplay();
        updateHologram();
    }

    /** 首次翻开时布雷：避开首击格及其周围 8 格（首击必开空地）。 */
    private void placeMines(int safeRow, int safeCol) {
        int size = board.getSize();
        int total = gameMineCount;
        List<int[]> candidates = new ArrayList<>();
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (Math.abs(r - safeRow) <= 1 && Math.abs(c - safeCol) <= 1) continue;
                candidates.add(new int[]{r, c});
            }
        }
        int place = Math.min(total, candidates.size());
        for (int i = 0; i < place; i++) {
            int[] pos = candidates.remove(random.nextInt(candidates.size()));
            mines[pos[0]][pos[1]] = true;
        }
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                numbers[r][c] = mines[r][c] ? -1 : countNeighbors(r, c);
            }
        }
        minesPlaced = true;
    }

    private int countNeighbors(int row, int col) {
        int count = 0;
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                if (dr == 0 && dc == 0) continue;
                int r = row + dr, c = col + dc;
                if (r >= 0 && r < board.getSize() && c >= 0 && c < board.getSize() && mines[r][c]) count++;
            }
        }
        return count;
    }

    /** 翻开格子：已插旗的格子不能翻开；空地自动扩散。 */
    private void tryReveal(int row, int col) {
        if (state != State.PLAYING) return;
        if (revealed[row][col] || flagged[row][col]) return;
        Player player = ownerPlayer();
        if (!minesPlaced) placeMines(row, col);
        if (mines[row][col]) {
            lose(row, col);
            return;
        }
        // 洪水扩散翻开 0 区域
        Deque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{row, col});
        while (!queue.isEmpty()) {
            int[] pos = queue.poll();
            int r = pos[0], c = pos[1];
            if (revealed[r][c] || flagged[r][c] || mines[r][c]) continue;
            revealed[r][c] = true;
            revealedCount++;
            removeCover(r, c);
            removeText(r, c);
            if (numbers[r][c] > 0) {
                spawnNumber(r, c);
            } else {
                for (int dr = -1; dr <= 1; dr++) {
                    for (int dc = -1; dc <= 1; dc++) {
                        int nr = r + dr, nc = c + dc;
                        if (nr >= 0 && nr < board.getSize() && nc >= 0 && nc < board.getSize()
                                && !revealed[nr][nc]) {
                            queue.add(new int[]{nr, nc});
                        }
                    }
                }
            }
        }
        if (player != null) playSound(player, plugin.raw("sounds.reveal"));
        // 胜利判定：全部非雷格已翻开
        if (revealedCount >= board.getSize() * board.getSize() - gameMineCount) {
            win();
        }
    }

    /** 插旗/拔旗（已翻开的格子不能插旗）。 */
    private void toggleFlag(int row, int col) {
        if (state != State.PLAYING) return;
        if (revealed[row][col]) return;
        Player player = ownerPlayer();
        if (flagged[row][col]) {
            flagged[row][col] = false;
            flagCount--;
            removeText(row, col);
            if (player != null) playSound(player, plugin.raw("sounds.unflag"));
        } else {
            flagged[row][col] = true;
            flagCount++;
            removeText(row, col);
            spawnFlag(row, col);
            if (player != null) playSound(player, plugin.raw("sounds.flag"));
        }
        updateMinesDisplay();
    }

    /** 和弦开圈：点击已翻开的数字格且周围旗数恰好等于数字时，翻开周围一圈未插旗的格子。 */
    private void tryChord(int row, int col) {
        if (state != State.PLAYING || !revealed[row][col] || numbers[row][col] <= 0) return;
        int size = board.getSize();
        int flags = 0;
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                int r = row + dr, c = col + dc;
                if (r >= 0 && r < size && c >= 0 && c < size && flagged[r][c]) flags++;
            }
        }
        if (flags != numbers[row][col]) {
            // 旗数不够：周围一圈未开格子短暂变浅色提示（可在配置中关闭/调整）
            flashChordHint(row, col);
            return;
        }
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                int r = row + dr, c = col + dc;
                if (r >= 0 && r < size && c >= 0 && c < size && !revealed[r][c] && !flagged[r][c]) {
                    tryReveal(r, c); // 内部处理踩雷/扩散/胜利
                }
            }
        }
    }

    /**
     * 和弦提示：把 (row, col) 周围一圈未翻开的盖板短暂换成浅色材质，
     * table.chord-hint-seconds 秒后恢复原盖板材质（期间被翻开的格子自动跳过）。
     */
    private void flashChordHint(int row, int col) {
        double seconds = plugin.getConfig().getDouble("table.chord-hint-seconds", 0.2);
        if (seconds <= 0) return; // 设为 0 关闭提示
        Material hintMaterial = Material.matchMaterial(plugin.getConfig().getString("table.chord-hint-material", "WHITE_CONCRETE"));
        if (hintMaterial == null || !hintMaterial.isBlock()) hintMaterial = Material.WHITE_CONCRETE;
        Material coverMaterial = Material.matchMaterial(plugin.getConfig().getString("table.cover-material", "GRAY_CONCRETE"));
        if (coverMaterial == null || !coverMaterial.isBlock()) coverMaterial = Material.GRAY_CONCRETE;
        final Material restoreMaterial = coverMaterial;
        long ticks = Math.max(1L, (long) (seconds * 20.0));
        int size = board.getSize();
        List<BlockDisplay> flashed = new ArrayList<>();
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                int r = row + dr, c = col + dc;
                if (r < 0 || r >= size || c < 0 || c >= size || revealed[r][c]) continue;
                BlockDisplay cover = covers[r][c];
                if (cover == null || !cover.isValid()) continue;
                cover.setBlock(hintMaterial.createBlockData());
                flashed.add(cover);
            }
        }
        if (flashed.isEmpty()) return;
        long version = ++chordHintVersion;
        for (BlockDisplay cover : flashed) chordHintVersions.put(cover.getUniqueId(), version);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (BlockDisplay cover : flashed) {
                UUID id = cover.getUniqueId();
                if (chordHintVersions.getOrDefault(id, -1L) == version) {
                    chordHintVersions.remove(id);
                    if (cover.isValid()) cover.setBlock(restoreMaterial.createBlockData());
                }
            }
        }, ticks);
    }

    /** 踩雷：展示全部雷，棋盘保留供观赏。 */
    private void lose(int row, int col) {
        outcome = Outcome.LOSE;
        exploded = new int[]{row, col};
        revealed[row][col] = true;
        int size = board.getSize();
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (!mines[r][c]) continue;
                removeText(r, c);
                removeCover(r, c);
                spawnMine(r, c, r == row && c == col);
            }
        }
        long time = elapsedMs();
        frozenMs = time;
        state = State.IDLE;
        updateFaceDisplay();
        updateTimeDisplay();
        // 踩雷音效：棋盘附近所有人都能听见
        playSoundNearby(plugin.raw("sounds.lose"));
        Player player = ownerPlayer();
        if (player != null) {
            plugin.send(player, "messages.game.lose", "%time%", Text.duration(time));
        }
        updateHologram();
    }

    /** 胜利：自动给未插旗的雷补旗，记录战绩。 */
    private void win() {
        outcome = Outcome.WIN;
        int size = board.getSize();
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (mines[r][c] && !flagged[r][c]) {
                    flagged[r][c] = true;
                    flagCount++;
                    removeText(r, c);
                    spawnFlag(r, c);
                }
            }
        }
        long time = elapsedMs();
        frozenMs = time;
        state = State.IDLE;
        updateFaceDisplay();
        updateMinesDisplay(); // 胜利自动补旗后剩余雷数归 0
        updateTimeDisplay();
        spawnFirework();      // 棋盘上方庆祝烟花（无伤害）
        Player player = ownerPlayer();
        if (player != null && owner != null) {
            long[] stats = plugin.getStatsManager().win(owner, ownerName, time);
            playSound(player, plugin.raw("sounds.win"));
            plugin.send(player, "messages.game.win",
                    "%time%", Text.duration(time),
                    "%wins%", String.valueOf(stats[0]),
                    "%best%", stats[1] > 0 ? Text.duration(stats[1]) : "—");
        }
        updateHologram();
    }

    // ==================== 格子显示 ====================

    /** 生成一块格子盖板（未翻开状态）。 */
    private void spawnCover(int row, int col) {
        World world = board.world();
        if (world == null) return;
        double cell = board.cellSize(plugin);
        double lineWidth = Math.max(0.004, plugin.getConfig().getDouble("table.line-width", 0.01) * 2);
        double w = Math.max(0.02, cell - lineWidth);
        double h = plugin.getConfig().getDouble("table.cover-height", 0.025);
        if (h < 0.005) h = 0.025;
        if (h > 0.5) h = 0.5;
        Material coverMaterial = Material.matchMaterial(plugin.getConfig().getString("table.cover-material", "GRAY_CONCRETE"));
        if (coverMaterial == null || !coverMaterial.isBlock()) coverMaterial = Material.GRAY_CONCRETE;
        Location loc = board.cellCenter(plugin, row, col, 0);
        float fw = (float) w;
        final Material material = coverMaterial;
        final float fh = (float) h;
        BlockDisplay cover = world.spawn(loc, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f(-fw / 2f, 0f, -fw / 2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f(fw, fh, fw),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setShadowRadius(0f);
        });
        covers[row][col] = cover;
    }

    /**
     * 生成一个平铺在格子上的 TextDisplay（数字/旗/雷共用）。
     * 文字平面躺平、正面朝上，从棋盘正面方向可读。
     */
    private TextDisplay spawnFlatText(int row, int col, double hover, String content, float scale) {
        return spawnFlat(board.cellCenter(plugin, row, col, hover), content, scale);
    }

    /**
     * 在指定位置生成平铺的 TextDisplay（格子文字与顶部信息条共用）。
     * 锚点校准（内置，随棋盘朝向旋转，对所有朝向生效）：
     * TextDisplay 文字自锚点向"上方"延伸，平铺后视觉中心偏向棋盘远端，
     * 因此向玩家方向平移约半个字高，使文字居中于目标位置。
     */
    private TextDisplay spawnFlat(Location loc, String content, float scale) {
        World world = board.world();
        if (world == null) return null;
        double[] facing = board.textFacing();
        double calib = 0.156 * scale;
        loc.add(facing[0] * calib + plugin.getConfig().getDouble("table.text-offset-x", 0),
                plugin.getConfig().getDouble("table.text-offset-y", 0),
                facing[1] * calib + plugin.getConfig().getDouble("table.text-offset-z", 0));
        loc.setYaw(board.textYaw());
        loc.setPitch(0f);
        return world.spawn(loc, TextDisplay.class, disp -> {
            disp.setText(content);
            disp.setBillboard(Display.Billboard.FIXED);
            disp.setAlignment(TextDisplay.TextAlignment.CENTER);
            disp.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            disp.setShadowed(false);
            disp.setSeeThrough(false);
            disp.setPersistent(false);
            Transformation t = new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f((float) (-Math.PI / 2), 1f, 0f, 0f),
                    new Vector3f(scale, scale, scale),
                    new AxisAngle4f(0f, 0f, 0f, 1f));
            disp.setTransformation(t);
        });
    }

    /** 翻开的数字（1-8 才显示，0 留空）。 */
    private void spawnNumber(int row, int col) {
        int n = numbers[row][col];
        if (n <= 0) return;
        double scale = plugin.getConfig().getDouble("table.number-scale", 0.45);
        double hover = plugin.getConfig().getDouble("table.number-hover", 0.01);
        String color = plugin.getConfig().getString("table.number-colors." + n, "&#333333");
        texts[row][col] = spawnFlatText(row, col, hover, Text.color(color) + n, (float) scale);
    }

    /** 插旗（悬浮在盖板上方）。 */
    private void spawnFlag(int row, int col) {
        double scale = plugin.getConfig().getDouble("table.symbol-scale", 0.5);
        double coverTop = plugin.getConfig().getDouble("table.cover-height", 0.025);
        double hover = plugin.getConfig().getDouble("table.flag-hover", coverTop + 0.012);
        String text = plugin.getConfig().getString("table.flag-text", "⚑");
        String color = plugin.getConfig().getString("table.flag-color", "&#FF3D3D");
        texts[row][col] = spawnFlatText(row, col, hover, Text.color(color) + text, (float) scale);
    }

    /** 雷（踩雷后展示；exploded 为踩中的那颗，红色）。 */
    private void spawnMine(int row, int col, boolean explodedThis) {
        double scale = plugin.getConfig().getDouble("table.symbol-scale", 0.5);
        double hover = plugin.getConfig().getDouble("table.number-hover", 0.01);
        String text = plugin.getConfig().getString("table.mine-text", "✹");
        String color = explodedThis
                ? plugin.getConfig().getString("table.exploded-color", "&#FF2222")
                : plugin.getConfig().getString("table.mine-color", "&#1A1A1A");
        texts[row][col] = spawnFlatText(row, col, hover, Text.color(color) + text, (float) scale);
    }

    private void removeCover(int row, int col) {
        if (covers[row][col] != null) {
            BlockDisplay cover = covers[row][col];
            chordHintVersions.remove(cover.getUniqueId());
            cover.remove();
            covers[row][col] = null;
        }
    }

    private void removeText(int row, int col) {
        if (texts[row][col] != null) {
            texts[row][col].remove();
            texts[row][col] = null;
        }
    }

    private void clearCellDisplays() {
        chordHintVersions.clear();
        int size = board.getSize();
        if (covers != null) {
            for (int r = 0; r < size && r < covers.length; r++) {
                for (int c = 0; c < size && c < covers[r].length; c++) {
                    removeCover(r, c);
                }
            }
        }
        if (texts != null) {
            for (int r = 0; r < size && r < texts.length; r++) {
                for (int c = 0; c < size && c < texts[r].length; c++) {
                    removeText(r, c);
                }
            }
        }
        covers = null;
        texts = null;
    }

    // ==================== 顶部信息条 ====================

    /** 生成顶部信息条显示：中间笑脸（带盖板）、左侧剩余雷数、右侧计时（红色，与盘内数字同样式）。 */
    private void spawnHeaderDisplays() {
        removeHeaderDisplays();
        World world = board.world();
        if (world == null) return;
        // 笑脸盖板：与未翻开的雷格盖板同样式，emoji 浮在盖板上方（类似盖子上有旗帜）
        double cell = board.cellSize(plugin);
        double lineWidth = Math.max(0.004, plugin.getConfig().getDouble("table.line-width", 0.01) * 2);
        double coverW = Math.max(0.02, cell - lineWidth);
        double coverH = plugin.getConfig().getDouble("table.cover-height", 0.025);
        if (coverH < 0.005) coverH = 0.025;
        if (coverH > 0.5) coverH = 0.5;
        Material coverMaterial = Material.matchMaterial(plugin.getConfig().getString("table.cover-material", "GRAY_CONCRETE"));
        if (coverMaterial == null || !coverMaterial.isBlock()) coverMaterial = Material.GRAY_CONCRETE;
        Location coverLoc = board.headerCenter(plugin, 0, 0);
        float fw = (float) coverW;
        final Material material = coverMaterial;
        final float fh = (float) coverH;
        faceCover = world.spawn(coverLoc, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f(-fw / 2f, 0f, -fw / 2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f(fw, fh, fw),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setShadowRadius(0f);
        });
        // 笑脸浮在盖板上方
        double faceHover = plugin.getConfig().getDouble("table.face-hover", 0.012);
        double faceScale = plugin.getConfig().getDouble("table.symbol-scale", 0.33);
        faceDisplay = spawnFlat(board.headerCenter(plugin, 0, coverH + faceHover), faceText(), (float) faceScale);
        // 雷数（玩家视角左侧 = 布局 +X）与计时（右侧 = 布局 -X）：从两端向中间各收 2 格
        double numScale = plugin.getConfig().getDouble("table.number-scale", 0.30);
        double numHover = plugin.getConfig().getDouble("table.number-hover", 0.007);
        double edgeX = board.tableWidth(plugin) / 2.0 - 0.07 - cell * 2.0;
        String color = Text.color(plugin.getConfig().getString("table.header-color", "&#FF3D3D"));
        minesDisplay = spawnFlat(board.headerCenter(plugin, edgeX, numHover), color + remainingMines(), (float) numScale);
        timeDisplay = spawnFlat(board.headerCenter(plugin, -edgeX, numHover), color + elapsedSeconds(), (float) numScale);
    }

    private void removeHeaderDisplays() {
        if (faceCover != null) { faceCover.remove(); faceCover = null; }
        if (faceDisplay != null) { faceDisplay.remove(); faceDisplay = null; }
        if (minesDisplay != null) { minesDisplay.remove(); minesDisplay = null; }
        if (timeDisplay != null) { timeDisplay.remove(); timeDisplay = null; }
    }

    /** 笑脸当前应显示的内容（☺ 进行中 / ☻ 胜利 / ☠ 踩雷，符号与颜色可在配置中修改）。 */
    private String faceText() {
        String text;
        String color;
        switch (outcome) {
            case WIN -> {
                text = plugin.getConfig().getString("table.face-won-text", "☻");
                color = plugin.getConfig().getString("table.face-won-color", "&#23A559");
            }
            case LOSE -> {
                text = plugin.getConfig().getString("table.face-lost-text", "☠");
                color = plugin.getConfig().getString("table.face-lost-color", "&#FF3D3D");
            }
            default -> {
                text = plugin.getConfig().getString("table.face-playing-text", "☺");
                color = plugin.getConfig().getString("table.face-playing-color", "&#FFD700");
            }
        }
        return Text.color(color) + text;
    }

    private void updateFaceDisplay() {
        if (faceDisplay != null && faceDisplay.isValid()) faceDisplay.setText(faceText());
    }

    private void updateMinesDisplay() {
        if (minesDisplay != null && minesDisplay.isValid()) {
            String color = Text.color(plugin.getConfig().getString("table.header-color", "&#FF3D3D"));
            minesDisplay.setText(color + remainingMines());
        }
    }

    private void updateTimeDisplay() {
        if (timeDisplay != null && timeDisplay.isValid()) {
            String color = Text.color(plugin.getConfig().getString("table.header-color", "&#FF3D3D"));
            timeDisplay.setText(color + elapsedSeconds());
        }
    }

    /** 胜利烟花：棋盘正上方 2 格处立即爆炸，伤害由 BoardListener 取消。 */
    private void spawnFirework() {
        if (!plugin.getConfig().getBoolean("game.win-firework", true)) return;
        World world = board.world();
        if (world == null) return;
        Location loc = new Location(world, board.getCx() + 0.5, board.groundY() + 2.0, board.getCz() + 0.5);
        Firework firework = world.spawn(loc, Firework.class, fw -> {
            FireworkMeta meta = fw.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL_LARGE)
                    .withColor(Color.ORANGE, Color.YELLOW, Color.WHITE)
                    .flicker(true)
                    .trail(true)
                    .build());
            meta.setPower(0); // 立即升空爆炸
            fw.setFireworkMeta(meta);
            fw.setPersistent(false);
            fw.setShotAtAngle(false);
        });
        fireworks.add(firework.getUniqueId());
        // 烟花寿命极短，10 秒后清理跟踪记录防泄漏
        final UUID id = firework.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> fireworks.remove(id), 200L);
    }

    /** 烟花实体是否为本棋盘胜利时生成的（免伤害判定）。 */
    public boolean ownsFirework(UUID entityId) {
        return entityId != null && fireworks.contains(entityId);
    }

    /** 在棋盘处向附近所有玩家播放音效（踩雷爆炸声等）。 */
    private void playSoundNearby(String sound) {
        if (sound == null || sound.isBlank()) return;
        World world = board.world();
        if (world == null) return;
        Location center = new Location(world, board.getCx() + 0.5, board.groundY(), board.getCz() + 0.5);
        world.playSound(center, sound, 1.5f, 1f);
    }

    // ==================== 悬浮字 ====================

    /** 按对局状态刷新棋盘上方悬浮字。 */
    public void updateHologram() {
        String raw;
        if (state == State.PLAYING) {
            raw = Text.format(plugin.raw("hologram.playing"),
                    "%player%", ownerName == null ? "?" : ownerName);
        } else if (outcome == Outcome.WIN) {
            raw = Text.format(plugin.raw("hologram.won"),
                    "%player%", ownerName == null ? "?" : ownerName,
                    "%time%", Text.duration(elapsedMs()));
        } else if (outcome == Outcome.LOSE) {
            raw = Text.format(plugin.raw("hologram.lost"),
                    "%player%", ownerName == null ? "?" : ownerName,
                    "%time%", Text.duration(elapsedMs()));
        } else {
            raw = plugin.raw("hologram.no-game");
        }
        board.updateHologram(raw);
    }

    /** 热重载后按当前棋局状态重建全部格子显示（盖板/数字/旗/雷）。 */
    public void rebuildVisuals() {
        if (mines == null) {
            initVisuals();
            return;
        }
        if (board.world() == null) {
            clearCellDisplays();
            removeHeaderDisplays();
            return;
        }
        chordHintVersions.clear();
        int size = board.getSize();
        // 先记录旧实体再重建，避免重建中途引用被覆盖
        List<org.bukkit.entity.Entity> old = new ArrayList<>();
        if (covers != null) {
            for (int r = 0; r < covers.length; r++) {
                for (int c = 0; c < covers[r].length; c++) {
                    if (covers[r][c] != null) old.add(covers[r][c]);
                }
            }
        }
        if (texts != null) {
            for (int r = 0; r < texts.length; r++) {
                for (int c = 0; c < texts[r].length; c++) {
                    if (texts[r][c] != null) old.add(texts[r][c]);
                }
            }
        }
        if (faceCover != null) old.add(faceCover);
        if (faceDisplay != null) old.add(faceDisplay);
        if (minesDisplay != null) old.add(minesDisplay);
        if (timeDisplay != null) old.add(timeDisplay);
        covers = new BlockDisplay[size][size];
        texts = new TextDisplay[size][size];
        faceCover = null;
        faceDisplay = null;
        minesDisplay = null;
        timeDisplay = null;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (revealed[r][c] && !mines[r][c]) {
                    spawnNumber(r, c);
                } else if (outcome == Outcome.LOSE && mines[r][c]) {
                    spawnMine(r, c, exploded != null && exploded[0] == r && exploded[1] == c);
                } else {
                    spawnCover(r, c);
                    if (flagged[r][c]) spawnFlag(r, c);
                }
            }
        }
        spawnHeaderDisplays();
        for (org.bukkit.entity.Entity entity : old) {
            if (entity.isValid()) entity.remove();
        }
        updateHologram();
    }

    // ==================== 持久化 ====================
    // 只保存棋盘内容（雷区/旗/已开格）供重启后残局展示；
    // 归属与闲置时间不记录：重启恢复的残局一律为"无对局"，本人也无法继续。

    /** 棋盘内容是否值得落盘（进行中/已分胜负或已布雷的残局）。 */
    public boolean hasSaveData() {
        return state == State.PLAYING || isFinished()
                || (mines != null && minesPlaced);
    }

    /** 把棋盘内容写入配置节点（games.yml 由 GameManager 定期落盘）。 */
    public void saveTo(ConfigurationSection section) {
        if (mines == null) return;
        section.set("owner-name", ownerName == null ? "" : ownerName);
        section.set("outcome", outcome.name());
        section.set("mines-placed", minesPlaced);
        section.set("mine-count", gameMineCount);
        List<String> mineList = new ArrayList<>();
        List<String> flagList = new ArrayList<>();
        List<String> revealList = new ArrayList<>();
        int size = board.getSize();
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (mines[r][c]) mineList.add(r + "," + c);
                if (flagged[r][c]) flagList.add(r + "," + c);
                if (revealed[r][c]) revealList.add(r + "," + c);
            }
        }
        section.set("mines", mineList);
        section.set("flags", flagList);
        section.set("revealed", revealList);
        if (exploded != null) section.set("exploded", exploded[0] + "," + exploded[1]);
    }

    /** 从配置节点恢复残局：只重建棋盘内容与展示，状态一律为无对局（不可继续）。 */
    public void restoreFrom(ConfigurationSection section) {
        int size = board.getSize();
        initVisuals();
        owner = null; // 重启后不记录归属，残局不可继续
        String ownerStr = section.getString("owner-name", "");
        ownerName = (ownerStr == null || ownerStr.isEmpty()) ? null : ownerStr;
        try {
            outcome = Outcome.valueOf(section.getString("outcome", "NONE"));
        } catch (IllegalArgumentException e) {
            outcome = Outcome.NONE;
        }
        minesPlaced = section.getBoolean("mines-placed", false);
        gameMineCount = Math.max(1, Math.min(section.getInt("mine-count", configuredMineCount()), size * size - 9));
        int restoredMines = 0;
        for (String line : section.getStringList("mines")) {
            int[] pos = parse(line, size);
            if (pos != null && !mines[pos[0]][pos[1]]) {
                mines[pos[0]][pos[1]] = true;
                restoredMines++;
            }
        }
        if (restoredMines > 0) {
            gameMineCount = restoredMines;
            minesPlaced = true;
        }
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                numbers[r][c] = mines[r][c] ? -1 : countNeighbors(r, c);
            }
        }
        for (String line : section.getStringList("flags")) {
            int[] pos = parse(line, size);
            if (pos != null && !revealed[pos[0]][pos[1]] && !flagged[pos[0]][pos[1]]) {
                flagged[pos[0]][pos[1]] = true;
            }
        }
        flagCount = 0;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (flagged[r][c] && !revealed[r][c]) flagCount++;
            }
        }
        revealedCount = 0;
        for (String line : section.getStringList("revealed")) {
            int[] pos = parse(line, size);
            if (pos == null || revealed[pos[0]][pos[1]]) continue;
            revealed[pos[0]][pos[1]] = true;
            revealedCount++;
        }
        String explodedStr = section.getString("exploded", "");
        if (explodedStr != null && !explodedStr.isEmpty()) {
            int[] pos = parse(explodedStr, size);
            if (pos != null) exploded = pos;
        }
        rebuildVisuals();
        state = State.IDLE; // 重启恢复的残局一律不可继续，只能开新游戏
        updateHologram();   // 显示默认"无对局"文案
    }

    private int[] parse(String line, int size) {
        String[] parts = line.split(",");
        if (parts.length != 2) return null;
        try {
            int r = Integer.parseInt(parts[0].trim());
            int c = Integer.parseInt(parts[1].trim());
            if (r < 0 || r >= size || c < 0 || c >= size) return null;
            return new int[]{r, c};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void playSound(Player player, String sound) {
        if (sound == null || sound.isBlank() || sound.isEmpty()) return;
        player.playSound(player.getLocation(), sound, 1f, 1f);
    }
}
