# 开发状态与验收

## 2026-12-25 实机问题修复与联机体验完善（当前可游玩版本）

基于双人实机试玩反馈完成全部 5 项联机战斗问题修复、全员敌怪效果（对齐 2 代）以及事件战斗/多幕地图 RNG/药水弹窗/退房清理等长局稳定性补齐，并在**同一最终制品**（`dist/SpireCoop-0.1.0-dev.jar` SHA-256：`9d98ad23c22c87a50c14328ad2edb77e9ca3c66ac92d9dd9b7dfb95f1cc84679`）上完成 13 项构建自检 + 全部 6 组隔离多进程真游戏回归：

- **战斗操作与显示修复**：全员并行发牌/补费消除客机等待延迟（含固定顺序确定性预洗牌）；实时同步能量球 `EnergyPanel`、抽/弃/消耗堆、顶栏与角色血条/护甲及 `EndTurnButton`；补齐鼠标拖拽/点击出牌、贝塞尔瞄准箭与选牌弹窗点击；双渲染通道防止前景木柱遮挡手牌，打开牌堆/地图/设置界面时自动隐藏底层手牌；按要求隐藏 `"-> ALL"` 头顶标识；新增左上角实时队友动作流与 `[CHOOSING]` 状态提示及能量球旋转动画。
- **敌怪全体生效（不重复怪物自身效果）**：动作级扇出覆盖伤害、失血、偷钱、全部 12 种怪物施加负面能力（含 `Vulnerable`/`Weakened`/`Frail`/`Surrounded`/`Constricted` 等）、状态/诅咒牌、灼伤升级、战前 `usePreBattleAction()` 与死亡触发 `SporeCloudPower`；心脏「死亡律动」与守护者「尖锐外壳」保持仅触发打牌者。新增 `validateAllPlayersEffectsRuntime()` 在真实 STS1 运行时实测 **10/10 项全通过**。
- **长局完整度与退房清理**：拦截 `AbstractEvent.enterCombat()` / `AbstractImageEvent.enterCombatFromImage()` 全部 `?` 房事件战斗；在 `generateMap()` 与 1–4 幕 `initializeBoss()` 前后同步 `RunRngSet`（`postCombatRunRng` 已实测记录 `map=102`）；补齐战后药水掉落（`addPotionToRewards()`）与第 1/2 幕 Boss 奖励界面；拦截战斗中 `PotionPopUp` 点击/瞄准投掷走 TCP 同步；领取奖励或篝火红钥匙即时广播 HUD；返回主菜单（`startOver` / `startOverButShowCredits`）自动停止会话与房主中继线程。
- **同制品 6/6 实机套件全绿**：`native-full-bridge.json`（28 哈希 + 10/10 全效果探针，实拍 `dist/native-vanilla-combat.png`）、`native-sync-combat.json`（22 哈希 + 2x 回放）、`native-map-sync.json`、`native-rooms.json`、`multi-queue-combat-vanilla-splits-rebirth.json`（7 边界 + 2x 回放）、`multi-queue-combat-vanilla-act4-heart.json`（6 边界 + 2x 回放）。
- **验证边界（诚实声明）**：以上均为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；主菜单 `F7` 建房/加房、鼠标拖拽出牌与药水弹窗交互、跨机局域网实连、事件房联机战斗与 1–4 幕长局人工通关待本次试玩检验。

## 2026-12-25 架构对齐迁移（STS2 原生联机架构 1–6 阶段全部完成）：两层 RNG、`CombatStateSynchronizer`、原生存档隔离、100% 原版 STS1 局外 Screen 适配与无缝战斗桥接

按用户指令暂停旧 `CoopRunState`/`CoopRunArena` 手写局外规则与自绘 UI 扩展，将整体架构严格对齐《杀戮尖塔 2》（`sts2.xml`），保留稳固的多队列战斗核心与全员集齐三把钥匙进第 4 层规则，分 6 个阶段逐步实现并逐阶段实机验证，最终在**同一最终制品**上完成全量 13 项构建自检 + 6 组隔离多进程真游戏回归：

- **第一阶段（两层 RNG 与 `CombatStateSynchronizer` 核心 + TCP 传输）**：
  - 新增 `RngCounter`、`RunRngSet`（全局共享、跨场次连续推进）、`PlayerRngSet`（每玩家独立 `rewardsCard`/`rewardsPotion`/`shops`/`relics`/`treasure`/`events`/`transformations` + 保底修正）、`PlayerSyncSnapshot`（含遗物 counter、瓶装卡与 `allPlayersHaveAllKeys()` 规则）、`CombatStateSynchronizer`（早到缓冲、变异锁、房主集齐全员 `SyncPlayerData` 后才释放 `SyncRng`、断线解锁）及 `NativeCoopSave`（带 SHA-256 防篡改校验的独立联机存档）。
  - 扩展 `RunWire` v5（`SYNC_PLAYER_DATA` / `SYNC_RNG` / `NATIVE_MAP_VOTE` / `NATIVE_MAP_COMMIT` / `NATIVE_ROOM_READY`）并新增独立协调器 `NativeRunRelay`（不破坏既有 `RunRelay` 与回归测试）。
- **第二阶段（`ResumableVanillaCombatAdapter` 接入连续 `RunRngSet` 与 `PlayerSyncSnapshot`）**：
  - 新增 `VanillaRngBridge` 双向映射 STS1 `AbstractDungeon.*Rng` 与 `AbstractPlayer`；`ResumableVanillaCombatAdapter` 新增从 `SyncedCombatSetup` 与原版 `MonsterHelper`/`MonsterGroup` 启动的原生构造器及战后 `exportRunRngSet()` / `exportPlayerSyncSnapshot()` 写回。
- **第三阶段（原生存档隔离 + 原生 `DungeonMapScreen` 共享地图投票同步）**：
  - 新增 `NativeSaveIsolationPatch` 完整拦截 `SaveAndContinue`（零单人存档写入）；新增 `NativeCoopSession` 与 `NativeMapSyncPatch`，在 `AbstractDungeon.generateSeeds()` 后绑定两层 RNG，拦截原版 `MapRoomNode` / `DungeonMap` 点击转为 TCP 投票并在原版羊皮纸地图上渲染金色 `[A]`/`[B]` 角标，共识后同步调用原生 `nextRoomTransitionStart()`。
- **第四阶段（原生局外房间 `PlayerRngSet` 生命周期 + `ProceedButton` 准备屏障 + 顶部队友 HUD）**：
  - 新增 `NativeRoomLifecyclePatch`：在 `ShopRoom`/`RestRoom`/`TreasureRoom`/`TreasureRoomBoss`/`EventRoom`/`NeowRoom`/`CombatRewardScreen` 进出前后自动切换并捕获本地 `PlayerRngSet`；拦截原生 `ProceedButton` 实现全员 Ready 屏障（并在 Act 3 Boss 出口强制校验 `allPlayersHaveAllKeys()` 决定是否开放 Act 4 `TheEnding` 及 A20 双 Boss）；在原版 `TopPanel` 左下方绘制简洁队友血量/金币/三钥匙状态条。
