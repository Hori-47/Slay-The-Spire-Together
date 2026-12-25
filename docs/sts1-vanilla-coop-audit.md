# 杀戮尖塔 1（STS1）全量原生机制联机适配审计与统筹规划

> **审计基准**：通过 Javassist 字节码扫描工具对原版 `desktop-1.0.jar`（v2.3.4）全量 **1,293 个顶层玩法类**完成静态审计，并逐项对照当前项目代码与《杀戮尖塔 2》（`sts2.xml`）官方联机架构生成本报告。
>
> **原始扫描数据**：`actions(280)`、`cards(447)`、`events(56)`、`monsters(73)`、`neow(4)`、`orbs(6)`、`potions(44)`、`powers(162)`、`relics(191)`、`rewards(7)`、`rooms(13)`、`shop(5)`、`stances(5)`。

---

## 一、全局结论：全量扫描揪出的关键现状

好消息是：全量 1,293 个类中，约 **85% 的卡牌、药水、能力与遗物**只读写当前 `ActorScope` 内的局部状态，天然无跨玩家冲突；**全量战斗域几乎没有误触局外 RNG 的问题**（唯一触碰 `cardRng` 的 `CardGroup.getRandomCard` 已被战斗内隔离流兜底）。

但全量扫描也**实锤揪出了 14 项高危结构性缺口 / 真机必现 Bug**（其中包含多处**必然死锁、单人存档污染、遗物全队失效、静默跨玩家串态**），按优先级分为 **P0（架构阻断/死锁/数据污染）**、**P1（核心战斗机制与 2 代逻辑对齐）**、**P2（局外体验与边角完整度）** 三层，建议主对话先统一拍板骨架与规则，再按批次一次性落地。

---

## 二、P0 级问题：必现死锁 / 失同步 / 污染单人数据 / 核心奖励缺失

> [!CAUTION]
> 以下 7 项会直接导致实机多人卡死、跨玩家静默错乱或破坏原版单人数据，建议在继续做玩法扩展前优先修清。

### P0-1. `?` 房间（`EventRoom`）房型与事件抽签各自独立，必然死锁
- **STS1 字节码实锤**：`AbstractDungeon.nextRoomTransition()` 在进入 `EventRoom` 时会调用 `EventHelper.roll(AbstractDungeon.eventRng)` 决定它是 `MONSTER / ELITE / SHOP / TREASURE / EVENT`，随后调用 `EventHelper.getEvent()`；同时 `EventHelper.roll()` 直接检查本地玩家的 `Tiny Chest`（每第 4 个 `?` 必变宝箱）与 `Juzu Bracelet`（`?` 不会遇到普通怪）。此外 `nextRoomTransition()` 还会按 `Settings.seed + floorNum` 覆写 `monsterHpRng` / `aiRng` / `shuffleRng` / `cardRandomRng` / `miscRng`。
- **当前代码漏洞**：[NativeCoopSession.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeCoopSession.java) 与 [NativeRoomLifecyclePatch.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeRoomLifecyclePatch.java) 把 `AbstractDungeon.eventRng` 绑定成了每人种子不同的 `PlayerRngSet.events()`。
- **后果**：A 和 B 一起点进同一个 `?` 节点，A 掷出 `MONSTER` 卡在 `CombatStateSynchronizer`，B 掷出 `SHOP/EVENT` 卡在 `ProceedButton` → **100% 永久死锁**；即便两人都掷出 `EVENT`，也可能 A 进战斗事件而 B 进普通事件。
- **对齐 STS2 方案**：
  - 把 **`?` 房型抽签**（`EventHelper.roll`）和**共享/战斗事件的抽签**划归全队共享 `RunRngSet`（或由房主在 `NATIVE_MAP_COMMIT` 时直接下发确定的 `RoomResult` 与共享事件 ID），**事件内部的个人选项随机**继续使用各自的 `PlayerRngSet.transformations()` / `events()`；
  - 对 `Tiny Chest` / `Juzu Bracelet` 明确全队统一规则（例如任一玩家持有则全队生效，或按房主/全队并集在共享 roll 中判定，严禁仅查本地玩家）。

