# 尖塔联机独立模组

目标：让《杀戮尖塔1》的原版内容支持 2–4 人合作，联机设计参照固定版本《杀戮尖塔2》。这是独立项目，不依赖 Together in Spire，也不包含它的代码。

**当前版本（0.1.0-dev，制品 SHA-256 `0de35069...`）已完成向《杀戮尖塔 2》（`sts2.xml`）原生联机架构的全面对齐迁移**：
- **100% 原生 1 代局外 Screen 适配（零手抄局外规则与自绘小地图）**：
  - 通过 SpirePatch 直接接管 1 代原版真实地牢（`Exordium`/`TheCity`/`TheBeyond`/`TheEnding`）与局外界面——`DungeonMapScreen`（含原版 7 列羊皮纸地图与队友金色投票角标 `[A]`/`[B]`）、`NeowRoom`、`ShopScreen`、`CampfireUI`（含 Recall 红钥匙）、`TreasureRoom` / `TreasureRoomBoss`（含蓝钥匙）、`AbstractEvent` 与 `CombatRewardScreen`（含燃烧精英绿钥匙），玩家玩到的是 100% 原版美术与全量原版局外遗物/事件逻辑。
  - `NativeSaveIsolationPatch` 完整拦截 `SaveAndContinue`（`save` / `deleteSave` / `saveExistsAndNotCorrupted`），联机状态由独立带 SHA-256 防篡改校验的 `NativeCoopSave` 管理，绝不触碰原版单人存档。
- **严格对齐 2 代的两层 RNG 与开战前同步窗口**：
  - **两层 RNG 拆分**：`RunRngSet`（全局共享、跨场次连续推进，映射至 `mapRng` / `monsterRng` / `monsterHpRng` / `aiRng` / `shuffleRng` / `cardRandomRng` / 战内 `miscRng` / 战内 `potionRng`）+ 每玩家独立的 `PlayerRngSet`（映射至 `cardRng` / `potionRng` / `merchantRng` / `relicRng` / `treasureRng` / `eventRng` / 局外 `miscRng` 及保底修正值），确保各玩家在原版商店/奖励/宝箱/事件中独立操作互不干扰，同时共享地图与怪物池逐字节一致。
  - **开战前同步窗口（`CombatStateSynchronizer` + `NativeRunRelay`）**：进入原版 `MonsterRoom` / `MonsterRoomElite` / `MonsterRoomBoss` 时由 `NativeCombatBridgePatch` 自动拦截，进入 `SyncPlayerData` + 房主门控 `SyncRng` 同步窗口（支持早到缓冲、变异锁与断线解锁），随后以全员一致快照与连续 `RunRngSet` 启动多队列确定性战斗（`PlayerActionQueues` + `PlayerQueueDriver` + `ResumableVanillaCombatAdapter`，复用原版角色/怪物/手牌渲染管线），战后自动写回 `AbstractDungeon.player`（含血量、金币、遗物 counter、牌组永久变化、药水）并无缝弹出原版 `CombatRewardScreen`。
  - **全员准备屏障与第 4 层全员三钥匙规则**：`ProceedButton` 接入全员 Ready 屏障（提前点击者显示 `Wait (1/2)`，全员就绪后同步打开地图或切幕）；原生 Act 3 Boss 出口与顶部队友状态条严格执行**全员各自集齐红/蓝/绿三把钥匙**才解锁第 4 幕（`TheEnding`），A20 自动衔接第 3 幕双 Boss 连战。

**如何使用（通过 ModTheSpire 加载）：**
1. 将 `dist/SpireCoop-0.1.0-dev.jar` 放入 ModTheSpire 的 `mods/` 目录，与 `BaseMod` 一同勾选启动原版《杀戮尖塔 1》。
2. 进入游戏主菜单后，点击右下角 **CO-OP MULTIPLAYER [F7]** 按钮（或按 `F7`）打开原生联机大厅：
   - **所有玩家**：先在顶部选择自己的角色（Ironclad / The Silent / Defect / Watcher）。
   - **房主（Player A）**：选择人数（2–4P）、进阶等级（A0–A20）与网络监听（LAN `0.0.0.0` / 本机 `127.0.0.1`），点击 **HOST NATIVE CO-OP**；`SPIRECOOP2|...` 邀请码会自动复制到剪贴板。
   - **队友（Player B/C/D）**：选择玩家槽位，点击 **Paste SPIRECOOP2 Invite** 粘贴邀请码并点击 **CONNECT & JOIN**；全员握手完成后自动进入 100% 原版 1 代地牢。
   - **局内操作**：共享地图上点击节点投票（金色 `[A]`/`[B]` 角标实时同步）；局外商店/篝火/宝箱/事件/奖励在原版界面自由操作，点击原版 `Proceed` 进入全员准备；战斗内使用 `1–0` 出牌、`F1–F5` 喝药、`Tab` 切目标、`E` 结束回合。