- **第五阶段（原生战斗房无缝桥接 + 战后原版 `CombatRewardScreen` + 强制开启三钥匙）**：
  - 新增 `NativeCombatBridge` 与 `NativeCombatBridgePatch`：在 `Settings.setFinalActAvailability` 强制联机开启三钥匙（确保新档篝火同样出现 `Recall` 红钥匙与左上三钥匙三角槽）；自动拦截 `MonsterRoom` / `MonsterRoomElite` / `MonsterRoomBoss` → 执行 `CombatStateSynchronizer` → 复用 `ResumableVanillaCombatAdapter.renderBattle` 渲染原版角色/怪物/手牌执行多队列确定性战斗 → 战后自动写回 `AbstractDungeon.player` 与连续 `RunRngSet` 并弹出原版 `CombatRewardScreen`。
- **第六阶段（原生主菜单入口与同包全量回归）**：
  - 更新 `CoopMainMenuUI` 为 STS2 原生联机大厅（支持各玩家独立选职业、2–4P、A0–A20、LAN 监听、`SPIRECOOP2|` 邀请码复制粘贴、全员连入后自动启动真原版地牢）。
- **同一最终制品全套验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`0de35069992e0c083c930170b4389f64d381764a81d2ebe8758abd6b02d423bd`）**：
  - **纯 Java + 真实 TCP + API 元数据 13 项全通**（`dist/build-report.json`）：Core 581、Queues 466、Driver 198、CoopRun 398、**CombatStateSyncSelfTest 37**、SchedulerSocket、SchedulerRelay、RunRelay（常规+重连）、**NativeRunRelaySelfTest**、Loopback 119、CombatRelay、SocketFrames、GameApiSelfTest 102/102。
  - **全部 6 组隔离多进程真实 STS1 实机套件同制品 100% 通过**：
    1. `native-sync-combat`（21 同步+战斗哈希 + 2x 离线复放，`dist/native-sync-combat.json`）：连续两场战斗 `RunRngSet` 真实递增（`ai=1,shuffle=3` → `ai=3,shuffle=8`）。
    2. `native-map-sync`（`dist/native-map-sync.json`，实拍 `dist/native-vanilla-map.png`）：零单人存档写入 + 原版 7 列地图哈希一致 `b96469af8b306b0c` + 投票角标与同步进房。
    3. `native-rooms`（`dist/native-rooms.json`，实拍 `dist/native-vanilla-shop.png` 与 `dist/native-vanilla-campfire.png`）：`ProceedButton` 准备屏障 + 双端独立原版商店 + 原版篝火 `Rest`/`Smith`/`Recall` 红钥匙 + 宝箱 + 原版事件。
    4. `native-full-bridge`（20 同步+战斗哈希，`dist/native-full-bridge.json`，实拍 `dist/native-vanilla-rewards.png`）：原版地图 → 自动战斗桥接 → 多队列胜利写回 → 原版 `CombatRewardScreen` + 实机验证全员三钥匙门控。
    5. `vanilla-act4-heart`（6 边界 + 2x 复放，`dist/multi-queue-combat-vanilla-act4-heart.json`）：500 项全量 ID + 336 卡牌类型 + **110 组 A0/A20 全原版遭遇活体实例化校验** + A20 心脏。
    6. `vanilla-splits-rebirth`（7 边界 + 2x 复放，`dist/multi-queue-combat-vanilla-splits-rebirth.json`）：史莱姆老大动态分裂 + 觉醒者 300 HP 重生。
- **验证边界（诚实声明）**：上述实机测试均为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；主菜单 `CoopMainMenuUI` 人工鼠标点选建房/加房、跨机局域网实连、长局 1–4 幕人工通关（含事件触发战斗与联机读档实操）以及 Steam 房间匹配尚未进行人工实操验收。

## 2026-12-25 推进（第八阶段 / 原版深度还原与战斗 HUD 升级）：7 列无交叉大地图、三颗蛋自动升级、36 个按幕事件、54 种 Easy/Hard 遭遇与战斗 Buff/法球/姿态/手牌放大

继续补齐 1 代原版深度体验与长尾内容，并在**同一最终制品**上完成全量 11 项构建自检 + 全部 6 组隔离多进程真游戏与双次离线回放回归：

- **原版 7 列无交叉 15 层程序化地图与图形连线**：
  - `CoopRunState.buildVanilla15ActMap` 升级为 7 列（`col 0..6`）6 路径确定性无交叉生成算法：严格满足任意同层相邻节点连线零交叉、前 5 层不刷精英、无连续精英/商店/篝火、第 9 层固定宝箱、第 15 层固定篝火、第 16 层 Boss，且 4 幕模式下必刷燃烧精英；`CoopRunArena.renderMiniActMap` 绘制节点间真实连线并高亮可达路径。
- **三颗蛋自动升级（`Molten/Toxic/Frozen Egg 2`）与原版 13 格商人结构**：
  - `VanillaContentCatalog` 扩充至 **500 项原版 ID**（336 张卡牌含 `Ghostly`/`Bite`/`J.A.X.`/`RitualDagger` 与全部诅咒、125 件遗物含三颗蛋、39 瓶药水）并内置全 336+ 卡牌精确 `cardType(id)` 表；经真实 STS1 运行时 `validateVanillaCatalogRuntime()` 校验 500/500 零缺失且 336/336 卡牌类型 100% 一致。
  - `CoopRunState.addCardToDeck` 统一接管拿牌/购牌并触发三颗蛋自动升级；商店升级为原版 **2 攻 + 2 技 + 1 能力（含 1 项 5 折特价）+ 2 无色 + 3 药水 + 3 遗物**（13 格布局）。
- **36 个按幕区分的原版事件与 54 种 Act 1–4 Easy/Hard 怪物遭遇**：
  - 扩展至 36 个按幕区分的原版事件（Act 1 12 个 + Act 2 12 个 + Act 3 8 个 + 通用圣坛 4 个，含吸血鬼 `Bite`、幽灵议会 `Ghostly`、改造者 `J.A.X.`、鸟巢 `RitualDagger`、实验室、复制机、篝火之灵、摩艾石像、尖塔设计师等）。
  - `ResumableVanillaCombatAdapter` 补齐 54 种区分前期 Easy Pool 与后期 Hard Pool 的原版遭遇（新增地精帮、强盗三人组、瞬息魔 `Transient`、大酸/尖史莱姆、3/4 构装体、双球行者等）及观者 `Vault`（`room.skipMonsterTurn`）跳敌方回合支持。
- **战斗 HUD 全面增强**：
  - 实时显示各玩家与敌人的能力 Buff/Debuff 列表、敌人格挡、观者姿态（`Wrath`/`Calm`/`Divinity`）与故障机器人法球；手牌悬停平滑放大上浮；支持最多 5 格药水栏（适配 `Potion Belt`，快捷键 `F1`–`F5`）与悬停本地化说明框。
