# HotspotLink · 热点联动

Android 14 上根据 Wi-Fi 和热点状态自动切换个人热点。安装在提供热点的安卓手机上，使用系统已有的热点名称和密码。项目独立于 AirSIM，不包含 AirSIM 的应用或配对信息。

## 选择版本

| 版本 | 适用场景 | 控制方式 |
| --- | --- | --- |
| [1.4](https://github.com/JaseaLiag/HotspotLink/releases/tag/v1.4) | 普通自动切换或 iPhone 独用热点与 AirSIM 联动 | 默认优先 Root，失败尝试已授权的 Shizuku。可手动固定 |
| [1.1](https://github.com/JaseaLiag/HotspotLink/releases/tag/v1.1) | 按安卓 Wi-Fi 连接状态切换 | 仅 Shizuku |

两个版本使用相同包名和签名。1.4 可从 1.1 升级，不建议降级。安装时从 Releases 选择对应的 Android14 APK。只向信任的软件授予 Root 或 Shizuku 权限。

## 使用 1.4

1. 给安卓个人热点设置密码。在 iPhone 上保存路由器和热点并开启自动加入。请先暂停其他自动控制热点的工具。
2. 在安卓上安装「热点联动」。新安装默认普通模式，Wi-Fi 断开 5 秒开热点，重新连接即关。
3. 使用 Android AirSIM Standalone 时，可勾选「AirSIM 联动」。如果热点只供一台 iPhone 使用，再勾选「优先外部 Wi-Fi」。启用自动切换后检查实际运行方式和活动记录。
4. 联动模式下，Wi-Fi 断开或检测到 VoWLAN 服务停止满 5 秒，或连续 45 秒没有匹配活动，请求开热点。尝试回到路由器时，安卓验证外部网络稳定、仅有一台热点设备且近期存在活动后，可暂关热点。若未观察到恢复，将请求重开。

试切会短暂断网，系统操作可能延迟，热点可能消耗移动流量。iPhone 由 iOS 自行选网。设备数不能确定连接的是哪台手机，AirSIM 活动也无法证明 iPhone 已联网。请避开通话和重要下载。

## 构建及验证

- [1.4 设置、试切限制和测试方法](docs/guide-1.4.md)
- [1.1 基础版说明](docs/guide-1.1.md)
- [1.4 本地验证记录](TEST-RESULTS.txt)

测试版。已检查签名和规则，尚未完成 Android、iPhone 两端真机验收。请在仓库根目录用 Android Studio 打开项目。签名私钥不随源码提供。
