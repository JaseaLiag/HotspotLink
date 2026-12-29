# HotspotLink · 热点联动

Android 14 上根据 Wi-Fi 和热点状态自动切换个人热点。安装在提供热点的安卓手机上，使用系统已有的热点名称和密码。项目独立于 AirSIM，不包含 AirSIM 的应用或配对信息。

## 1.1 · Shizuku 版

Wi-Fi 断开满 5 秒后请求开启热点，重新连接时请求关闭。只按安卓的 Wi-Fi 状态判断，不确认 iPhone 的连接或 VoWLAN。关闭热点会让连接的设备掉线。启用前请设置密码，并留意移动流量。

[版本与安装包](https://github.com/JaseaLiag/HotspotLink/releases/tag/v1.1) · [设置、锁屏验证与源码构建](docs/guide-1.1.md)

测试版。已验证签名和纯 Kotlin 规则，仍需实机测试。