- **同一最终制品全套验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`2aa50f165f4e1ef801a721f65efdb46afcb152c288bcf76c95ed1da89e7495a0`）**：
  - **纯 Java + 真实 TCP + API 元数据 11 项全通**（`dist/build-report.json`）：Core 581、Queues 466、Driver 198、CoopRun **397**（数学遍历验证 7 列无交叉连线、无连续精英/商店/篝火、三颗蛋自动升级、36 个按幕事件、第 0 层涅奥、A20 双 Boss 连战、全员三钥匙拦截/解锁第 4 层心脏、战斗写回与 `misc` 存读档、28+ 局外遗物规则）、SchedulerSocket、SchedulerRelay、RunRelay（含断线重连追帧 19 边界）、Loopback 119、CombatRelay、SocketFrames、GameApiSelfTest 102/102。
  - **全部 6 组隔离多进程真游戏 + 双次离线复放同制品 100% 通过**：
    1. `vanilla-act4-heart`（6 边界，含 **500 项全量原版 ID + 336+ 卡牌 `CardType` 100% 运行时零误差校验** + A20 腐化之心 + 尖塔之盾，`dist/multi-queue-combat-vanilla-act4-heart.json`）
    2. `vanilla-splits-rebirth`（7 边界，`dist/multi-queue-combat-vanilla-splits-rebirth.json`）
    3. `vanilla-bosses`（10 边界，`dist/multi-queue-combat-vanilla-bosses.json`）
    4. `choice-screens`（9 边界，`dist/multi-queue-combat-choice-screens.json`）
    5. `coop-run-4player`（42 边界，`dist/coop-run-4player.json`，实拍 `dist/coop-run-4p-combat.png`）
    6. `coop-run-3act-save-resume`（56 + 67 = 123 边界，`dist/coop-run-3act-save-resume.json`）
- **验证边界（诚实声明）**：上述 6 组实机测试仍为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；人工鼠标实操全 UI、跨机局域网实连、长局 15 层×4 幕全人工通关、全部 54 种遭遇逐一单独实机遍历与 Steam 房间匹配留待真机手玩验收或后续推进。

## 2026-12-25 推进（第七阶段 / 可玩性打磨与核心原版局外机制补齐）：本地化原版卡面悬停预览、战斗永久收益写回、25+ 局外遗物、涅奥祝福与 A20 双 Boss 连战

在第六阶段全量内容闭环基础上，针对实际游玩体感与原版完整度最高频的痛点完成打磨，并在**同一最终制品**上重跑全量 11 项构建自检 + 全部 6 组隔离多进程真游戏与双次离线回放回归：

- **本地化原版名称、原生卡面悬停预览与 `FontHelper` CJK 字体**：
  - `CoopRunArena` 与 `CoopMainMenuUI` 全面切换为原版 `FontHelper.tipBodyFont`（完整兼容中/英文客户端字形，替代原 ASCII 字体子集，实拍 `dist/coop-run-4p-combat.png` 验证清晰锐利）。
  - 奖励、商店、宝箱、Boss 遗物、牌库与遗物弹窗 `[D]`、篝火锻造/删牌弹窗全面接入 `CardLibrary` / `RelicLibrary` / `PotionHelper` 本地化名称；悬停任意卡牌按钮时直接渲染原版 `AbstractCard` 卡面（含插画、费用、升级绿字与效果文本），悬停任意遗物/药水时弹出本地化说明框。
- **战斗 → 局外永久收益全量写回（`RunWire` v4 / `coop-run-state/v5` / `coop-run-save/v4`）**：
  - `RunEvent.COMBAT_RESULT`、`RunWire`、`RunRelay`、`CoopRunState` 与 `ResumableVanillaCombatAdapter` 打通战后 `maxHp`（`Feed`）、`gold`（`HandOfGreed`/`Wish`/强盗抢劫返还）、`masterDeck`（`LessonLearned` 永久升级、战斗中增删牌）与 `DeckCard.misc`（`Genetic Algorithm` / `Ritual Dagger` 跨场次持久化成长值），并兼容读取 `v1`–`v3` 存档。
- **25+ 高频局外遗物 + 第 0 层涅奥祝福 + A20 第 3 幕双 Boss 连战**：
  - `VanillaContentCatalog` 扩充至 **493 项原版 ID**（332 张含全部诅咒的卡牌、122 件含职业 Boss 升级遗物的遗物、39 瓶药水）并全量纳入真实游戏运行时校验零缺失。
  - `CoopRunState` 接入 25+ 局外遗物效果（`Coffee Dripper`/`Fusion Hammer`/`Sozu`/`Ectoplasm`/`Cursed Key`/`Question Card`/`Busted Crown`/`Singing Bowl`/`Black Star`/`Membership Card`/`Smiling Mask`/`MealTicket`/`Regal Pillow`/`Eternal Feather`/`Peace Pipe` `TOKE`/`Shovel` `DIG`/`Golden Idol`/`Potion Belt`/`Strawberry`/`Pear`/`Mango`/`Lee's Waffle`/`Old Coin`/`Tiny House`/`Empty Cage`/`Astrolabe`/`Pandora's Box`/`Calling Bell` 与职业 Boss 升级遗物）、`VANILLA_15` 模式第 0 层 `Phase.NEOW` 4 选 1 祝福（含 Boss Swap），以及 A20 第 3 幕击败首名 Boss 后无治疗直连第二名不重复 Boss 的双 Boss 连战（`RunRelay` 与 `CoopRunArena` 网络/回放模式均支持直切第二场战斗）。
- **同一最终制品全套验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`ee82f4dcaf5eb44d8c9e09b164ee89fd47a27f9e03c8caa6a1ec9beda170fa46`）**：
  - **纯 Java + 真实 TCP + API 元数据 11 项全通**（`dist/build-report.json`）：Core 581、Queues 466、Driver 198、CoopRun **145**（含第 0 层涅奥、A20 双 Boss 连战、全员三钥匙拦截/解锁第 4 层心脏、战斗写回与 `misc` 存读档、全部 25+ 局外遗物约束与效果）、SchedulerSocket、SchedulerRelay、RunRelay（含断线重连追帧 19 边界）、Loopback 119、CombatRelay、SocketFrames、GameApiSelfTest 102/102。
  - **全部 6 组隔离多进程真游戏 + 双次离线复放同制品 100% 通过**：
    1. `vanilla-act4-heart`（6 边界，含 **493 项全量原版目录运行时零缺失校验** + A20 腐化之心 + 尖塔之盾，`dist/multi-queue-combat-vanilla-act4-heart.json`）
    2. `vanilla-splits-rebirth`（7 边界，史莱姆老大分裂 + 觉醒者 300 HP 重生，`dist/multi-queue-combat-vanilla-splits-rebirth.json`）
    3. `vanilla-bosses`（10 边界，守护者 + 八体，`dist/multi-queue-combat-vanilla-bosses.json`）
    4. `choice-screens`（9 边界，3 进程并发三类选牌，`dist/multi-queue-combat-choice-screens.json`）
    5. `coop-run-4player`（43 边界，4 进程全四职业跑塔含战斗写回，`dist/coop-run-4player.json`，实拍 `dist/coop-run-4p-combat.png`）
    6. `coop-run-3act-save-resume`（56 + 67 = 123 边界，3 幕跨进程存读档 `coop-run-save/v4`，`dist/coop-run-3act-save-resume.json`）
- **验证边界（诚实声明）**：上述 6 组实机测试仍为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；主菜单与局内全 UI（含悬停卡面与提示框）的人工鼠标实操、跨机局域网实连、长局 15 层×4 幕人工通关、原版剩余长尾事件/7 列地图拓扑及 Steam 房间匹配留待下一步或实机试玩后推进。

## 2026-12-25 推进（第六阶段 / 全量原版内容总验收）：进阶 A0–A20、第四幕心脏（全员三把钥匙解锁）、全量 459 项原版目录、动态分裂/重生与交互式 UI

针对“确保 1 代原生的所有内容都能正常游玩”与“进入 4 层的三把钥匙需要所有玩家都集齐”的要求，完成全原版内容与引擎机制补齐，并在**同一最终制品**上完成全量 11 项构建自检 + 全部 6 组隔离多进程真实游戏与双次离线回放回归：