### P0-2. 6 个战斗型事件 + 1 个跳层事件完全绕过联机桥接
- **STS1 字节码实锤**：全量 56 个事件中，恰好 **6 个事件会直接拉起战斗**，且走 `AbstractEvent.enterCombat()` / `AbstractImageEvent.enterCombatFromImage()`（直接给 `EventRoom` 填 `monsters` 并令 `waitTimer = 0`），**完全不经过 `MonsterRoom.onPlayerEntry()`**：
  1. `Colosseum`（竞技场：含两连战 + `enterImageFromCombat` 切回事件图）
  2. `DeadAdventurer`（死去的冒险者：可选继续搜刮直到触发精英战）
  3. `MaskedBandits`（蒙面强盗：交钱 vs 开战）
  4. `MindBloom`（心灵绽放：含打 1 层 Boss 战选项）
  5. `Mushrooms`（蘑菇：开战 vs 回血吃诅咒）
  6. `MysteriousSphere`（神秘球体：打 2 球形体 vs 离开）
- 另有 **1 个强制跨层传送事件**：`SecretPortal`（秘密传送门）直接写 `AbstractDungeon.nextRoom` 并调 `AbstractDungeon.nextRoomTransitionStart()` 瞬移到 3 层 Boss。
- **对齐 STS2 方案**：参照 `sts2.xml` 的 `EventModel.IsShared`（共享投票事件）与 `EventCombatSynchronizer`：
  - 将上述 **6 个战斗事件 + `SecretPortal`** 标记为**共享投票事件**（全员选同一选项后同步推进，防止一人开战一人离开或一人跳 Boss）；
  - 在 `AbstractEvent.enterCombat()` / `AbstractImageEvent.enterCombatFromImage()` 挂 `SpirePatch`，接入 [NativeCombatBridge.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeCombatBridge.java)（并适配 `Colosseum` 战后切回事件而非直接开普通结算屏）。

### P0-3. 怪物逃跑导致战斗永久死锁（`Looter` / `Mugger` / 哥布林小弟）
- **STS1 字节码实锤**：全量扫描共有 **9 个怪物会实例化 `EscapeAction`**：`Looter`、`Mugger`、`AwakenedOne`（邪教徒随从）、`GremlinLeader`（逃跑小弟）、`GremlinFat`、`GremlinThief`、`GremlinTsundere`、`GremlinWarrior`、`GremlinWizard`。原版 `MonsterGroup.areMonstersBasicallyDead()` 检查的是 `m.isDying || m.isEscaping`（以及 `m.escaped`）。
- **当前代码漏洞**：[ResumableVanillaCombatAdapter.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/ResumableVanillaCombatAdapter.java) 的 `monsterAlive(m)` 与 `allEnemiesDefeated()` **只检查了 `isDying` / `isDead` / `halfDead`，完全漏了 `m.escaped` 与 `m.isEscaping`**！
- **后果**：只要盗贼/抢劫犯或哥布林小弟成功逃跑，它虽然离开画面但 `currentHealth > 0`，`allEnemiesDefeated()` 永远返回 `false` → **战斗永远无法结束，直接卡死**。
- **修复**：`monsterAlive` 与 `monsterActiveInTurn` 均须加上 `&& !monster.escaped && !monster.isEscaping`，并在 `canonicalBytes()` 中序列化 `monster.escaped`。

