# 二代参考与一代接入边界

本轮核查的一代 Steam build ID 为 `10180494`。本机二代 `release_info.json` 报告 `v0.111.0`、commit `41cef1ea`。这是用户当前本地安装的参考版本，不代表最新公开版本。后续按实际程序集与行为固定规格，不自动跟随更新。

已阅读本机 `sts2.xml` 中同步相关的 API 注释。这里记录设计结论，不收录游戏源码或完整注释。

| 二代机制 | 已核查职责 | 本项目接入状态 |
|---|---|---|
| ActionQueueSynchronizer | 房主确认动作入队顺序，按战斗阶段控制可执行动作；选择完成后的恢复也经过同步 | 独立全局排序、逐帧 ActionPump 与 2–4 人完成确认已接入；选牌仍阻塞后续动作，未实现二代完整多队列 |
| PlayerChoiceSynchronizer | 为玩家的中间选择分配稳定 ID，选择者发送结果，其他端等待对应结果 | 已按会话、动作、选择编号和拥有者同步；各玩家独立选牌屏幕，二人和四人受控场景验证 |
| CombatStateSynchronizer | 开战前同步玩家状态及 RNG，在同步窗口阻止状态发生变化 | 固定初始配置及依赖指纹握手已实现；任意角色状态传输和通用存档仍未实现 |
| ChecksumTracker | 在动作边界检测状态差异，提供差异诊断 | 受限战斗完成点 SHA-256、原始状态记录和字段差异工具已接入；不是全原版状态格式 |

早期 `CanonicalState.apply` 保留用于纯 Java 传输测试。真实战斗已经改用 `AsyncActionAdapter` 和 `ActionPump`，在队列、选择、会改变牌堆的特效及 Soul 动画均完成后生成摘要；原版动作入队不等于完成。

原版的 `AbstractDungeon.player`、`EnergyPanel.totalCount`、选牌屏幕和动作管理器等存在当前玩家或全局上下文。后续要逐项决定独立玩家状态与共享战斗状态的边界，不能只轮流替换一个全局变量就宣称多玩家支持完成。

一代特有的卡牌、遗物、敌人和事件还需要定义多人作用域。优先保留原版内容语义，参照二代决定队伍级行为；没有对应内容时要形成明确的规则记录。

公开一手参考：

- [联机实现者 Ed Lu 的开发回顾](https://straypixels.net/sts2-multiplayer-timeline/)
- [网络分层说明](https://straypixels.net/sts2-multiplayer-architecture/)
- [确定性同步、校验与调试](https://straypixels.net/sts2-multiplayer-determinism/)
- [ModTheSpire 初始化接口](https://github.com/kiooeht/ModTheSpire/wiki/SpireInitializer)
- [BaseMod 作者仓库](https://github.com/daviscook477/BaseMod)

公开文章反映其发表时的实现。它们作为设计依据，本机 API 和后续实测负责验证具体版本；并不声称本项目已逐行复刻二代实现。


## 2026-11-19 补充核查

本机二代 XML 的 `Player.ReviveBeforeCombatEnd` 说明：多人战斗获胜且仍有其他队友存活时，应在战斗结束回调前复活倒下玩家，以恢复相关遗物钩子。进一步检查同版本程序集该异步方法的执行体，确认死亡分支调用 `CreatureCmd.Heal`，恢复量为 `System.Decimal.One`。

本项目在受限战斗中采用获胜前恢复 1 HP；原版角色伤害和死亡标记仍执行，隔离进程仅拦截会结束整个单人地牢的死亡界面。当前无遗物场景尚未接入完整房间奖励与全部战斗结束钩子，不能据此宣称完整复刻了二代死亡流程。原始程序集和私有审计文件不提交到本仓库。

敌人目标按共享回合和敌人编号轮换，倒下目标会被跳过；这是当前测试规则，尚未实现二代完整敌人目标选择和预告显示。出牌则携带明确敌人编号；目标在排队期间死亡时取消该次出牌，保留卡牌与能量。
