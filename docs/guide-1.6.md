# 热点联动 1.6 · Android 14 测试版

适合一台 iPhone 独用安卓热点，回家后希望自动改连路由器的场景。应用安装在 GT5 Pro，签名及包名与 1.5 相同。无需修改 AirSIM 或安装 iPhone 伴侣应用。尚未在 RMX3888、定制 AirSIM Build 160 或真实 iPhone 上验收。

## 1.6 锁屏时离开 Wi-Fi

1. 在没有通话和重要下载时暂停旧版，覆盖安装，保留原来的 Root 或 Shizuku 选择。确认首页的控制方式已连接。
2. 在「锁屏待机」点「允许锁屏运行」，按系统提示允许忽略电池优化。在系统应用管理中也允许热点联动后台运行和自启动。如果界面显示「精确唤醒可用」，无需再授权。否则点「允许精确唤醒」，在系统的「闹钟和提醒」里允许，返回应用确认。授权可选，未授权时系统唤醒可能更晚。
3. 若过去常在亮屏后才发现断网，可以勾选「锁屏漏报补检」。该选项默认关闭。开启后，仅当熄屏、系统仍显示连接着 Wi-Fi 且未开启飞行模式时，约每 5 分钟补查一次。系统可能推迟补检，补检也会增加耗电。检测到断网后仍按 5 秒规则执行。
4. 启用自动切换，拔掉充电线并熄屏。等一段时间后，在另一台设备上关闭测试 Wi-Fi，保持安卓熄屏，在 iPhone 的无线局域网页面观察热点是否出现。再解锁查看安卓「最近记录」。在另一次测试中 5 秒内连回 Wi-Fi，确认已取消此次断网触发。AirSIM 静默等独立规则仍然适用。

### 如何判断延迟发生在哪一步

| 最近记录 | 含义 |
| --- | --- |
| 熄屏或深度待机，断网回调、默认网络变化或 Wi-Fi 广播 | 应用在亮屏前已经发现断网 |
| 亮屏复查 · 发现 Wi-Fi 断开 | 应用到亮屏时才检测到断网。检查后台权限，可尝试锁屏漏报补检 |
| 到期延迟 | 相对计划执行时刻的偏差，毫秒计。检查精确唤醒和电池豁免 |
| 热点未确认或控制服务断开 | 检查 Root 或 Shizuku 授权、系统热点限制及后续重试结果 |
| 开启热点 · 已确认或已符合规则 | 安卓端热点状态已开启。iPhone 加入和联网仍需独立确认 |

### 实现和限制

Wi-Fi 连接回调、系统 Wi-Fi 广播及默认网络切换都会触发复查。默认网络变成移动数据或 VPN 时，只要外部 Wi-Fi 仍连接，就不会按断网处理。使用限时部分唤醒锁，5 秒从应用确认断网时算起。应用内计时和系统唤醒共用同一个待执行任务。任务到期时重新读取网络、飞行模式和控制状态，避免回连后误开或重复执行。无常驻唤醒锁。

新增可选特殊访问 SCHEDULE_EXACT_ALARM。系统允许时使用 setExactAndAllowWhileIdle，否则保留应用计时、普通精确监听和允许待机的非精确唤醒。重新连接控制进程及切换失败重试也使用可唤醒计时。同一轮开启失败后，第一次等待 5 秒、第二次等待 15 秒，之后停止重试。网络或控制通道变化会重新评估。系统深睡限频、后台冻结、服务被终止或控制权限不可用仍可能延迟或阻止执行，无法保证热点恰好在第 5 秒可见。

## AirSIM 0.9.12-vowlanfix.1 兼容性