### P0-4. `ActorScope` 漏隔离 5 组跨玩家 `static` 可变字段（同 JVM 静默串态）
- **STS1 字节码实锤**：全量 108 处静态写操作扫描出 **5 组在战斗中会静默跨玩家互相污染的 `static` 字段**：
  1. `CentennialPuzzle.usedThisCombat`（`static boolean`！A 首次掉血抽 3 牌后，会把 B 的百年积木也标成已触发）
  2. `OrangePellets.ATTACK` / `OrangePellets.SKILL` / `OrangePellets.POWER`（3 个 `static boolean`！A 打出的牌类型会直接累加或重置 B 的橙色药丸）
  3. `ExhaustAction.numExhausted`、`PutOnDeckAction.numPlaced`、`PutOnBottomOfDeckAction.numPlaced`（当前 `ActorScope` 只隔离了 `DiscardAction.numDiscarded` 和 `DrawCardAction.drawnCards`，漏了这三个静态计数）
  4. `TheBombPower.bombIdOffset`（`static int`，随炸弹生成全局递增，需纳入隔离或确定性重置）
  5. `GameActionManager.playerHpLastTurn`（`Actor` 已自动保存 `GameActionManager` 所有 `static int`，但 `END_TURN` 路径未按原版 `GameActionManager.endTurn()` 刷新 `playerHpLastTurn = player.currentHealth`）
- **修复**：全部纳入 `ResumableVanillaCombatAdapter.Actor` 与 `ActorScope` 的进入/退出保存恢复列表，并将 `CentennialPuzzle` / `OrangePellets` 状态写入 `canonicalBytes()`。