- **全量原版内容目录（`VanillaContentCatalog`）与运行时 100% 校验**：
  - 直接从 `desktop-1.0.jar` 提取并验证全部 459 项原版可获取内容：323 张卡牌（铁甲 72、静默 71、机器人 71、观者 71、无色 35、事件/进阶诅咒 3）、97 件遗物（共享 56、职业 22、Boss 遗物 19）、39 瓶药水（共享 27、职业 12）以及 12 个原版特色事件（`Big Fish`、`World of Goop`、`Shining Light`、`The Cleric`、`Wing Statue`、`Ancient Writing`、`Cursed Tome`、`Forgotten Altar`、`Mind Bloom`、`Sensory Stone`、`Golden Idol`、`Mysterious Sphere`）。
  - 在真实 STS1 运行时中通过 `ResumableVanillaCombatAdapter.validateVanillaCatalogRuntime()` 逐项校验 `CardLibrary.getCard` / `RelicLibrary.isARelic` / `PotionHelper.getPotion`，100% 零缺失（已剔除仅存在 `.class` 而未注册进 `CardLibrary` 的废弃测试卡 `Impulse`）。
- **进阶 A0–A20、全员三把钥匙与第四幕（终局：尖塔之盾/矛 + 腐化之心）**：
  - `CoopRunState` 升级至 `coop-run-state/v4` 与 `coop-run-save/v3`（向下兼容 `v1`/`v2`），接入 `ascensionLevel`（0..20，含 A1/A5/A6/A10 `AscendersBane`/A11 双药水栏/A14 降血上限/A16 商店涨价 10%）、每玩家独立 `rubyKey`/`sapphireKey`/`emeraldKey`、燃烧精英节点（每幕保证生成直至全员集齐绿钥匙）、`CLAIM_POTION`/`CLAIM_RELIC_REWARD`/`CLAIM_SAPPHIRE_KEY` 事件、12 格全功能商店与递增删牌（`75 + 25*count`）。
  - **全员集齐三把钥匙规则（`allPlayersHaveAllKeys()`）**：当 `targetActs == 4` 时，击败第 3 幕 Boss 后严格检查队内**每一名玩家**是否同时持有红/蓝/绿三把钥匙；全部集齐才解锁 Act 4（篝火 → 商店 → `act4-shield-spear` → `act4-boss-heart` → `RUN_VICTORY`），任意一人缺任意一把钥匙均在 Act 3 结算胜利不进入 Act 4。
- **原版全引擎特殊机制与 Act 1–4 完整怪物/Boss 池（快照 `resumable-vanilla-combat/v5`）**：
  - 新增 `syncDynamicMonsters()`（在 `ActorScope` 下安全注册并初始化 `SpawnMonsterAction` 动态生成的分裂怪/召唤物为 `enemy/spawn/<n>`，并引入 `enemyTurnLimit` 确保当回合新生成单位按原版规则在下一回合行动），覆盖史莱姆老大、大型史莱姆、铜制自动机、收藏家、地精首领、蛇女等。
  - 新增 `halfDead` 与 `room.cannotLose` 隔离支持（觉醒者一阶段假死重生与黑史莱姆复活不误判胜利）、`ShowCardAndAddToDrawPileEffect`（及 `topLevelEffects` 扫描，覆盖腐化之心 5 张状态牌塞入抽牌堆）、`TimeWarpPower` 提前结束回合（`player.isEndingTurn`）以及 Act 1–4 全部 33+ 原版战斗组合与燃烧精英数值加成。
- **交互式 UI 与主菜单升级**：
  - `CoopMainMenuUI` 新增 `Acts: 1..4 (Heart - All 3 Keys)` 与 `Ascension: A0..A20` 选择器及邀请码透传。
  - `CoopRunArena` 新增全员钥匙状态 `Keys:[RSE]`、右侧 Act 迷你地图总览（`M/E/E*/B/R/$/T/?`）、`[D]` 牌库与遗物分页浏览弹窗、篝火锻造与商店删牌**交互式选牌弹窗**、篝火 `[3] Recall (Ruby Key)`、宝箱 `[2] Sapphire Key`、药水/精英遗物奖励按钮、12 格商店网格与原版事件文案展示。
- **同一最终制品全套验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`daa566b07fcc65f61c1bf84c35c9f3eee81035d38c64b804af6753150e8e3c1f`）**：
  - **纯 Java + 真实 TCP + API 元数据 11 项全通**（`dist/build-report.json`）：Core 581、Queues 466、Driver 198、CoopRun 129（新增 `testAct4AllPlayersKeysAndAscension20` 验证 A20 开局规则、单人缺钥匙拦截 4 层、全员集齐 3 钥匙进 4 层击败心脏及存读档）、SchedulerSocket、SchedulerRelay、RunRelay（常规 + 断线重连追帧 19 边界）、Loopback 119、CombatRelay、SocketFrames、GameApiSelfTest **102/102**（新增 `AbstractRoom.cannotLose` 与 `AbstractMonster.halfDead`）。
  - **实机 1 — `vanilla-act4-heart`（2 进程 + 2x 离线复放，6 边界，`dist/multi-queue-combat-vanilla-act4-heart.json`）**：运行时校验全部 **459 项原版目录 ID 零缺失** + 真实 A20 `CorruptHeart`（`Invincible(200)`、`BeatOfDeath(2)` 对 A 扣血 2 / 对 B 扣格挡 5→3、Turn 1 `Debilitate` 塞入 5 张状态牌并在第 2 回合抽到 `Void` 扣 1 费）+ `SpireShield` `Artifact(2)`。
  - **实机 2 — `vanilla-splits-rebirth`（2 进程 + 2x 离线复放，7 边界，`dist/multi-queue-combat-vanilla-splits-rebirth.json`）**：真实 `SlimeBoss` 血量低于 50% 分裂为 2 只动态注册大史莱姆（`enemy/spawn/1`, `enemy/spawn/2`）+ 真实 `AwakenedOne` 击杀进入 `halfDead` 不误判胜利并在下回合重生为二阶段 300 HP。
  - **实机 3 — `vanilla-bosses`（2 进程 + 2x 复放，10 边界，`dist/multi-queue-combat-vanilla-bosses.json`）**：真实守护者 + 八体。
  - **实机 4 — `choice-screens`（3 进程 + 2x 复放，9 边界，`dist/multi-queue-combat-choice-screens.json`）**：三类战斗选牌界面并发挂起恢复。
  - **实机 5 — `coop-run-4player`（4 进程 + 2x 统一复放，45 边界，`dist/coop-run-4player.json`）**：四职业完整联机跑塔。
  - **实机 6 — `coop-run-3act-save-resume`（跨 3 幕 + 跨进程存读档 + 2x 统一复放，57 + 76 = 133 边界，`dist/coop-run-3act-save-resume.json`）**。
- **验证边界（诚实声明）**：上述 6 组实机测试均为本机隔离多进程 + `127.0.0.1` TCP 自动化验收；主菜单与局内新 UI（小地图、选牌弹窗、12 格商店等）的人工鼠标实操、跨机局域网实连、长局 15 层×4 幕全人工通关、33+ 怪物池逐一单独实机遍历与 Steam 房间匹配尚未进行人工实操验收。

## 2026-12-25 推进（第五阶段 / 同制品全功能总验收）：通用三类选牌、真实 Act 1–3 Boss、15 层程序化地图、4 人全职业跑塔、断线重连追帧与主菜单原生联机入口

