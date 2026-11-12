# 二代参考与一代接入边界

本轮核查的一代 Steam build ID 为 `10180494`。本机二代 `release_info.json` 报告 `v0.111.0`、commit `41cef1ea`。这是用户当前本地安装的参考版本，不代表最新公开版本。后续按实际程序集与行为固定规格，不自动跟随更新。

已阅读本机 `sts2.xml` 中同步相关的 API 注释。这里记录设计结论，不收录游戏源码或完整注释。

| 二代机制 | 已核查职责 | 本项目接入状态 |
|---|---|---|
| ActionQueueSynchronizer | 房主确认动作入队顺序，按战斗阶段控制可执行动作；选择完成后的恢复也经过同步 | 独立全局排序已实现；战斗阶段、异步执行和恢复尚未接入 |
| PlayerChoiceSynchronizer | 为玩家的中间选择分配稳定 ID，选择者发送结果，其他端等待对应结果 | 尚未实现；需要脱离一代的共享选牌 UI 状态 |
| CombatStateSynchronizer | 开战前同步玩家状态及 RNG，在同步窗口阻止状态发生变化 | 尚未实现；诊断采集不替代该机制 |
| ChecksumTracker | 在动作边界检测状态差异，提供差异诊断 | 抽象状态 SHA-256 与回环校验已实现；一代完整状态及边界尚未定义 |

独立核心的 `CanonicalState.apply` 现在要求一个动作同步完成。将原版动作塞入 `actionManager` 后立即返回不符合这个约定。正式接入需要设计动作执行泵、可暂停的玩家选择和明确完成边界，届时应演进接口，而不是以动画结束或固定延时假装结算完成。

原版的 `AbstractDungeon.player`、`EnergyPanel.totalCount`、选牌屏幕和动作管理器等存在当前玩家或全局上下文。后续要逐项决定独立玩家状态与共享战斗状态的边界，不能只轮流替换一个全局变量就宣称多玩家支持完成。

一代特有的卡牌、遗物、敌人和事件还需要定义多人作用域。优先保留原版内容语义，参照二代决定队伍级行为；没有对应内容时要形成明确的规则记录。

公开一手参考：

- [联机实现者 Ed Lu 的开发回顾](https://straypixels.net/sts2-multiplayer-timeline/)
- [网络分层说明](https://straypixels.net/sts2-multiplayer-architecture/)
- [确定性同步、校验与调试](https://straypixels.net/sts2-multiplayer-determinism/)
- [ModTheSpire 初始化接口](https://github.com/kiooeht/ModTheSpire/wiki/SpireInitializer)
- [BaseMod 作者仓库](https://github.com/daviscook477/BaseMod)

公开文章反映其发表时的实现。它们作为设计依据，本机 API 和后续实测负责验证具体版本；并不声称本项目已逐行复刻二代实现。