**自动化实机验收摘要（同一制品 `0de35069992e0c083c930170b4389f64d381764a81d2ebe8758abd6b02d423bd`）：**
- **纯 Java + 真实 TCP + 游戏 API 元数据 13 项全通**（见 `dist/build-report.json`）：含 `CombatStateSyncSelfTest`（37 项：两层 RNG 隔离与连续推进、全员三钥匙判定、`CombatStateSynchronizer` 早到缓冲/变异锁/房主门控释放 `SyncRng`/断线解锁、`NativeCoopSave` 防篡改校验）、`NativeRunRelaySelfTest`（真实 TCP 地图共识 + 2 轮 `CombatStateSynchronizer` + 嵌入多队列战斗）、既有 `Core`/`PlayerActionQueues`/`PlayerQueueDriver`/`CoopRun`/`RunRelay` 全部自测及 `GameApiSelfTest` 102/102。
- **全部 6 组隔离多进程真实 STS1 实机套件同一制品 100% 通过**：
  1. `native-sync-combat`（2 进程 + 2x 离线复放，21 个同步+战斗哈希，`dist/native-sync-combat.json`）：验证两场连续原版战斗（`Jaw Worm` → `Cultist`）间 `RunRngSet` 连续推进（`ai=1,shuffle=3` → `ai=3,shuffle=8`）、早到缓冲与房主门控 `SyncRng`、药水消耗写回及全员三钥匙状态切换。
  2. `native-map-sync`（2 进程，`dist/native-map-sync.json`，实拍 `dist/native-vanilla-map.png`）：验证 `SaveAndContinue` 零单人存档写入、双端生成逐字节一致原版 7 列地图（`b96469af8b306b0c`）、原版羊皮纸地图投票角标与分歧裁决同步进房。
  3. `native-rooms`（2 进程，`dist/native-rooms.json`，实拍 `dist/native-vanilla-shop.png` 与 `dist/native-vanilla-campfire.png`）：验证 `ProceedButton` 全员准备屏障、双端独立 `PlayerRngSet.shops()` 生成不同原版商店库存、原版篝火（含 `Rest` / `Smith` / `Recall` 红钥匙与左上原生三钥匙三角槽）、宝箱与原版事件（`GremlinMatchGame`）。
  4. `native-full-bridge`（2 进程，20 个同步+战斗哈希，`dist/native-full-bridge.json`，实拍 `dist/native-vanilla-rewards.png`）：验证完整端到端原生链路（原版地图投票 → 自动拦截真实 Floor 1 `MonsterRoom` → `CombatStateSynchronizer` → 多队列战斗胜出 → 写回 `AbstractDungeon.player` 与连续 `RunRngSet` → 自动弹出原版 `CombatRewardScreen` + 实机验证缺钥匙锁定 / 全员集齐解锁第 4 幕）。
  5. `vanilla-act4-heart`（2 进程 + 2x 离线复放，6 边界，`dist/multi-queue-combat-vanilla-act4-heart.json`）：500 项全量原版 ID + 336 卡牌类型 + **110 组 A0/A20 全原版遭遇活体实例化校验** + A20 腐化之心 + 尖塔之盾。
  6. `vanilla-splits-rebirth`（2 进程 + 2x 离线复放，7 边界，`dist/multi-queue-combat-vanilla-splits-rebirth.json`）：史莱姆老大动态分裂 + 觉醒者二阶段 300 HP 重生。