在三幕与跨进程存读档骨架上，完成从“受控原型”到“《杀戮尖塔 1》原版 2–4 人 STS2 风格联机完整架构”的闭环，并在**同一最终制品**上完成全量纯 Java、真实 TCP（含断线重连追帧）与隔离多进程实机验收：

- **通用三类原版战斗选牌（状态快照 `v4`）**：
  - `ResumableVanillaCombatAdapter` 补齐全部三类原版战斗交互界面的每玩家独立隔离与并发挂起/恢复：多张/可选 `HandCardSelectScreen`（如 `Prepared+`）、`GridCardSelectScreen`（如观者预见 `CutThroughFate`/`ThirdEye`、铁甲 `Headbutt`、机器人 `Hologram`/`Seek`）、`CardRewardScreen`（如 `Wish`/`ChooseOneAction`/`Discovery`），并修正观者奖励牌库无空格精确 ID。
- **真实原版 Act 1–3 Boss、STS2 血量缩放与 15 层程序化大地图**：
  - `CoopRunState` 新增 `MapMode.VANILLA_15`（3 幕×每幕 15 层三列分支 + 第 9 层固定宝箱 + 第 15 层固定篝火 + 第 16 层真实原版 Boss，兼容 `COMPACT` 与 `coop-run-save/v2` 存读档），`CoopRunSelfTest` 增至 118 项。
  - `ResumableVanillaCombatAdapter` 接入 `GremlinNob`、`TheGuardian`、`Hexaghost`、`Champ`、`Donu`+`Deca`、`TimeEater` 与 `1 + 0.55*(N-1)` 多人血量缩放，补齐敌方回合前非壁垒格挡清除（`monster.loseBlock()`），新增 `CoopBossVictoryPatch` 在联机作用域内安全拦截原版单人 Boss 胜利画面副作用。
- **断线重连日志追帧、存档自动下发与主菜单原生入口**：
  - `RunWire` / `RunRelay` / `RunPeer` / `CoopRunArena` 新增 `CATCHUP_BEGIN` / `CATCHUP_END`（断线重连按历史日志追帧并自动补发未提交边界校验和）与 `SAVE_SNAPSHOT`（房主读档建房时自动向加入/重连队友下发校验和保护存档，队友无需本地拷存档）。
  - 新增 `CoopMainMenuUI`（原版主菜单右下角「CO-OP MULTIPLAYER [F7]」按钮与建房/粘贴邀请加房/选档读档面板，内置守护进程 `RunRelay`，联机存档独立写于 `spirecoop-saves/`，绝不触碰原版单人存档）与 `CoopRunArena` 全房间鼠标点击交互及局内 `[F6] Save & Exit`。
- **同一最终制品全套验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`b1eaca601bb08f61bf8a9fe8ef8011f8cc4c4302f7949de3bdf67950dbd8857e`）**：
  - **纯 Java + 真实 TCP + API 元数据 11 项全通**（`dist/build-report.json`）：Core 581、Queues 466、Driver 198、CoopRun 118（含 3 幕 16 层大地图与存读档）、SchedulerSocket、SchedulerRelay、RunRelay（常规 19 边界 + **断线重连追帧测试：Peer B 在 `MAP_TRAVEL(seq 18)` 屏障中掉线后全新重连追 28 帧并完成 19 个一致边界至 `RUN_VICTORY`**）、Loopback 119、CombatRelay、SocketFrames、GameApiSelfTest 100/100。
  - **实机 1 — `choice-screens`（3 进程并发三类选牌 + 第 4 进程双倍复放）**：`dist/multi-queue-combat-choice-screens.json`，观者预见 `GRID` + 静默 `Prepared+` 2 张 `HAND_SELECT` + 铁甲 `Headbutt` 弃牌堆 `GRID` 三人同时挂起乱序恢复 + `Wish` `ChooseOne` `CARD_REWARD`，**9 个边界一致**。
  - **实机 2 — `vanilla-bosses`（2 进程真实守护者 + 八体 + 第 3 进程双倍复放）**：`dist/multi-queue-combat-vanilla-bosses.json`，验证守护者 `ModeShift` 切防与尖刺表皮、八体 `Artifact` 挡易伤与 +3 力量光环、敌方回合 `loseBlock()` 及击杀守护者触发 `die()` 安全拦截，**10 个边界一致**。
  - **实机 3 — `coop-run-4player`（4 进程全四职业完整跑塔 + 第 5 进程双倍统一复放）**：`dist/coop-run-4player.json` 与实拍 `dist/coop-run-4p-combat.png`（4 人站位无重叠），铁甲/静默/机器人/观者经 3-1 多数票共享地图、各自奖励/锻造/宝箱与 4 人战斗通关，**47 个边界一致**。
  - **实机 4 — `coop-run-3act-save-resume`（三幕商店/事件/精英/Boss 遗物 + 跨进程存读档 + 双倍复放）**：`dist/coop-run-3act-save-resume.json`，Session 1（Act 1 存盘 57 边界）→ 全新进程读档 Session 2（Act 2–3 共 7 场战斗至 `RUN_VICTORY`，75 边界，能量上限 4 费，合计 **132 个边界** + 读档两轮离线复放一致）。
- **验证边界（诚实声明）**：上述实机测试均为本机隔离多进程 + 127.0.0.1 TCP 自动化验收；主菜单 `CoopMainMenuUI` 人工鼠标点选建房/加房、跨机局域网实连、长局 15 层×3 幕全人工通关、进阶 1–20 / 第四幕心脏及 Steam 房间匹配尚未进行人工实操验收。

## 2026-12-25 推进（第四阶段）：三幕完整跑塔、Boss 遗物与跨进程多人存读档验收

在单连接合作跑塔基础上完成三幕（Act 1–3）完整推进、Boss 遗物选择与跨进程加密校验多人存读档：

- **三幕进程、Boss 遗物与跨进程存读档核心**：
  - `RunEvent` 与 `CoopRunState`（`CoopRunSelfTest` 增至 108 项）新增 `CLAIM_BOSS_RELIC`、`BOSS_REWARD` 阶段、`targetActs`（1–3 幕）、Act 1–3 地图节点与 Boss 遗物池（`"Cursed Key"`、`"Busted Crown"`、`"Runic Pyramid"`、`"SacredBark"`、`"Philosopher's Stone"`、`"SlaversCollar"`，含 `energyMaster` 持久化与换幕全额回血），以及带 SHA-256 校验和与版本校验的 `exportSave()` / `loadSave(byte[], sessionId)`。
  - `ResumableVanillaCombatAdapter` 接入持久化 `energyMaster`、Act 2 原版怪物（`Chosen`、`Mugger`、`ShelledParasite`）、Act 3 原版怪物（`Spiker`、`Repulsor`、`OrbWalker`），并修复非攻击敌方意图展示（`enemyIntentLabel`）。
  - `RunRelay` / `RunWire` 支持 `spirecoop.targetActs`、`spirecoop.loadSaveFile` 与 `spirecoop.saveOutFile`。
