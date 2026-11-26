# 二代联机架构与一代引擎适配核查

本次仅做静态审计，没有启动游戏、修改战斗实现或恢复整批测试。结论是：已核查部分没有显示必须使用 Godot 才能实现的同步机制，但二代代码不能原样装入一代。可迁移的是数据归属、队列调度、同步边界及生命周期规则；需要重写 Java 兼容层，是否覆盖全原版内容仍待实测。

## 证据与版本

本机二代现为 v0.113.1、commit d09d48e5，已不同于上次参考的 v0.111.0。程序集 SHA-256 为 `62ecbe91093e1fa862de4329aac865209dcb297804caf0f0520d92d8c0b4a9c3`。本次读取随程序集提供的 XML 注释，使用 PE 元数据与 IL 指令解析核对类型、字段及关键调用；没有加载执行游戏程序集。私有审计脚本、摘录和指令输出位于 `D:\Codex\spire-coop\audit-20261123`，不提交游戏原文。

重点检查 Player、PlayerCombatState、CardModel、CombatState、GameAction、ActionQueueSet、ActionExecutor，包括 ExecuteActions 的编译后异步状态机。对照一代已有本地反编译审计中的 DrawCardAction、DiscardAction、AbstractPlayer，以及当前模组的 ActionPump、ActorScope。该范围不是对二代所有调用的完整依赖分析。

作者 Ed Lu 的公开开发回顾说明，二代采用自定义网络架构，玩法逻辑在 C# 中，Godot 节点用于表现，项目不适合直接使用 Godot 内建多人系统。本次直连文章返回 403，已通过搜索索引核对该段；具体实现以本机程序集与 XML 为依据。参考：https://straypixels.net/sts2-multiplayer-timeline/ 和 https://straypixels.net/sts2-multiplayer-architecture/ 。

## 已核实的二代设计

Player 具有 NetId、PlayerRng、PlayerCombatState、Deck、Relics 等成员；PlayerCombatState 分别持有手牌、抽牌堆、弃牌堆、消耗堆、能量、法球队列、TurnNumber 和 Phase。CardModel 有明确的 Owner。共享 CombatState 保存玩家集合、敌人、RoundNumber 与 CurrentSide。上述类型的元数据支持“独立玩家状态加共享战斗状态”，不能用单个轮换的当前玩家字段代替其所有语义。

二代 XML 特别说明 GameAction 与一代同名概念不同：二代以出牌、喝药、结束回合等输入为外层动作，内部伤害、格挡等效果由 Commands 执行。一代原版动作则通常是这些小效果。本项目应保留原版效果动作，在其外层定义同步动作，而非把每次伤害都做成网络输入。

ActionQueueSet 每名玩家一个队列。GetReadyAction 的注释规定跳过等待选择的队列，从其余队首取最小动作编号；IL 确认读取队列集合、拥有者、动作状态与编号。PauseActionForPlayerChoice 释放当前执行位置，使其他就绪队列能够推进。ResumeActionWithoutSynchronizing 的 IL 确认调用 GetAndIncrementActionId，再恢复动作。注释解释恢复时分配新编号，避免选择消息的到达时机使新恢复动作抢到已有动作之前。编号由各端依相同同步消息顺序确定性生成，不能简单假定所有动作编号都逐个由网络传送。

ActionExecutor 存在单个 CurrentlyRunningAction；ExecuteActions 的异步状态机调用 GetReadyAction、GameAction.Execute、完成回调及胜利检查。因此这里的多人同时操作不等同于让多个线程任意并发修改共享敌人。它使用可暂停和恢复的调度。

CombatManager 的 SetupPlayerTurn 注释明确：某人的回合准备因选择暂停时，其他玩家可以继续准备乃至出牌。DoTurnEnd 也传递独立选择上下文；回合结束分为可能包含选择的阶段和不能再包含选择的清理阶段。新版本还用 CombatId／捕获的 CombatTurnState 防止旧战斗异步工作影响下一场战斗。这些生命周期细节尚未全部追踪 IL，属于当前版本明确记载的设计约束。

## 引擎差异的实际位置

队列与玩家等已检查核心类型不是 Godot Node 子类，但这不代表整个玩法层完全没有 Godot 依赖。ActionExecutor.ExecuteActions 的正常运行分支实际调用 Godot.Engine.GetMainLoop、ProcessFrame 和 ToSignal，等待后继续检查任务状态；另有 NonInteractiveMode 分支直接等待动作任务。

迁移时应把这种帧等待接到一代游戏线程的 update／逐帧调度。C# Task 与 async/await 不必机械翻译成 Java 后台线程；一代动作本身已有跨帧状态，可通过明确的运行、等待选择、就绪恢复、完成、取消状态实现对应行为。这是适配方案推论，尚未用真实多队列战斗验证。

更大的差异在一代全局状态。DrawCardAction 多处读取 AbstractDungeon.player，另有静态 drawnCards；DiscardAction 同时持有玩家引用、读取全局选牌屏幕，并使用静态 numDiscarded。即使为每人保存一个 GameActionManager，后续帧、遗物回调和影响牌堆的特效仍可能访问错误上下文。因此需要统一的拥有者传递和全局访问兼容层，覆盖动作及延后回调；不能只替换出牌瞬间的 player，也不能只加网络广播。

## 当前原型需要调整的重点

已有房主排序、输入动作封装、稳定 ID、选牌编号、状态诊断与原版动作执行可以保留。ActorScope 可作为兼容基础，但其覆盖尚受限定内容约束。应优先补足对象归属、共享／独立状态划分和延后动作的拥有者传播，再扩展普通内容。

当前 ActionPump 只有一个 current 和一个 pendingChoice；选择会阻塞整个执行器。若要接近二代，必须改为每玩家独立外层队列及可恢复执行上下文，确定性选取就绪动作，并同步恢复排序。原版内部效果队列继续复用。这里不只是新增几个分支：当前按连续完成序号确认的协议，也要区分输入顺序、调度事件顺序与动作身份，不能默认动作总按最初编号完成。

当前 canonicalBytes 要求所有动作和选择已空闲。若 A 正在选择而 B 已完成动作，该假设不再成立。状态模型至少要说明如何覆盖 A 的暂停动作、候选牌、阶段和队列状态，以及在哪些一致边界采样。否则两端表面上完成了 B 的动作，也不能证明之后恢复 A 会一致。

无需为了二代引擎而迁移一代至 Godot，也没有理由默认重写每张卡的效果。但不能承诺仅靠现有 ActorScope 就能自动支持全部原版内容；一般遗物、复杂选择、玩家间影响及跨战斗清理仍是高风险边界。

## 建议的下一步验收

先固定本次参考版本的机制规格，不自动把二代新增内容或数值规则移入一代。先以纯 Java 验证各玩家队列、恢复新编号、取消和重放顺序，再接真实原版战斗。

最小关键实验：A 使用生存者停在弃牌选择，B 仍能完成伤害／抽牌和回合操作；A 随后选择并恢复，双方牌堆、能量和触发归属正确。第二组覆盖两人同时等待选择、选择结果反向到达和暂停期间候选状态变化的明确处理。第三组覆盖暂停期间战斗结束／角色死亡，以及旧场景动作不得进入下一战斗。所有实验都要在独立进程与不同动画速度下核对调度记录和状态，并能离线回放。

现有双人完整战斗通过，只证明有限内容的原版结算可跨网络确定性执行，不能替代上述多队列可行性验证。应先通过这些实验，再决定批量扩展内容的兼容策略。