- **未验收边界（诚实声明）**：上述实机测试均为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；主菜单 `CoopMainMenuUI` 人工鼠标点选建房/加房、跨机局域网实连、长局 1–4 幕完整人工手玩通关（含事件内触发战斗与读档恢复实操）以及 Steam 房间匹配尚未进行人工实操验收。详细分层记录见 [开发状态](docs/milestones.md)，调度架构见 [独立玩家队列](docs/player-action-queues.md)。

## 已实现

- 房主接收命令并分配全局顺序；每名玩家自己的命令序号独立递增。
- 同一命令的精确重试不重复执行；冲突重试、跳号、错误会话被拒绝。
- 副本执行后生成 SHA-256 状态摘要；执行或状态序列化失败后停止继续执行。
- 协议版本、模组版本和内容摘要握手；输入长度、编码和玩家身份校验。
- 真实双客户端 TCP 回环、房主广播、校验和往返、序列化后离线回放测试。
- 一代诊断入口：F8 切换面板，F9 保存只读 JSON 快照。快照覆盖部分人物、卡牌、敌人和 RNG 字段，明确记录缺失字段。

## 当前验证边界

同步核心已有独立测试；自动化网络测试默认只绑定 `127.0.0.1`。实验性局域网脚本可以显式绑定本机 IPv4，但尚未跨机验证，没有 Steam 房间。诊断模组使用实际的游戏、ModTheSpire、BaseMod JAR 编译，并检查本地游戏 API 元数据。

隔离启动检查可以确认实际游戏执行到本模组的 PostInitialize；结果见 `dist/smoke-test-report.json`。F8/F9 实际操作与画面尚未验证。限定卡牌测试已实现玩家上下文、选牌暂停恢复和动作完成边界，但尚未覆盖通用战斗、多人地图和奖励、Steam 房间以及多人存档。诊断快照不是可恢复存档，也不是完整确定性状态。

真实卡牌测试使用铁甲战士和静默猎手的独立实例，三／四人场景重复这两种角色。测试调用痛击、打击、防御、生存者、燃烧、步法、刀刃之舞、刀刃和致命毒药的原版代码，覆盖力量／敏捷、满手溢出、消耗、洗牌、中毒、明确目标和死亡后的动作取消。多数场景使用指定手牌、无遗物，并按验证目的配置生命和敌人数。生存者打开原版手牌选择，由对应玩家延迟提交弃牌结果。测试入口仅在带独立目录标记的显式测试进程中启用，正常加载不创建测试角色。

新增 `starter` 和 `starter-victory` 场景使用两角色的完整原版初始牌组和起始遗物。开战命令经过同步，再逐玩家执行原版准备、洗牌、开战抽牌及遗物动作；铁甲开局五张、静默通过蛇之戒开局七张，后续回合各抽五张。战斗克隆映射到稳定的主牌组编号，所有牌堆验证不丢牌或重复牌。获胜时先复活倒下玩家，再调用其原版战后钩子；燃烧之血的六点治疗只作用于拥有者。它仍是隔离战斗测试，没有进入一般地图／奖励流程。

敌人全灭后，阵亡队友先以 1 HP 复活；全队阵亡则失败。复活时机依据本机固定二代版本核对，目前仅初始牌组场景接入已限定起始遗物的战后钩子。单个敌人死亡不会结束多敌人战斗，指向已死亡目标的迟到出牌会取消并保留能量和卡牌。

`ActionPump` 在游戏线程逐帧执行，网络线程只能提交数据。当前选择等待会阻塞后续动作，属于保守串行实现，并非二代完整的多队列调度。状态摘要仅覆盖封闭内容集；动画字段和随机 UUID 不纳入。格式、字段和差异定位工具见 [状态说明](docs/state-format.md)，不得将其当作全原版内容的完整状态序列化或可恢复存档。

## 构建与验证

需要 Java 8 JDK，或 Java 8 运行环境与兼容的 Eclipse ECJ 编译器。建议后续统一为 JDK 8。构建不会下载依赖、安装模组或修改游戏目录。

将 `local.settings.example.json` 复制为 `local.settings.json`，填写本机游戏与依赖路径。`javaHome` 指向 JDK 根目录。使用 ECJ 时可省略 `javaHome` 并添加 `ecjJar` 字段，`java` 必须已在 PATH 中。`workDir` 用于编译中间文件和测试。