- **最新制品验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`67d1dfd9ab387e3df7bb7efbec014a15de386bcd702f485dc50d30057c92732e`）**：
  - 全量 11 项构建自检全部通过（Core 581、Queues 466、Driver 198、CoopRun 108、SchedulerSocket、SchedulerRelay、RunRelay、Loopback、CombatRelay、SocketFrames、GameApiSelfTest 100/100）。
  - **跨进程三幕合作跑塔 + 存读档 + 离线双倍复放**（`scripts/coop-run-3act-save-resume-test.ps1`，报告 `dist/coop-run-3act-save-resume.json`）：
    - **Session 1（Act 1 商店+事件+精英+Boss+Boss遗物 → 存盘退出）**：A/B 真实双进程经商店买牌/删牌、事件抉择、精英战、Act 1 Boss 战并各自领取 Boss 遗物 `Runic Pyramid`，在 Act 2 入口（`act=2, floor=5, phase=MAP_SELECT`）一致确认 **60 个边界** 后导出校验和保护存档 `coop-run-act2.save`（`sha256=5599c247...`）并完全关闭全部进程。
    - **Session 2（全新进程读档 → Act 2 & Act 3 Boss 通关）**：全新 `RunRelay` 与全新双游戏进程载入该存档，无缝恢复牌组、遗物、金币与能量上限，完成 Act 2（获得 `Lantern`/`Anchor` 与第二件 Boss 遗物 `Cursed Key`，能量上限持久化提升至 **4 费**）及 Act 3 共 7 场战斗至 `RUN_VICTORY`（`act=3, floor=12`），一致确认 **71 个边界**（两阶段合计 **131 个边界**）。
    - **第三独立进程读档双倍离线回放**：从 `coop-run-act2.save` 载入并离线回放 Session 2 全部 71 个外层+战斗边界两轮均逐字一致。
- **验证边界**：当前 Act 1–3 为紧凑 4–5 层/幕拓扑与代表怪物组合，尚未接入 15 层程序化大地图、真实 Act 1–3 终局 Boss（如史莱姆老大/守护者/觉醒者/时间吞噬者）、`GridCardSelectScreen` 弃牌堆/抽牌堆/预见选牌、游戏主菜单原生联机大厅、断线重连追帧及跨机局域网实测。

## 2026-12-25 推进（第三阶段）：完整单连接 5 层合作跑塔骨架与真实双端全流程验收

已完成参照《杀戮尖塔 2》外层同步设计的多人跑塔核心、统一单连接 TCP 协调器与真实游戏全流程桥接，实现**单 TCP 连接贯通“选人房间 → 共享地图投票 → 真实多队列战斗 → 战后独立奖励选牌/金币 → 篝火锻造/回血 → 商店/宝箱/事件 → 下一层战斗（携带新卡、升级卡与遗物）→ 第 5 层 Boss 胜利”**：

- **纯 Java 跑塔状态机与统一单连接传输**：
  - 新增 `RunEvent` 与 `CoopRunState`（`CoopRunSelfTest` 101 项通过）：覆盖 `LOBBY`、`MAP_SELECT`（多数票 + 统一种子确定性平票裁决）、`COMBAT`、`REWARDS`、`REST`（回血 30% / 锻造升级主牌组）、`SHOP`（买牌/买药/75 金删牌）、`TREASURE`、`EVENT`、`RUN_VICTORY`/`RUN_DEFEAT` 及全状态 `canonicalBytes()` 摘要。
  - 新增 `RunWire`、`RunPeer`、`RunRelay`（协议 `coop-run-v1`）与 `RunRelaySelfTest`（19 个提交边界 + 2 次统一回放通过）：外层跑塔事件与内层 `PlayerActionQueues` 多队列战斗复用同一条持久 TCP 连接，不跨层重连，统一录制 `run-replay.frames`。
- **真实游戏桥接与交互界面**：
  - `ResumableVanillaCombatAdapter(CoopRunState)` 直接从持久跑塔状态通过 `CardLibrary.getCopy(id, upgrades, 0)`、`RelicLibrary.getRelic`、`PotionHelper.getPotion` 实例化全部主牌组（含奖励新牌与锻造升级）、真实遗物与药水，接入 Act 1 原版怪物 AI（`AcidSlime_S`、`SpikeSlime_S`、`JawWorm`、`LouseNormal`、`AcidSlime_M`）与战后胜利钩子（`Burning Blood` 战后回血写回跑塔状态）。
  - 新增 `CoopRunArena` 与 `scripts/play-coop-run.ps1`（支持 `-Mode local`/`auto`/`host`/`join`）。
- **最新制品验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`f19d71df40986d7b623b8a310550f01797aa6e86ff9e064a96844bd206e7f675`）**：
  - 全量 11 项构建自检全部通过（Core 581、Queues 466、Driver 198、CoopRun 101、SchedulerSocket、SchedulerRelay、RunRelay、Loopback、CombatRelay、SocketFrames、GameApiSelfTest 100/100，见 `dist/build-report.json`）。
  - **真实双进程 5 层合作跑塔 + 第三进程 2 次全流程统一回放**（`dist/coop-run-auto.json`）：A（铁甲战士，普通速度）与 B（静默猎手，快速模式）经单一 `RunRelay` 连接完成全部 5 层（3 场真实战斗、F1 战后选牌、F2 篝火铁甲锻造 `Bash -> Bash+`/静默回血、F3 宝箱分别获得 `Vajra` 与 `Lantern` 并在 F4/F5 实战生效），累计 **55 个外层+战斗边界 SHA-256 逐字一致**，第三独立进程离线回放两轮全部一致。已核对实拍截图 `dist/coop-run-floor4-combat.png` 与 `dist/coop-run-final.png`。
- **验证边界**：当前为 5 层 Act 1 垂直切片（单幕、尚无跨幕 Boss 遗物与完整 3 幕程序化地图、尚无多人存档读档、尚无人工实操与跨机局域网验收、无 Steam 房间）。

## 2026-12-25 推进（第二阶段）：通用原版战斗扩展、药水动作与可交互多队列竞技场

在多队列适配层上完成通用化扩展（状态快照升级至 `resumable-vanilla-combat/v3`）并上线直连 `PlayerQueueDriver` + `SchedulerRelay` 的可交互多队列战斗界面 `MultiQueueArena`：

- **通用原版战斗能力**：
  - 放开硬编码卡牌/遗物/能力白名单，支持任意原版卡牌（`com.megacrit.cardcrawl.cards.*`，含群体伤害如 `Cleave`、抽牌如 `PommelStrike`、抽牌后选弃如 `Acrobatics` 等）、原版遗物、原版能力（含易伤/虚弱/脆弱/中毒及通用能力字段）与任意原版生成牌稳定编号。
  - 新增 `PotionUseInput` 与 `USE_POTION` 同步动作（支持无目标与指向敌人药水、死目标取消保留药水、`onUsePotion()` 遗物钩子、并将药水栏纳入状态摘要），核心自检增至 581 项。
  - 新增确定性多敌人目标分配与回合前意图目标预告（`enemyTargets` 纳入状态摘要）。
- **可交互多队列界面与局域网脚本**：
  - 新增 `MultiQueueArena` 与 `scripts/play-multiqueue.ps1`（支持 `-Mode local` 本机双窗口可玩、`-Mode auto` 自动全战斗验收、`-Mode host`/`-Mode join` 局域网邀请接入），支持手牌点击/数字键、敌人点击/`Tab` 切换目标与高亮框、药水栏点击/`F1–F3`、`E` 结束回合、并发弃牌选择及各玩家 `[READY]`/`[CHOICE]`/`[ENDED]` 状态显示。
