# YinwuVaultFix · 试炼宝库重复开启

[下载 1.2.1 版](https://github.com/YinwuPotato/YinwuVaultFix/releases/latest) · Canvas 26.4.1 · [LGPL-3.0](LICENSE)

允许玩家使用新钥匙再次开启同一座普通或不祥宝库。插件会清理已获奖玩家记录，保留原有钥匙消耗与宝库战利品表。还可修复存档回滚造成的异常冷却，并按需增加不祥试炼刷怪笼的奖励。

## 1.2.1 更新

- 各区域可同时更新宝库待清理标记。清扫按时间戳删除过期记录，避免删掉刚更新的标记。
- 超过 60 秒的标记失效，产出阶段仍只记录标记。清扫间隔为 30 秒，减少连续点击时重复遍历全部记录的开销。
- 同一日志键在 30 秒内最多输出一次。关闭调试或触发限流时，跳过详细调试信息的计算。

## 1. 安装

1. 备份世界并停服，移出旧版 JAR。
2. 将 `yinwu-vaultfix-1.2.1.jar` 放进 Canvas 后端的 `plugins/` 并重启。
3. 配置文件位于 `plugins/YinwuVaultFix/config.yml`。默认开放给全服，限制范围时需设置 `permission` 并检查权限插件中的实际授权。

## 2. 插件怎么做的

### 状态机（原版四态循环）

```
ACTIVE ──插钥匙成功──→ EJECTING ──玩家拿走奖励──→ INACTIVE ──有资格玩家靠近──→ ACTIVE
                                                        ↑
                            注意：产出流程【必须】经过 EJECTING→INACTIVE
```

### 三条处理路径

| 时机 | 状态 | 动作 |
|---|---|---|
| 右键宝库（`PlayerInteractEvent`） | `ACTIVE` 或 **`INACTIVE`** | 清除符合权限条件的获奖记录；`auto-unfreeze` 开启时顺带解冻 |
| 右键宝库 | `EJECTING` / `UNLOCKING` | **只记「待清理」标记，绝不动数据** |
| 状态变化（`VaultChangeStateEvent`） | 新状态离开产出态 | 仅处理 60 秒内记下的「待清理」标记 |
| 状态变化 | `ACTIVE → INACTIVE` | `keep-active` 为 true 时**取消**这次转变（只拦这一种） |
| 区块加载（`ChunkLoadEvent`） | — | `auto-unfreeze` 开启时解冻该区块内的宝库与试炼刷怪笼 |

**`INACTIVE` 也必须清**——这一点很反直觉但很关键：宝库变暗的原因就是"4 格内没有还没领过的玩家"，玩家在黑名单里就永远没资格、永远暗着，于是**怎么点都没反应**。清掉之后玩家恢复资格，原版 ticker 下一 tick 就会自己点亮它。

### `keep-active` 只拦「空闲 ACTIVE → INACTIVE」

必须放行 `ACTIVE→EJECTING→UNLOCKING→INACTIVE` 这条正常产出循环，否则动画会卡死。所以只拦"空闲时变暗"这一种。

**不变的部分**：钥匙照样每次消耗（一次开箱一把钥匙）、战利品表不动、宝库外观/位置不动、不祥之兆要求不动。变的是"你已经领过了"这条限制没了。

### 自动解冻（1.1.0）

世界被拷贝/回滚后，方块实体里存的是**旧世界更高的绝对游戏刻**，这类实体永远等不到那个时刻，表现为宝库**长冷却 / 永远暗着**。插件在区块加载时逐区块扫一遍，把"冻结"的宝库与试炼刷怪笼按需把 `nextStateUpdateTime` 归零。

## 3. 不祥试炼刷怪笼额外奖励

从 `1.2.0` 起，可在玩家喝下不祥之瓶时记录等级，刷怪笼进入发放奖励阶段后按参与人数和配置倍率计算额外奖励。此功能默认关闭，使用 Canvas 内部接口，独立于宝库重复开启功能。

- `spawner-reward-multiplier.enabled` 控制是否启动额外奖励监听。
- `spawner-reward-multiplier.by-level` 默认值为 `[1, 2, 2, 2, 3]`。当前实现用瓶子等级直接作为数组下标，索引 0 预留，越界使用最后一档。因此默认表在启用后，I 至 III 级对应 2 倍，IV 与 V 级对应 3 倍。未记录等级时按 1 倍处理。
- 变更倍率设置后需要完整重启。`/vaultfix reload` 只重读配置，不会重新注册倍率监听器。

## 4. 宝库配置（`plugins\YinwuVaultFix\config.yml`）

| 键 | 默认 | 说明 |
|---|---|---|
| `vault-types` | `both` | `both` = 普通 + 不祥；`normal` = 只普通；`ominous` = 只不祥。无法识别的值会警告并按 `both` 处理 |
| `keep-active` | `true` | 取消「空闲 `ACTIVE → INACTIVE`」转变，宝库不变暗、随时可开。**绝不拦产出循环里的 `→INACTIVE`** |
| `permission` | 空 | 留空 = 所有玩家都享受；填 `yinwu.vaultfix.use` = 只给有该权限的玩家（LuckPerms 授权即可） |
| `debug` | `false` | 点击 / 待清理 / 拦下 的详细日志（已限流：每键 30 秒一条） |
| `auto-unfreeze` | `true` | 区块加载时自动解冻被冻结的宝库与试炼刷怪笼 |
| `unfreeze-threshold-ticks` | `37200` | 判定"冻结"的游戏刻阈值（37200 刻 = 31 分钟） |

### ⚠️ 两个已废弃的键

如果你从旧版本升级过来，配置里可能还留着这两个键——**它们已失效，代码会打印警告并忽略**：

| 废弃键 | 为何废弃 |
|---|---|
| `force-active-on-click` | 点击时硬把 blockstate 拨成 `ACTIVE`。会骗过状态检查，但方块实体还在 EJECTING/UNLOCKING 循环里 → **钥匙被消耗、宝库不给奖励**（1.0.0 的 bug，实测连吞 5 把）。改用 `keep-active` |
| `clear-on-state-change` | 在产出过程中清黑名单会扰乱原版流程 → **第一次能开，之后永远开不出东西且钥匙不扣**（1.0.1）。现在固定为「等产出结束后清空全部」 |

---

## 5. 命令

| 命令 | 说明 | 权限 | 默认 |
|---|---|---|---|
| `/vaultfix inspect` | 对着宝库执行：类型 / 状态 / 黑名单人数+UUID / 在场玩家 / 钥匙 / 展示位物品 / 战利品表 / 下次状态更新 / 试 roll 一次（只读）/ 待清理标记。**报告同时写进服务端日志** | `yinwu.vaultfix.admin` | OP |
| `/vaultfix reload` | 重载配置 | `yinwu.vaultfix.admin` | OP |
| `/vaultfix unfreeze` | 扫描你所在世界的已加载区块，解冻所有被冻结的宝库（长冷却/永远暗着）。只能由玩家执行 | `yinwu.vaultfix.admin` | OP |

别名：`/vf`

> `config.yml` 里的 `permission` 与命令权限 `yinwu.vaultfix.admin` 是**两回事**：前者控制"谁能享受黑名单失效"，后者控制"谁能用管理命令"。

---

## 6. 验证与回滚

1. 右键宝库前，用 `/vaultfix inspect` 查看状态及已获奖名单。使用一把匹配的钥匙，等待宝库发放完奖励。
2. 使用第二把钥匙尝试再次打开相同宝库。若宝库处于暗态，先等待原版状态更新再试。
3. 若复制或回滚世界后出现异常长的冷却时间，执行 `/vaultfix unfreeze` 并查看日志。

设置 `permission` 后，名单清理只针对在线且有权限的玩家。`yinwu.vaultfix.use` 默认为所有人，按组开放时需撤销其他玩家的默认授权。

移除插件并重启即可停止清理。已清除的获奖记录不会由卸载操作恢复。

## 7. 历史问题与状态转换

| 版本 | 当时的做法 | 现象 | 根因 |
|---|---|---|---|
| 1.0.0 | 点击时**硬把 blockstate 拨成 ACTIVE** | **连续 5 把钥匙被吞、宝库不吐奖励** | 骗过了 `canEjectReward`，但方块实体还在 EJECTING/UNLOCKING 循环里 |
| 1.0.1 | **产出过程中就清黑名单** | 第一次能开，之后**永远**开不出东西（钥匙不扣） | 在 EJECTING/UNLOCKING 里改宝库数据，扰乱了原版产出流程 |
| 1.0.3 | 拦下**所有** `→INACTIVE` 转变 | 宝库**永远卡在 EJECTING**（实测 1 分钟以上） | `EJECTING→INACTIVE` 是产出循环的必经之路，拦掉就卡死 |
| 1.0.4 | 只处理 ACTIVE 与产出中，**漏了 INACTIVE** | 暗着的宝库**怎么点都没反应** | 玩家在黑名单里 → 永远没资格 → 宝库永远暗 → 点击被"不处理" |

## 从源码构建

使用 JDK 25，在项目根目录打开 Windows 命令提示符。示例中 `%USERPROFILE%\Minecraft\Van` 是已启动过的 Canvas 服务端目录，需包含 `libraries` 和 `versions`。请将路径替换为自己的目录。

```bat
set "YINWU_SERVER_ROOT=%USERPROFILE%\Minecraft"
build-javac.bat
```

构建脚本读取 Canvas API、服务端 JAR 和依赖库，使用 `javac --release 21` 编译，生成 `yinwu-vaultfix-1.2.1.jar`。请使用与目标服务端匹配的依赖版本。

## 许可证

详见 [LICENSE](LICENSE)。