在项目目录执行：

```powershell
.\scripts\build.ps1
```

仅验证独立同步核心和网络测试，不需要游戏依赖：

```powershell
.\scripts\build.ps1 -CoreOnly
```

脚本会运行核心测试、真实 TCP 测试，以及完整构建时的游戏 API 元数据检查。任一检查失败即停止。构建产物是 `dist/SpireCoop-0.1.0-dev.jar`，`dist/build-report.json` 记录依赖与产物摘要、验证项目和未实现能力。`-SkipTests` 仅用于开发排查，报告会明确标记跳过测试。

本机首次构建使用已安装的 Java 8 与 ECJ 3.14.0。外部 JDK 下载失败后改用已有编译器，未变更系统 Java 配置。

使用 PowerShell 7.4 或更新版本，还可以运行 `scripts/smoke-load.ps1`。它会把游戏 JAR、随附 JRE 和必要模组复制到 `workDir` 下的隔离运行目录，为测试子进程单独设置配置和临时目录，启动游戏直到本模组初始化，再关闭该测试进程。需要额外约 0.6 GB 空间；不会复制原存档。该检查会运行图形程序，但不操作界面。检测结果单独记录在 `dist/smoke-test-report.json`，不会将其当成多人战斗通过。

## 诊断模组的手动加载

隔离真实卡牌测试使用 `scripts/combat-test.ps1`，快速模式增加 `-FastMode`。报告分别保存到 `dist/combat-test-normal.json` 与 `dist/combat-test-fast.json`，记录制品哈希、逐动作状态摘要和断言。每次测试创建独立游戏副本并关闭自己的进程，不复制用户存档。测试会占用额外磁盘空间。

仅用于开发诊断，不是可玩联机版。将生成的 JAR 放进你选用的一代模组目录，通过 ModTheSpire 选择 BaseMod 和本模组。首次验证建议使用隔离的测试环境。

F8 显示开发面板，F9 采集当前可读状态。可通过 JVM 参数 `-Dspirecoop.logs=<目录>` 指定快照位置，默认在游戏工作目录的 `spirecoop-logs`。写入只发生在按下 F9 后，不自动上传。其他模组不会被禁用，但本项目不承诺兼容内容模组。

## 目录

`core` 是与游戏无关的排序、握手、去重和副本执行。`transport` 是有界 TCP 协议、战斗协调器与真实 socket 测试。`mod` 是一代入口、状态采集、角色上下文适配与受限战斗界面。`scripts` 提供可重复构建。架构依据与后续验收见 `docs/reference-map.md`、`docs/milestones.md`。

游戏文件、其他模组二进制、用户存档和二代反编译原文不会打包进本项目。

## 多进程网络与回放验证

运行 `scripts/network-combat-test.ps1`，会启动两个隔离游戏进程和一个本机协调进程。A 使用普通动画速度，B 使用快速模式；双方经 TCP 提交各自出牌、结束回合与选牌输入。每个完成点等待两端 SHA-256 一致后继续。九个动作覆盖两轮敌人行动，目标在测试中按轮次轮换，这只是测试规则，并非已完成二代完整目标选择逻辑。

随后运行 `scripts/replay-combat-test.ps1`，从该次网络日志读取真实输入，在另外一个隔离进程中新建角色回放两次。记录带制品和文件哈希；截断、额外帧、非法序号及状态不同会失败。默认场景报告见 `dist/network-combat-test.json` 和 `dist/combat-replay.json`；扩展场景以场景名为后缀。协调器支持 2–4 个参与端并等待全员摘要一致，没有公网房间、重连或一般奖励流程。

两个脚本都可传入 `-Fixture`，选择 `generated`、`overflow`、`poison`、`poison-kill`、`targets`、`fallen`、`defeat`、`retarget`、`party3`、`party4`、`party4choice`、`starter` 或 `starter-victory`。四人选牌场景验证 D 发起选择、所有参与端等待及随后继续共享回合。统一回归使用：

```powershell
.\scripts\regression-matrix.ps1 -IncludeFullBattle -ReusePassed
```