- **最新制品验证（`SpireCoop-0.1.0-dev.jar` SHA-256：`310cf58e8911be7b2b985332f69077a3aadf5ba3cbe3f2bc49e04e9216f52abd`）**：
  - 全量构建与自检通过（Core 581、Queues 466、Driver 198、SchedulerSocket、SchedulerRelay、Loopback、CombatRelay、SocketFrames、GameApiSelfTest 100/100，见 `dist/build-report.json`）。
  - `general-combat`（2 进程 + 2 次离线回放，12 个检查点一致，`dist/multi-queue-combat-general-combat.json`）：验证 `Acrobatics` 抽 3 牌后挂起弃牌期间，队友连续使用 `BlockPotion`、`FirePotion`（单体指定 `enemy/1`）、`Cleave`（群体打双怪）与 `PommelStrike`（抽牌），随后恢复弃牌并使用 `StrengthPotion`/`EnergyPotion` 击杀 `enemy/0`，存活的 `enemy/1` 精确攻击预告目标 B 并进入第 2 回合。
  - `MultiQueueArena -Mode auto`（2 进程 + 2 次离线回放，20 个检查点一致，`dist/multi-queue-arena-auto.json`）：通过新多队列交互界面完成双敌人（各 45 HP）完整合作战斗至胜利，并保存双端首尾渲染截图（`dist/mq-arena-A-initial.png`、`dist/mq-arena-A-final.png`、`dist/mq-arena-B-initial.png`、`dist/mq-arena-B-final.png`）。
- **验证边界**：人工鼠标/键盘实操与跨机局域网尚未实测；一般地图/选人/奖励/商店/事件/篝火/多人存档与 Steam 房间仍待下一阶段实现。

## 2026-12-25 推进：多队列可恢复原版战斗、全四职业与跨战斗代号验证

已实现 `ResumableVanillaCombatAdapter`（状态快照升级至 `resumable-vanilla-combat/v2`，保留旧 `VanillaCombatAdapter` 与 `ActionPump` 作为对照基线），以及基于 `PlayerActionQueues` 的房主生命周期协调器 `SchedulerRelay`、`SchedulerPeer`、`SchedulerWire`（独立协议版本 `scheduler-v1`，不与旧 `CombatRelay` 混帧）。

- **纯 Java 与真实 TCP 自检**：新增 `SchedulerRelaySelfTest` 纳入 `scripts/build.ps1`，全量核心 559 项、队列 466 项、驱动 198 项、四端 socket、房主生命周期中继、回环与游戏 API 元数据 100 项全部通过。最新制品 `dist/SpireCoop-0.1.0-dev.jar` 的 SHA-256 为 `7e63dcddf2bc7ab2078ad86ceb3ce09d3a3a219daa4ef725d762f8b4b7312de5`（详见 `dist/build-report.json`）。
- **同一制品下全部五组真实隔离游戏进程多队列验证与 2 次离线回放**：通过 `scripts/multi-queue-combat-test.ps1`（独立隔离进程 A 普通速度、其余端快速模式，经本机 TCP 与 `SchedulerRelay` 协作，随后在独立回放进程离线回放两次），累计 **39 个检查点 SHA-256 逐字一致**（快照覆盖所有暂停上下文、法球槽、姿态、遗物、牌堆与 RNG 状态）：
  1. `concurrent-choice`（2 进程，8 个检查点，`dist/multi-queue-combat-concurrent-choice.json`）：A 生存者暂停弃牌期间，B 连续结算痛击、打击与结束回合；随后 A 恢复弃牌并推进至共享第 2 回合。
  2. `dual-choice`（2 进程，7 个检查点，`dist/multi-queue-combat-dual-choice.json`）：A、B 同时挂起在各自独立的原版 `HandCardSelectScreen`，随后反向恢复（B 先、A 后）并推进至第 2 回合。
  3. `suspend-kill`（2 进程，3 个检查点，`dist/multi-queue-combat-suspend-kill.json`）：A 挂起期间 B 击杀 6 HP 敌人获胜，`END_COMBAT` 通过 `cancelAll()` 清理 A 的暂停队列与界面。
  4. `party4-all-classes`（**4 进程 A/B/C/D**，15 个检查点，`dist/multi-queue-combat-party4-all-classes.json`）：铁甲战士（燃烧之血）、静默猎手（蛇之戒）、故障机器人（破损核心 + 闪电球 `Zap`/`Dualcast`/回合末被动 `TriggerEndOfTurnOrbsAction`）、观者（纯水生成 `Miracle` + `Vigilance` 平静/`Eruption` 退平静回 2 费进愤怒 + 愤怒下打击翻倍，且愤怒不泄露给铁甲或敌方打铁甲伤害），经 `START_BATTLE` 开战并在静默挂起生存者弃牌期间其余三职业并发行动，最终进入共享第 2 回合。
  5. `multi-combat`（2 进程连续两场战斗，6 个检查点，`dist/multi-queue-combat-multi-combat.json`）：同一对游戏进程先完成第 1 场（A 挂起期间 B 击杀 + `END_COMBAT` 清理），不重启直接切入 `combatId=2`；显式向第 2 场 `PlayerQueueDriver` 注入第 1 场捕获的旧事件并验证触发 `ProtocolException` 拒绝且不破坏状态，随后第 2 场正常获胜并完成双场 2 次离线回放。
- **当前边界**：上述五组实验验证的是受控 2–4 人限定卡牌与四起始遗物的多队列原版引擎可行性；尚未接入一般战斗房间入口、全原版卡牌/遗物/药水/敌人 AI/Boss、地图/商店/事件/奖励流程、跨机局域网实测与 Steam 房间。旧 `VanillaCombatAdapter` 对应的十六场景回归也尚未针对新制品重跑。

## 2026-11-26 恢复：多人队列公共机制

五分钟增量已加入逐帧 PlayerQueueDriver 和可恢复适配器接口，新增 198 项测试通过。事件提交与游戏执行线程分离，提前到达的边界事件等待本地执行完成，恢复选择直到真正重新调度才注入。使用测试适配器验证，尚未接通原版战斗的多暂停上下文。此次仍为 CoreOnly 构建，没有替换现有游戏 JAR。

根据 11 月 23 日审计，新增独立玩家队列、明确的生命周期事件和单独的有界协议编码。新核心 466 项检查、四个 TCP 客户端的 16 个事件逐项确认及两次回放均通过；原有核心与传输自检也通过。详见 [独立玩家队列](player-action-queues.md)。目前仅完成调度／协议组件，尚未接入真实游戏暂停上下文。原有模组 JAR 保持不变，下面记录的旧版本整批回归仍待完成；不把新纯 Java 测试当成游戏内多队列验证。

## 当前检查点（2026-11-19）

用户要求暂停，已停止后台测试进程。最新制品为 `f08398a522d2d7865667b086c359ef3cc9e8cf18857773c6ee78f9580111c507`。该制品已通过多目标、队友阵亡、全队阵亡、初始遗物复活治疗及完整初始牌组战斗的双进程测试和重复回放；完整初始牌组战斗在第 4 回合、28 个动作后获胜。最新制品的整批回归尚未跑完，不能将此前十三场景结果冒充为这一版全部通过。暂停记录见 `dist/pause-checkpoint.json`。