### P0-5. 战斗内丢失精英/Boss 房型身份 + 战后漏掉药水掉落与肉骨头回血
- **STS1 字节码实锤**：
  1. [ResumableVanillaCombatAdapter.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/ResumableVanillaCombatAdapter.java#L190) 中 `room` 永远是 `new MonsterRoom()`（**永远不是 `MonsterRoomElite` / `MonsterRoomBoss`，且 `room.eliteTrigger` 永远为 `false`**），同时适配器从未调用 `relic.beforeEnergyPrep()`。
     - **直接失效的遗物**：`PreservedInsect`（精英 -25% HP）、`Sling`（精英 +2 力量）、`SlaversCollar`（精英/Boss +1 费，依赖 `beforeEnergyPrep()` + `eliteTrigger`）。
  2. `AbstractRoom.endBattle()` 负责触发 **`MeatOnTheBone.onTrigger()`**（不在 `player.onVictory()` 里），当前适配器 `runVictoryHook()` 只调了 `player.onVictory()` → **肉骨头战后回血完全不触发**。
  3. [NativeCombatBridge.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeCombatBridge.java) 战后只调用了 `room.addGoldToRewards(goldAmt); room.dropReward(); combatRewardScreen.open();`，**从未调用 `room.addPotionToRewards()`**（原版是在 `AbstractRoom.update()` 里调的） → **玩家战后永远不会掉落药水**（连白兽雕像也不掉！）。
  4. `LizardTail.setCounter(-2)` 会调用 `this.usedUp()`；但 [VanillaRngBridge.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/VanillaRngBridge.java) 与适配器恢复遗物时只赋值了 `inst.counter = re.counter`，**没有调 `inst.setCounter(re.counter)`** → 蜥蜴尾巴（以及其他 `-2` 用尽遗物）在下一场战斗会**重置为未消耗，无限复活**！

### P0-6. 单人偏好文件 `playerPref` 泄露（`NoteForYourself` 与 `SpireHeart`）
- **STS1 字节码实锤**：`AbstractDungeon.nextRoomTransition()` 在离开 `NoteForYourself` 事件时直接向 `CardCrawlGame.playerPref` 写入存牌，`NoteForYourself.initializeObtainCard()` 直接读单人存牌槽；`SpireHeart` 也会读写 `playerPref`。
- **当前代码漏洞**：[NativeSaveIsolationPatch.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeSaveIsolationPatch.java) 只拦截了 `SaveAndContinue`，没有拦截 `playerPref` 写入，也没有从联机事件池移除 `NoteForYourself`。
- **修复**：联机下从事件池剔除 `NoteForYourself`（单人跨局存牌与联机规则冲突），并屏蔽联机态 `SpireHeart` 写入 `playerPref`。

---

## 三、P1 级问题：核心战斗机制与 STS2 联机规则对齐

> [!IMPORTANT]
> 以下 5 项均涉及核心状态机或跨玩家战斗语义，建议在 P0 之后作为**核心骨架统一重构**一次性收口，而不是逐张牌打补丁。

### P1-1. 回合劫持与额外回合状态机（`Vault` / `Conclude` / `Meditate` / `TimeWarpPower`）
- **全量字节码命中（仅此 4 处，无漏网）**：
  - `PressEndTurnButtonAction`（3 张牌）：**`Vault`（腾跃）**、**`Conclude`（结末）**、**`Meditate`（冥想）**。
  - `SkipEnemiesTurnAction`（1 张牌）：**`Vault`（腾跃）**。
  - 直接调 `GameActionManager.callEndTurnEarlySequence()`（1 个怪物能力）：**`TimeWarpPower`（时间吞噬者 12 张牌）**。
  - 直接调 `EndTurnButton.disable(true)`（2 处）：**`SmokeBomb`**、**`TimeMazePower`**（仅特殊模式）。
- **当前问题**：
  1. `PressEndTurnButtonAction` 调 `callEndTurnEarlySequence()` → `endTurnButton.disable(true)`，**不会触发适配器的 `END_TURN` 弃牌和结束流程**，导致 `Conclude` / `Meditate` / `Vault` 无法正确结束该玩家回合；
  2. `Vault` 写全局 `room.skipMonsterTurn = true`，会导致**全队**多一回合、清空**全队**护甲并推进**全队**回合增减益；
  3. `TimeWarpPower` 满 12 张牌时，仅尝试结束当前出牌者的回合，其他队友仍能继续出牌。
- **对齐 STS2 方案（参照 `sts2.xml` 的 `CombatManager.PlayersTakingExtraTurn` & `PaelsEye`）**：
  - **额外回合集合**：在适配器中新增玩家级标记 `actor.extraTurnPending`（写入 `canonicalBytes()`，升级序列化版本号如 `/v6`）；打出 `Vault` 时仅给打出者标 `extraTurnPending = true`（不设全局 `room.skipMonsterTurn`），并把 `PressEndTurnButtonAction` / `endTurnQueued` 统一路由到当前玩家的真实 `END_TURN` 流程；
  - **额外回合循环**：全员结束回合时，若存在 `extraTurnPending` 玩家，**暂不进怪物回合**，保留其他玩家格挡、手牌、能量与回合增减益不变，仅对这些玩家依次执行 `atEndOfRound()` → `loseBlock()` → `GameActionManager.turn++` → 充能抽牌 → `startOfTurn`（含与 `Blasphemy` `EndTurnDeathPower` 的正确联动：额外回合开始时直接触发观者自爆）；待所有额外回合结束且无新 `extraTurnPending` 时，再正常进入怪物回合；
  - **时间吞噬者（`TimeWarpPower`）**：满计数时，对**所有尚未结束回合的存活玩家**统一触发 `END_TURN` 并进入怪物回合（需与用户拍板：保持 12 张全队共享，还是按人数/个人调整）。

### P1-2. 烟雾弹逃跑（`SmokeBomb`）与战斗中复活语义
- **STS1 字节码实锤**：`SmokeBomb.use()` 设 `room.smoked = true`、`player.isEscaping = true`、`endTurnButton.disable()`（Boss 战禁用，检查 `monster.type == BOSS`）。
- **当前问题**：适配器完全忽略 `room.smoked` 与 `player.isEscaping`，喝烟雾弹后角色消失但战斗不会结束。
- **需要拍板的联机规则**：
  - 方案 A（推荐，贴近原版协作）：单人喝烟雾弹立即**全队脱离战斗**（无奖励直接回地图，Boss / 不可逃跑战禁用）；
  - 方案 B：仅喝药水者撤离本场战斗，队友继续打完（会带来奖励归属与观战界面复杂度）。

### P1-3. 战斗内全部 34 个选牌弹窗 Action 的并发挂起与多选 UI
- **全量字节码清单（34 个战斗 Action）**：
  - `HandCardSelectScreen.open`（15 个）：`Armaments`, `Discard`, `DualWield`, `Exhaust`, `Forethought`, `GamblingChip`, `Immolate`, `Nightmare`, `PutOnBottomOfDeck`, `PutOnDeck`, `Recycle`, `RetainCards`, `Setup`, `Bend`, `Contemplate`。
  - `GridCardSelectScreen.open`（14 个）：`AttackFromDeckToHand`(SecretWeapon), `BetterDiscardPileToHand`(Hologram/LiquidMemories), `BetterDrawPileToHand`(Seek), `DiscardPileToHand`, `DiscardPileToTopOfDeck`(Headbutt), `Exhume`, `MeditateAction`, `OmniscienceAction`, `ScryAction`, `SeekAction`, `SkillFromDeckToHand`(SecretTechnique), `DeckToHand`, `Cache`, `Clarity`。
  - `CardRewardScreen`（5 个）：`ChooseOneAction`(Wish/StancePotion), `ChooseOneColorless`, `CodexAction`(Nilry's Codex), `DiscoveryAction`(Discovery/各选牌药水), `ForeignInfluenceAction`。
- **当前实锤漏洞**：
  1. **`BATTLE_START` 阶段非房主弹窗崩溃**：玩家 B 如果带有 `GamblingChip`（开局换牌）、`Toolbox`（开局 3 选 1）或 `Enchiridion`，在 `BATTLE_START` 并行 `poll()` 时触发 `pendingChoice()`，因 `active.owner` 固定为 `actorAt(0)`，校验 `if (active.executionActor != owner)` 会**直接抛出 `IllegalStateException` 崩溃**！
  2. **多选 UI 缺失**：[NativeCombatBridge.java](file:///C:/Users/Default.LAPTOP-MGSVI398/Documents/Codex/2026-11-12/new-chat/outputs/spire-coop/mod/src/main/java/io/spirecoop/mod/NativeCombatBridge.java) 目前点一张选择卡就立刻发送 `PlayerChoice`，无法完成 `Prepared+`（选 2）、`Seek+`（选 2）、`Meditate+`（选 2）、`GamblingChip`（选 0~N）、`Purity`（选至多 3/5）、`Scry`（选 0~N）的**多选勾选 + 确认提交**；
  3. **`CodexAction` 读的是 `discoveryCard`**：字节码已证实 `CodexAction` 调 `customCombatOpen` 后读的是 `cardRewardScreen.discoveryCard`（并非已废弃的 `codexCard`），适配器 `resume()` 里的 `isDiscovery` 分支天然兼容，但需确保 `chooseOne`/`discovery` 校验和取消/跳过逻辑完整。

### P1-4. 共享战场上的跨玩家遗物与怪物特殊绑定
- **击杀触发遗物只发给补刀者**：`AbstractMonster.die()`、`Darkling.damage()`、`AwakenedOne.damage()` 仅遍历当前 `ActorScope` 玩家的 `relics` 调 `onMonsterDeath` → 队友补刀时，其他玩家的 **`GremlinHorn`（抽 1 牌 +1 费）** 与 **`TheSpecimen`（转移中毒）** 不会触发！建议怪物死亡时广播触发全队所有存活玩家的 `onMonsterDeath(monster)`。
- **青铜球偷牌归还错人（`StasisPower.onDeath`）**：字节码实锤 `StasisPower.onDeath()` 把偷走的牌还给 `AbstractDungeon.player`（即**补刀者**），若队友击杀青铜球，失主永久丢牌、队友获得异职业卡并可能触发 `Unregistered card` 崩溃！
  - **修复**：在 `ApplyStasisAction` 偷牌时记录 `stasisOwnerByPower`（或 `stasisOwnerByMonster`），归还时切回原失主的 `ActorScope`；并且可选择让 `ApplyStasisAction` 只偷随机/首位有牌玩家（并在 `canonicalBytes()` 中序列化失主映射）。
- **战前作用于共享怪物的遗物**：`PreservedInsect`、`NeowsLament`、`BagOfMarbles`、`RedMask`、`TwistedFunnel`、`PhilosopherStone`、`Brimstone` 均在 `atBattleStart` / `atTurnStart` 操作共享 `room.monsters`。需确认：
  - 同步 `room` 的真实房型（`MonsterRoomElite` / `MonsterRoomBoss`）并设置 `room.eliteTrigger`；
  - 在 `prepareSinglePlayerBattle` 中正确调用 `relic.beforeEnergyPrep()`（修复 `SlaversCollar`）；
  - 明确多个玩家同持 `NeowsLament` / `PreservedInsect` / `PhilosopherStone` 时是否按每人各自触发一次（原版自然叠加最直观，或 `NeowsLament` 仅消耗 1 人的计数）。
- **怪物直读 `AbstractDungeon.player` 的 2 处特殊数值逻辑**（其余 20 处已查清均无害或天然正确，例如 `RunicDome` 与观者 `Wrath` 双倍受伤均已天然按本地/各自玩家生效）：
  - `Hexaghost.takeTurn()`（Divider 按 `player.currentHealth / 12 + 1` 计算段数伤害）：目前只读 `firstLivingPlayer()`，可确认保持“按首位/全队平均/最高血量”，或每名玩家按自身血量各自算 Divider；
  - `SpireShield.takeTurn()`（根据 `player.orbs` 是否非空决定减集中还是减力量）：目前读 `firstLivingPlayer()`，若队伍里既有战士又有机器人，建议改为“全队任一玩家有充能球槽则随机/或按每个玩家自身职业分别施加减力量或减集中”。

### P1-5. `canonicalBytes()` 版本化与状态完整性
- 当前 `ResumableVanillaCombatAdapter.canonicalBytes()` 为 `v5`。落实上述 P0/P1 骨架升级时，建议统一升级为 **`v6`**，一次性补齐：
  - `monster.escaped`
  - `actor.extraTurnPending` / `inExtraTurn`
  - `CentennialPuzzle.usedThisCombat`、`OrangePellets` 三标记、`ExhaustAction.numExhausted`、`PutOnDeckAction.numPlaced`、`PutOnBottomOfDeckAction.numPlaced`
  - `StasisPower` 原失主映射
  - `room` 房型（普通 / 精英 / Boss / 事件战斗）与 `eliteTrigger`

---

## 四、P2 级问题：局外体验、遗物细节与 UI 打磨

1. **`WingBoots`（飞鞋，遗物 ID `WingedGreaves`）全队同步提示、全员可选票与扣次**：
   - **字节码实锤**：原版全游戏仅有 `MapRoomNode.wingedIsConnectedTo(MapRoomNode)`、`MapRoomNode.update()` 和 `DungeonMapScreen.updateControllerInput()` 读取本地 `player.hasRelic("WingedGreaves")` 及 `counter > 0`，并且正是 `wingedIsConnectedTo` 驱动了所有下一层节点的高亮呼吸提示（`highlighted`）与可点击判定。
   - **架构侵入度评估**：**极低（约 35 行增量代码，零架构破坏，无需移除遗物池）**——复用现有 `partySnapshots` 同步通道，不新增网络协议，完全不触碰战斗核与 `canonicalBytes()`。
   - **联机实现规格**：
     - 任一玩家获得/消耗 `WingedGreaves` 时立刻广播 `broadcastLocalHudStatus()`，使 `NativeCoopSession.anyPlayerHasWingedGreavesCharges()` 在所有端实时一致；
     - 在 `MapRoomNode.wingedIsConnectedTo` 挂 `SpirePatch`（并兼容 `DungeonMapScreen.updateControllerInput`）：只要**队伍中任意一名玩家持有 `WingedGreaves` 且 `counter > 0`**，所有客户端（包括未持有该遗物的队友）的下一层全节点均同步亮起可抵达提示，且**所有玩家均可在地图上直接点击/投票选择任意跨线节点**；
     - 当 `NativeCoopSession.applyMapCommit()` 实际落地的是跨线节点（`curr != null && !curr.isConnectedTo(target)`）时，按队伍固定顺序（`roster` 序）扣除**第一位仍有剩余次数的持有者** 1 次计数（`counter - 1`，归零时调用 `setCounter(-2)` 标记用尽，不浪费多名持有者的次数）并广播刷新全队提示状态。
2. **局外拾取即弹二级界面的遗物防抢跑**：`Astrolabe`、`EmptyCage`、`DollysMirror`、`BottledFlame/Lightning/Tornado`、`CallingBell`、`PandorasBox`、`Cauldron`、`Orrery`、`TinyHouse`、`WarPaint`、`Whetstone` 均在 `onEquip`/`update` 拉起 `gridSelectScreen` 或 `combatRewardScreen` 并消耗 `miscRng`。需确保：
   - 存在打开的二级弹窗（`AbstractDungeon.isScreenUp`）时禁止提前点 `ProceedButton` 准备；
   - 关闭弹窗后立刻执行 `session.captureLocalPlayerRng()`，防止 `miscRng` 计数器丢失。
3. **重连/读档时恢复 `ShopScreen.purgeCost`**：`ShopScreen.purgeCost` / `actualPurgeCost` 为 `static`，断线重连或读档时需从 `PlayerSyncSnapshot.purgeCost()` 同步回写。
4. **Act 3 Boss 战后 → `SpireHeart` / `TheDoor` → Act 4 完整闭环**：结合 `ProceedButton` 全员 3 钥匙门槛与 A20 双 Boss，在双进程真游戏下跑通 Act 3 Boss → Act 4 `SpireShield/SpireSpear` → `CorruptHeart` → `TrueVictoryRoom`。
5. **UI 体验小打磨**：
   - 去掉联机模式下敌怪头顶多余且会遮挡飘字的 `-> ALL` 文本（保留旧单目标夹具的 `-> A`/`-> B`）；
   - 支持战斗内直接鼠标点击顶栏药水使用（当前已支持 `F1–F5` 快捷键）；
   - 探索 2 代风格轻量队友提示（如队友当前鼠标悬停卡牌/目标指示，对应 `sts2.xml` `PeerInputSynchronizer` / `NRemoteTargetingIndicator`）。

---

## 五、建议的统筹推进批次（供主对话直接执行）

为了避免一次改动过大导致回归难定位，建议主对话按以下 **4 个清晰批次**推进，每批均配套双进程真游戏自动化断言：

1. **Batch 1 — P0 生存底线修复（先彻底消除卡死、死锁与单人存档污染）**
   - `?` 房间房型与共享事件改走共享 `RunRngSet`/房主决议 + 统一 `TinyChest`/`JuzuBracelet`；
   - 拦截 6 个战斗事件（`Colosseum`/`DeadAdventurer`/`MaskedBandits`/`MindBloom`/`Mushrooms`/`MysteriousSphere`）与 `SecretPortal` 为共享投票事件并接入 `NativeCombatBridge`；
   - 修复 `monster.escaped` 死锁、补全 5 组 `ActorScope` 静态字段隔离、还原战斗房型（`eliteTrigger`/Boss/`beforeEnergyPrep`）、补齐战后药水掉落 & `MeatOnTheBone` & `LizardTail.setCounter(-2)`、禁用 `NoteForYourself` 并隔离 `playerPref`。
2. **Batch 2 — P1 核心状态机升级（回合拓扑 + 弹窗 + 逃跑，升 `canonicalBytes` v6）**
   - 实现 2 代 `PlayersTakingExtraTurn` 玩家级额外回合状态机（`Vault`、`Blasphemy` 联动）+ 统一 `PressEndTurnButtonAction`（`Conclude`、`Meditate`）+ `TimeWarpPower` 全队结束回合；
   - 修复 `BATTLE_START` 非房主选牌弹窗崩溃（`GamblingChip`/`Toolbox`）并补齐战斗内多选勾选 UI（`Prepared+`/`Seek+`/`Scry`/`GamblingChip`）；
   - 实现 `SmokeBomb` 逃跑机制。
3. **Batch 3 — P1 共享战场遗物与怪物联动收口**
   - 广播 `onMonsterDeath` 给全队存活玩家（`GremlinHorn` / `TheSpecimen`）；
   - 修复 `StasisPower` 归还给原失主；
   - 统一 `Hexaghost` Divider 与 `SpireShield` 减力量/减集中策略。
4. **Batch 4 — P2 局外细节、视觉打磨与高危机制专项回归套件**
   - `WingBoots` 扣次、二级弹窗 `ProceedButton` 保护、`ShopScreen.purgeCost` 恢复、隐藏 `-> ALL`、药水鼠标点击；
   - 新增一批高危专项双进程测试（`Vault` 双观者额外回合、盗贼逃跑、`CentennialPuzzle`/`OrangePellets` 双持隔离、`GamblingChip`/`Prepared+` 多选、精英战 `PreservedInsect` + 战后药水掉落、战斗事件 `MaskedBandits`/`Colosseum`）。

---

## 六、已拍板的联机规则决策（主对话直接按此执行）

以下规则已由用户确认，Batch 1–4 实现与断言直接遵循：

1. **时间吞噬者（`TimeEater` 时钟）**：**按人数放宽**（全队共享总计 `12 × 玩家人数` 张牌，例如 2 人 24 张、3 人 36 张、4 人 48 张；打满后立刻对所有尚未结束回合的存活玩家统一强制结束回合，并给怪物加力量进怪物回合；若实机体感偏宽，可将系数抽为常量便于微调）。
2. **烟雾弹（`SmokeBomb`）**：任一玩家在非 Boss 战使用，立即触发**全队一起逃跑，且全队均无战后奖励**（直接返回地图进入下一节点）。
3. **战前影响共享怪物的遗物**：
   - **`NeowsLament`（涅奥的哀恸）**：无论队伍中多少人持有，**全队总共只在前 3 场战斗生效**（每进入一场战斗，所有持有者的 `NeowsLament` 计数器同步减 1，不能接力叠加到 6 场）。
   - **`PreservedInsect`（昆虫标本）**：**不叠加**（队伍中只要有 ≥1 名玩家持有，精英怪统一按 1 次 `-25%` 结算最大/当前血量）。
   - **`PhilosopherStone`（贤者之石）**：**叠加**（每名持有者各自使所有敌怪开局 `+1` 力量；`Brimstone` 硫磺同理，每回合每名持有者各自加 2 力量并给敌怪 `+1` 力量）。
4. **六火亡魂 `Divider` 与 4 层 `SpireShield`**：
   - **六火亡魂（`Hexaghost`）**：`Divider` 段伤按**全体存活玩家的平均当前血量**计算（`floor(avgLivingHp / 12) + 1`），再由全体存活玩家各自按自身护甲/易伤/姿态/无实体独立承受 6 段伤害。
   - **4 层尖塔之盾（`SpireShield`）**：减益按原有逻辑**对每个角色分开独立处理**——有充能球槽的角色（如故障机器人或棱镜拿到球槽者）减 1 集中，无球槽的角色减 1 力量。

### 附：2 个已设默认方案的局外细枝末节（如无异议直接按默认实现）
- **`?` 房间遗物（`TinyChest` / `JuzuBracelet`）**：为避免队伍进不同房间死锁，默认**任一玩家持有即全队生效**——`JuzuBracelet` 任一人持有则全队 `?` 不遇普通怪；`TinyChest` 任一人持有则按全队共享的 `?` 计数每第 4 个全队同进宝箱房（不叠加加速）。
- **`WingBoots`（飞鞋 `WingedGreaves`）**：**已明确规则**——只要队伍中任意一名玩家持有且有剩余次数（`counter > 0`），**所有玩家**的地图下一层可选节点高亮提示全部同步亮起，且**所有玩家都能直接投票选择任意下一层跨线路径**；实际跨线移动时按 `roster` 顺序仅扣除第一位有余次持有者的 1 次计数（归零调 `setCounter(-2)`）并即时广播刷新全队地图提示。
- **6 个共享战斗事件 + `SecretPortal` 投票分歧**：默认参照 2 代机制——全员均已投票后，若选项一致直接执行；若选项不一致，则用共享 `RunRngSet` 在大家投过的选项中确定性随机抽选一项执行（也可视体验改为要求全员改投一致）。

