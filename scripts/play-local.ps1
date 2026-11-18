param([string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
Write-Host '启动两个隔离的本机战斗窗口；用 Alt+Tab 切换玩家。'
Write-Host '鼠标点击手牌或数字键出牌；选牌时同样操作；E 结束回合。'
Write-Host '当前只支持限定卡牌的测试战斗，没有地图、奖励和存档。'
Write-Host '窗口在胜利后自动关闭，最长测试时间为 30 分钟。'
& (Join-Path $PSScriptRoot 'network-combat-test.ps1') -SettingsFile $SettingsFile -Interactive