恢复时先运行 `scripts/regression-matrix.ps1 -IncludeFullBattle -ReusePassed`，完成剩余场景并核对当前制品的十六场景汇总，然后更新状态差异测试与重复编译证据。期间保持当前 JAR 不变。computer-use 和跨机测试继续留待后续。输入生成已修复为只由对应玩家在前一动作全员确认后执行，避免旁观端在队友结算期间查询可用卡牌。

当前实现是独立的 2–4 人受限战斗原型，不依赖 Together in Spire。三／四人配置重复使用铁甲战士和静默猎手；没有接入故障机器人与观者。多数固定场景使用指定手牌、无遗物和每回合两张的测试配置；新初始牌组场景改用原版十张／十二张主牌组、起始遗物及正常抽牌数，仍不是完整跑塔。

原版卡牌覆盖痛击、两种打击／防御、生存者、燃烧、步法、刀刃之舞、刀刃和致命毒药。新增覆盖包括力量／敏捷归属、生成牌稳定编号、满手溢出到弃牌堆、消耗、中毒在敌人行动前结算、多敌人与明确目标、死亡目标的迟到出牌取消、玩家阵亡后跳过回合、全队阵亡、存活玩家继续战斗及获胜前 1 HP 复活。四人选牌测试让 D 发起生存者弃牌，验证全部副本停在同一个选择点，再继续共享回合。

最新后台验证：两个隔离游戏进程分别使用普通与快速动画，经 TCP 完成第六回合胜利。31 个动作完成点的 SHA-256 全部一致。网络记录在第三个隔离进程中新建角色回放两次一致；每次回放额外提交胜利后的迟到指令，确认取消后生命、能量、手牌不变，取消结果的摘要也一致。

构建检查包括核心 559 项、基础 TCP 119 项、协调器六种真实 TCP 场景（四种失败停止、并发排队、结束时队列未清空）、阻塞写入超时测试，以及游戏 API 元数据 100 项。最新完整构建通过这些检查。此前检查点 `f18f65b` 的十三场景回归和重复编译均通过，其制品 SHA-256 为 `6f57415cc3bd2359058335d29cdc7a646149f34d274117eb94cea34c2d209945`；旧制品与报告保存在 `dist/checkpoints/f18f65b`，不能当作最新版本的重复编译证据。

统一回归脚本现覆盖十四种固定场景和两种完整限定战斗。固定场景各九个动作，每种网络记录在独立进程中新建角色回放两次。只有 `dist/regression-matrix.json` 的 status 为 passed 且 artifactSha256 对应当前 JAR 时，才能视为同一制品的整批通过。复用结果前会核对依赖／场景指纹、录像和所有参与端的原始状态文件。

此前 `f18f65b` 的十三个场景全部通过，累计 139 个逻辑动作完成点；四人选牌结果通过同制品证据核对后复用，其余十二个场景重新执行。

状态格式已扩展为封闭的 v10，增加主牌组、抽牌数、能量上限和两个起始遗物的状态，同时保留 v9 的读取能力。每个网络完成点保存实际参与 SHA-256 的原始字节，并提供字段差异工具。相同副本比较、单个 RNG 字段变更定位和截断拒绝见 `dist/state-trace-test.json`；没有状态恢复接口。

## 已实现但仍需验收

本机双窗口出牌与弃牌操作入口已编写，computer-use 截图曾超时，尚未验证真实鼠标与键盘输入。按照用户要求，本轮暂停界面操作测试，仅执行后台构建与自动化测试。

局域网房主与加入脚本已编写，邀请文件绑定会话、模组和依赖指纹；脚本语法检查通过，底层传输通过本机 TCP 验证。尚未跨机连接，未改变防火墙设置，未发布房间。没有 Steam 匹配、断线重连与状态恢复。

正常加载仍只提供 F8/F9 诊断入口，测试角色只在带正确目录标记和参数的隔离进程中创建。诊断初始化曾在隔离副本通过；F8/F9 的人工操作仍未验收。原版 API 的弃用字段产生两项编译警告，当前为兼容本机固定版本而保留。

## 接下来的工作

已接入铁甲／静默的原版初始牌组、开战准备、蛇之戒抽牌和燃烧之血战后治疗。下一阶段应把这些能力接入一般战斗入口，并扩展怪物 AI、卡牌与能力；当前自动战斗仍是隔离测试。每项先定义稳定 ID、摘要字段与玩家上下文归属，再增加真实游戏回归。

开战由房主排序的 START_BATTLE 驱动，逐玩家等待原版准备与抽牌队列完成后确认。原版 preBattlePrep 同时调用共享怪物准备；当前仅首次准备使用共享怪物组，其余玩家临时使用空组。这只适用于已限定、没有 atPreBattle 效果的两个起始遗物，接入一般遗物前必须缩小拦截范围。战斗牌组克隆通过本地 UUID 映射回稳定主牌组编号，UUID 不进入协议或摘要。战后先复活至 1 HP，再调用所属玩家的原版胜利钩子；倒下铁甲经燃烧之血恢复至 7 HP，迟到命令不重复治疗。

后续仍需四角色、法球、姿态、遗物、药水、Boss 特殊机制、地图、事件、商店、篝火、奖励、钥匙、章节推进和多人存档，并完成不同进阶、长局和特殊内容组合验证。

选择等待目前串行阻塞后续动作，并非二代完整多队列调度；敌人按回合与编号轮换目标、跳过阵亡角色，是当前测试规则，未实现完整目标预告显示。胜利复活时机依据本机二代固定版本核对，但完整战后遗物与奖励尚未接入。

## 证据与发布要求

将编译、协议测试、游戏加载、真实双端战斗、跨机测试和长局回归分别记录。不得用单次胜利证明全内容稳定。各阶段列出覆盖范围、缺陷和可复现日志入口。

不修改用户原游戏目录和存档，不提交游戏文件或第三方二进制，不自动上传日志。本工作区只有开发产物，未发布或安装到原游戏。2026-11-18 已将全部 9,980 个历史构建与测试文件（约 18.45 GiB）复制到 `D:\Codex\spire-coop\work\spire-coop-builds` 并逐文件验证 SHA-256。`local.settings.json` 的 workDir 和当前报告的录像路径已更新；D 盘核心构建及网络自检通过。清理 C 盘 105 个游戏及依赖 JAR 副本，释放约 12.48 GiB，剩余空间约 15.31 GiB。整目录递归删除被自动审批阻止，C 盘仍保留 JRE 和小文件；D 盘完整副本、日志和录像均保留。迁移与清理记录位于 `D:\Codex\spire-coop\migration-20261118.json` 和 `cleanup-20261118.json`。

2026-11-19 新增 `scripts/prune-test-assets.ps1`，默认只预览，加 `-Apply` 后只删除成功结束的隔离测试中、与本机原始依赖逐文件 SHA-256 相同的游戏 JAR、BaseMod、ModTheSpire 和 JRE 文件。保留模组制品、日志、录像、状态、截图、配置和其他文件；失败或运行中的测试、联接点、标记／报告不匹配和已修改文件均跳过或拒绝。每次生成独立清理清单，不递归删除目录。实际释放量以工作目录中的 `asset-cleanup-*.json` 为准，前段磁盘数字为迁移时历史值。

本轮该工具额外释放 C 盘 3.55 GiB、D 盘 41.95 GiB，随后核对十三场景的 323 份原始状态、全部录像和模组制品，哈希均保持一致。暂停时 C 盘剩约 18.57 GiB，D 盘剩约 63.48 GiB；新测试继续使用 D 盘。
