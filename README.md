# 云栖扫雷Neo YunqiSweepNeo

站立点击版的 16×16 扫雷小游戏。与「云栖扫雷」不同，不需要入座，直接对着棋盘点击操作；棋盘同样是实体拼装，不占用真实方块。

![功能截图](images/img1.png)

## 主要功能

- **点击操作**：
  - **左键**棋盘格：翻开（在数字格上为和弦开圈）
  - **右键**棋盘格：插旗 / 拔旗（数字格上同样和弦开圈）
- **开局方式**：右键闲置棋盘打开菜单 → 新游戏。
- **占位与超时**：
  - 局主长时间无操作（`hijack-after-seconds`）后，其他人右键可强行开新局
  - 无操作超过 `abandon-after-seconds` 棋局自动作废
- **顶部信息条**：笑脸状态、剩余雷数、计时一目了然。
- **实体棋盘**：底盘 + 格线 + 256 块盖板 + 平铺 TextDisplay 数字，材质与配色可配置。
- **战绩与排行**：记录胜负与用时。
- **重启重建**：重启后按 `boards.yml` 重建棋盘与残局（仅展示）。

## 命令

主命令 `/saoleineo`（别名 `/sweepneo`、`/msneo`）：

| 子命令 | 说明 |
|---|---|
| `create` | 创建棋盘 |
| `delete` | 删除棋盘 |
| `list` | 列出棋盘 |
| `stats [玩家]` | 查看战绩 |
| `top` | 查看排行 |
| `reload` | 重载配置 |

## 权限

- `sweepneo.admin`：管理棋盘（默认 OP）
- `sweepneo.use`：游玩（默认所有玩家）
- `sweepneo.stats`：查看战绩（默认所有玩家）

## 配置

`config.yml` 包含 `table.*` 外观参数（底盘/格线/盖板材质、格子尺寸、数字颜色、旗/雷符号、顶部信息条颜色与笑脸符号）以及占位、超时等游戏参数，颜色支持 `&` 与 `&#RRGGBB`。

## 构建

`build.ps1` 使用本机 JDK 与本地 Paper 26.2 服务器的 `libraries` 离线编译（`javac --release 21`），产物为根目录的 `YunqiSweepNeo-<版本>.jar`。服务器目录按 `-ServerRoot` 参数 → `build.local.ps1` → 环境变量 `YUNQI_SERVER_ROOT` → 逐级向上查找 `libraries` 的顺序确定。

## 许可证

本项目基于 [MIT 许可证](LICENSE) 开源。