它覆盖十四种固定场景，以及指定手牌和完整初始牌组的两种完整限定战斗。只有制品、依赖与场景指纹、输入录像、回放摘要及所有参与端的原始状态文件均匹配时才复用已有结果；汇总写入 `dist/regression-matrix.json`。这是后台自动化验证，不包含人工输入或跨机验收。

## 可操作战斗原型

`scripts/play-local.ps1` 启动两个本机隔离窗口；Alt+Tab 切换窗口，点击手牌或按数字键出牌，E 结束回合。当前是固定双角色、限定原版卡牌的练习战斗，敌人 100 HP、每回合抽两张、无遗物与奖励，不是完整合作跑塔。胜利后窗口关闭，最长运行 30 分钟。鼠标与键盘事件入口已编写，但 computer-use 截图接口超时，实际人工输入尚未验证；本轮按用户要求只继续后台构建。

后台完整战斗验证使用 `scripts/network-combat-test.ps1 -SandboxAuto`；日志回放使用 `scripts/replay-combat-test.ps1 -Sandbox`，回放报告单独写入 `dist/combat-replay-sandbox.json`。自动操作使用同一网络控制器，真实角色、卡牌和敌人代码结算；已观察到两端 31 个动作、第 6 回合胜利。胜利检测尚未接入一般房间奖励流程。渲染截图见 `dist/sandbox-A-initial.png`、`dist/sandbox-A-final.png`。

上述两个命令都加 `-Fixture starter`，可验证完整初始牌组和起始遗物的后台自动战斗及回放。房主在全员握手后提交唯一开战命令，开战结算与全员摘要确认前禁止出牌；报告与截图使用 `-starter` 后缀。手动入口仍保留原有限定配置，尚未进行人工输入验收。

连接前校验游戏、BaseMod、ModTheSpire 和本模组的联合 SHA-256；回放同时校验制品和录制文件。正常游戏存档不会复制或改写。自动测试默认绑定本机 127.0.0.1；未提供 Steam 房间和断线重连。实验性跨机入口见下节。


## 实验性局域网入口（未实测）

房主运行 `scripts/host-lan.ps1 -Address <本机局域网IPv4>`，脚本生成本地 `dist/lan-invite.json` 并启动 A 端；队友拿到邀请文件后运行 `scripts/join-lan.ps1 -InviteFile <邀请文件路径>` 启动 B 端。双方需要自行安装相同版本游戏、BaseMod、ModTheSpire 和本模组，并分别配置 `local.settings.json`。脚本不会上传或自动发送邀请文件，也不会自动更改防火墙。

邀请文件包含一次性房间凭据。该原型使用未加密 TCP，只面向可信局域网开发测试，尚不适合公开网络。连接时验证联合依赖指纹，等待连接最长 15 分钟。此入口只进入上文限定战斗，不支持存档、奖励或跑塔；本轮只完成脚本语法检查及相同传输组件的回环测试，不能视为跨机连接通过。

## 复现与故障边界

网络输入队列有容量限制；握手读取限时 10 秒，写入由独立计时器在 2 秒内强制关闭阻塞连接。错误身份、未完成的选牌、状态分歧等会停止会话。敌人被击败时，已排序的迟到动作作为取消完成，双方继续确认队列后关闭连接。当前没有断线后自动继续，失败录像只用于排查。

JAR 条目使用固定排序和时间戳；此前完整回归检查点已验证相同编译器与依赖下两次独立编译的 SHA-256 相同，结果见 `dist/reproducibility.json`，引用时需核对具体制品。最新版本的重复编译检查待恢复后完成。自动战斗和手动测试报告分开保存，各次运行目录也保留独立报告，避免后续测试覆盖既有证据。本机 `workDir` 已迁至 `D:\Codex\spire-coop\work\spire-coop-builds`，新增测试副本存放在 D 盘；日志和状态文件不自动上传。

`scripts/prune-test-assets.ps1` 默认预览已结束测试中可重新复制的依赖文件；加 `-Apply` 才执行清理。它核对目录标记、成功收尾报告、进程状态及逐文件哈希，保留模组制品、日志、录像、状态和其他文件。可用 `-RunId` 限定指定测试，或用 `-WorkDir` 指定历史工作目录；不会递归删除整个目录。