本版只更新热点联动。AirSIM 可继续使用 [Fix1 的 Android Standalone 安装包](https://github.com/JaseaLiag/AirSIM/releases/tag/android-v0.9.12-fix1)，无需更换版本或重新配对。已对该发布页的原始 APK 做静态校验。安装包的实际包名和仓库中原始 AndroidManifest.xml 的默认值不同。

| AirSIM 来源 | 匹配包名 | 行为 |
| --- | --- | --- |
| 自动 | 下列两项 | 默认优先已启用的修补版，未找到时选官方版 |
| 修补版 | `com.airsim.phonecontrol.vowlan143test` | 适用于 0.9.12-vowlanfix.1，缺失时不切到官方版 |
| 官方版 | `com.airsim.phonecontrol.standalone` | 只监听官方版 |

在暂停状态勾选「AirSIM 联动」后可看到来源选择。两版均已安装时，选择实际与 iPhone 配对的版本。启用后先看页面是否出现「正在监听 AirSIM · 修补版 · 0.9.12-vowlanfix.1」，再在 iPhone 前台打开 AirSIM，让它使用 VoWLAN，检查「最近一次 VoWLAN 活动」是否更新。版本号只说明选中了哪个安装包，活动时间更新才说明收到了匹配事件。显示「未找到」时检查同一安卓用户下的安装和启用状态。显示「身份核对失败」或「无法读取」时检查所选运行方式和授权，暂停后重试。

安卓未连接外部 Wi-Fi 时收到的活动也会显示，但不参与关热点的稳定性判断。切换网络、重选安装包或进行试切时会清除旧样本。两端分别核实包名和应用 UID，不混用两版的活动。应用不增设联网权限，不需要开启 AirSIM 的文件调试日志。

如果找不到目标包、UID 校验不一致或读日志进程已报错，安卓仍连着 Wi-Fi 时保持热点现状。已经开始的试切保留失败恢复保护。监听正常启动后，若系统静默过滤了事件，应用无法分辨这种情况和真实静默，仍会按 45 秒规则处理。已断开 Wi-Fi 时保留 5 秒开热点规则。

## 首次设置

1. 先用 iPhone 分别连接常用路由器和安卓热点，确认两者都能上网。在 iPhone 设置 → 无线局域网中，点各自网络旁的详情，打开「自动加入」。请确认路由器允许同一网络下设备互相访问，且安卓能在开热点时连接路由器。
2. 在没有通话或重要下载时暂停旧版，覆盖安装 HotspotLink-1.6-Android14.apk。保留「自动推荐」，允许通知，并按需要开启「允许锁屏运行」和系统自启动。
3. 在暂停状态下，勾选「AirSIM 联动」和「优先外部 Wi-Fi」，再点「启用自动切换」。若手机已有 Root，请在管理器弹窗中允许「热点联动」获取权限。需要备用方式时，另行启动 Shizuku 并给热点联动授权。第二项在 AirSIM 联动中默认开启。升级前已启用联动的用户也请留意，新版可能临时断开热点上唯一的设备。
4. 查看「最近一次 VoWLAN 活动」是否更新、热点设备数是否准确。设备数只用来判断有几台设备，无法识别型号或身份。若热点供其他设备使用，可暂停后取消「优先外部 Wi-Fi」，恢复 1.2 保护策略。未选 AirSIM 联动时为普通模式，安卓一连上 Wi-Fi 就关热点。

## 运行方式

运行方式与切换规则分别保存。初次安装以及从 1.3 或更早版本升级时，运行方式默认为「自动推荐」。旧版已有的普通模式或 AirSIM 联动选择会保留。新安装默认普通模式。

| 选择 | 启动和故障处理 |
| --- | --- |
| 自动推荐 | 每次启动监测先申请 Root，即便 Shizuku 已经授权。Root 被拒、无法启动、连接超时或进程身份不符时，改用已授权的 Shizuku。都不可用时等待授权。 |
| Root | 只使用独立的 Root 控制进程。无需安装或启动 Shizuku。授权失败会提示检查，不切换方式。 |
| Shizuku | 只使用 Shizuku 提供的用户服务，热点联动不会请求直接 Root 授权。服务停止时等待重新连接。 |

- 查看首页的实际连接方式。「Root 直连」表示独立控制进程已通过 UID 0 校验。「Shizuku · Root」和「Shizuku · ADB」分别表示通过 Shizuku 连接到 UID 0 或 2000 的进程。
- 启用期间无法切换单选按钮。需要换方式或重新尝试 Root 时，请在没有试切或通话时暂停后重新启用。若 Root 在本次监测开始时失败，不会因每次 Wi-Fi 变化反复弹出授权。暂停会断开控制服务并请求释放本应用使用的 Root shell，系统授权记录由权限管理器管理。
- 自动模式下，Root 连接中断时优先使用已授权的备用方式。没有备用时会尝试恢复原有的 Root 连接。若 Root 遇到权限、控制接口或日志读取进程错误，也会尝试已授权的备用方式。普通的 VoWLAN 静默、没有安装 AirSIM、通话保护及设备数未知均不会触发授权方式切换。
- App 仅请求手机已有的 Root 权限，不安装 Root、不解锁手机、不修改 AirSIM 的授权。后台监测由前台服务运行。系统省电策略、权限管理器和待机状态都可能影响开机恢复和实际切换时间。

## 从热点切到路由器

- 启动条件为安卓已经连上通过系统互联网验证的外部 Wi-Fi，热点上恰有一台设备，且 AirSIM 监测可用。系统报告为需要门户登录或只有部分连接的网络不会触发。连续满足条件 20 秒并在此期间检测到近期 VoWLAN 活动后，应用才请求暂关热点。最近一条活动需在 25 秒内。
- 关闭前再次检查网络、接入数量、通话和音频模式。多台、设备数未知、通话中、音频模式异常及无法确认通话状态时不试切。应用不控制 iPhone，热点消失后由 iOS 选择已保存的网络。这会短暂中断热点连接和正在使用该连接的任务，无法保证切到指定网络。
- 热点确认关闭后，清除先前的活动证据，并忽略最初 3 秒内可能仍在传递的记录。20 秒内没有新的 VoWLAN 活动就请求重开。若收到第一条，最多等到关热点后第 35 秒。两条新活动需至少相隔 5 秒才算恢复。活动恢复后保持热点关闭。
- 试切中如外部 Wi-Fi 验证失效或监测中断，提前请求恢复热点。安卓 Wi-Fi 完全断开时仍等 5 秒，飞行模式暂停切换。所选的控制服务不可用时，需要恢复连接才能执行。发出恢复请求不代表 iPhone 已重新加入热点，系统处理和待机可能增加延时。
- 两次实际试切至少间隔 10 分钟。同一监测会话中的同一次 Wi-Fi 连接最多试切两次。换网络后重新计次，冷却仍然保留。同一次开机内，应用会保存冷却期限及未完成的恢复任务。主动暂停会停止后续开关，请勿在试切途中暂停。
- 热点无人使用时，安卓的外部 Wi-Fi 也需通过验证，并有至少 3 次有效活动跨越 30 秒、相邻间隔不超过 25 秒，才关热点。正常使用时保留 Wi-Fi 断开 5 秒、VoWLAN 服务明确停止 5 秒、没有 VoWLAN 活动 45 秒时开热点的规则。

## 实机验证

1. 若已拥有两种授权，选择自动推荐后确认首页显示「Root 直连」。分别尝试两个固定选项，确认首页与所选方式一致。若直接授权被拒且已授权 Shizuku，自动模式应显示 Shizuku。然后让 iPhone 连上 GT5 Pro 热点。在两台设备的 AirSIM 中确认 VoWLAN 有活动。
2. 让 GT5 Pro 连接 iPhone 已保存的路由器，iPhone 保持原状。等待热点联动记录「正在暂关热点」。在 iPhone 设置里查看外部 Wi-Fi 名称旁是否出现勾号。安卓若显示「热点关闭后 VoWLAN 已恢复」，再验证 iPhone 能否上网。
3. 在无通话时，用一台仅安卓记住密码的测试路由器复测失败场景。安卓应该重新开热点。若刚完成一次试切，请等待冷却。不要通过忽略常用 Wi-Fi 来测试。
4. 上述情况可在安卓锁屏时重复。遇到问题请保留联动页面与最近记录，无需导出原始系统日志、电话或密码。若 iPhone 一直看不到可用网络，它可能不能自动回连，届时可手动选择安卓热点。

## 识别边界与隐私

识别依据为 Android Standalone v0.9.12 源码和 Fix1 发布包中的事件标记。独立 Root 进程或 Shizuku 用户服务按应用 UID、AirSIMBridge 标签及特定事件名在本机筛选 VoWLAN 控制转发和服务停止记录。应用不接收原始系统日志、不申请联网权限、不获取 iPhone 的 Wi-Fi 列表、热点客户端 MAC 或短信。保留最多 36 条状态摘要。试切期间使用最长 40 秒的限时部分唤醒锁，完成后释放。

只有控制进程具有 UID 0，且主动试切已由两次新活动确认时，才会额外在本机核对一次最近的连接。应用读取系统 TCP 状态表，匹配 AirSIM 的 UID、已验证外部 Wi-Fi 的本机 IPv4 地址以及默认控制端口 7592，检查同一端点上是否同时存在监听和已建立的连接。核对结果仅显示在「最近记录」，不保存地址、连接表或通信内容。系统限制、自定义端口、IPv6、请求过快结束等都可能导致无结果。该项仅作辅助观察，不会延迟热点恢复或单独判定试切成功。

iOS 后台挂起、日志被删减、网络设备隔离、多个配对端等情况可能造成误判。AirSIM 活动是局域网连接恢复的间接证据，不能证明指定 iPhone 的实际互联网状态。若手机系统不能并发运行 Wi-Fi 与个人热点，功能也无法在热点运行时验证外部网络。

## 构建与测试

Kotlin 2.1.21、Android SDK 34、Build Tools 36、Shizuku API / provider 13.1.5、libsu service 6.0.0。交付 APK 通过 Kotlin 编译器、AAPT2、D8、zipalign 和 apksigner 构建。可在 Android Studio 用 JDK 17、Gradle 8.11.1 和 SDK 34 打开本目录，执行 gradle :app:assembleDebug。Gradle 路径未实测。未附带 Gradle Wrapper 或签名私钥，自行签名的 APK 无法覆盖不同签名的安装包。

规则和模拟测试可在 Kotlin 环境单独执行。

```sh
kotlinc app/src/main/java/Standby.kt app/src/main/java/AirTarget.kt app/src/main/java/Backend.kt app/src/main/java/RouteEvidence.kt app/src/main/java/Rule.kt app/src/main/java/LinkPolicy.kt app/src/main/java/RouterTrial.kt tests/Test.kt -include-runtime -d test.jar
java -jar test.jar
```

可在独立 JVM 中对计时器做替身测试。以下命令在 Bash 运行。tests/wake 下的 Android 替身只用于测试，不打入 APK。

```sh
kotlinc app/src/main/java/{WakeTimer,Standby,Rule,RouterTrial,LinkPolicy}.kt tests/wake/*.kt -include-runtime -d wake-test.jar
java -jar wake-test.jar
```

模拟覆盖锁屏延迟、重复唤醒、重连取消、精确权限不可用、Root 优先、拒绝后回退、手动模式隔离、控制进程身份、连接表格式、失联、过期记录、多个客户端、网络验证变化、试切成功、超时重开、冷却和中途重启恢复。模拟不执行真实无线硬件、Binder 或 iOS 自动选网。

可单独在 Linux 上对比两个 APK。使用 Android SDK Build Tools、JDK、unzip、strings 和 sha256sum。Fix1 原始安装包不随源码分发。验证范围为签名、包名、版本、查询声明和事件标记。

```sh
bash tests/check-fix1.sh AirSIM-0.9.12-160-HotspotIsolationFix1.apk HotspotLink-1.6-Android14.apk "$ANDROID_HOME/build-tools/36.0.0"
```

## 参考

- [Android 待机和唤醒限制](https://developer.android.com/training/monitoring-device-state/doze-standby)
- [Android 定时与精确闹钟授权](https://developer.android.com/develop/background-work/services/alarms)

- [libsu 独立 Root 服务](https://github.com/topjohnwu/libsu)
- [Shizuku API](https://github.com/RikkaApps/Shizuku-API)
- [Apple 设备如何确定自动加入哪些已知无线网络](https://support.apple.com/zh-cn/102169)
- [安卓网络验证](https://developer.android.com/reference/android/net/NetworkCapabilities)
- [AirSIM 网关记录](https://github.com/kai-wu-cortex/AirSIM/blob/v0.9.12/android/phone-control-app/src/com/airsim/phonecontrol/VoWLANControlGateway.java)
- [AirSIM iOS 轮询策略](https://github.com/kai-wu-cortex/AirSIM/blob/v0.9.12/iOS/AirSIM/AppModel.swift)
