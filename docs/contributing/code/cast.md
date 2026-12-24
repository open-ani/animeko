# 投屏

播放页顶栏的投屏按钮把正在播放的剧集交给局域网内的电视或盒子播放, 手机或电脑变成遥控器.
协议是 DLNA (UPnP AV). 领域代码在 `app/shared/app-data` 的 `domain/cast`, 界面在 `app/shared` 的 `ui/subject/episode/cast`,
播放路由 `RoutedMediampPlayer` 在 `app/shared/video-player/api`.

本文说明这套设计要满足的目标, 以及各处取舍的理由.

## 设计目标

- **播放页不为投屏另写一套逻辑.** 投屏期间, 进度条、播放暂停、记忆进度、标记看过、自动下一集、换源, 都应当原样作用在电视上.
- **不依赖厂商 SDK 和系统服务.** 应用要在没有 Google 服务的 Android 设备和三个桌面系统上以同一份实现工作.
- **电视取得到的才投.** 数据源常要求请求头, 资源也可能是本机的文件或 BT 下载; 电视直接拿到地址往往播不了.

## 协议

选择 DLNA 是因为它是国内电视与盒子普遍支持的那一个, 而且只需要 UDP 组播和 HTTP, 可以完全在公共代码里实现.
Google Cast 需要 Google Play 服务和接收端应用, AirPlay 没有公开的发送端协议, 两者都不满足第二个目标.

DLNA 的代价是能力有限: 设备只按原速播放一个地址. 所以投屏时电视上没有弹幕, 没有外挂字幕, 也不能倍速;
界面上依赖本机画面的控件 (截图、画质增强、倍速、音轨与字幕、小窗) 在投屏期间隐藏, 弹幕层也不显示.

## 播放路由

`RoutedMediampPlayer` 包着本机的播放器, 自己也是一个 `MediampPlayer`. 平时它把状态和命令原样转给本机播放器;
`routeTo` 给它一个远端播放器后, 状态流和命令改为落在远端. 播放页拿到的始终是它, 所以第一个目标不需要播放页的任何配合:
各个 `PlayerExtension` 观察到的 "播放器" 在投屏时就是电视.

远端播放器 `DlnaMediampPlayer` 继承 mediamp 的 `AbstractMediampPlayer`, 状态机 (打开、缓冲、跳转的代次、播完后重播) 由基类保证,
它只负责把命令翻译成 AVTransport 动作, 把设备的状态报告回去.

**切换路由是在新路由上重新加载当前资源**, 而不是把已经打开的 `MediaData` 交给另一个播放器.
`MediaData` 归打开它的播放器所有, 播放器停止时会释放它; 移交意味着两个播放器要协商谁来释放, 中途取消时尤其难以说清.
重新加载走的是换源时的同一条路径 (`LoadMediaOnSelectExtension`), 取消与清理都是现成的. 两处配合让它对用户是无缝的:

- 起播位置取切换前一刻的播放位置, 而不是上次保存的进度.
- `PlayerSession.loadMedia(reuseResolved = true)` 复用上一次解析得到的 `MediaDataProvider`. 网页数据源的解析要重新加载页面,
  既慢又可能失败, 而新路由要播放的就是同一个地址.

`impl`、`features` 和 `mainDispatcher` 始终取本机播放器的. `PlayerFeatures` 是 mediamp 的密封接口, 无法做成随路由变化的代理;
所以投屏时由界面负责不使用这些能力, 而不是让它们指向电视.

## 媒体的发布

电视自己去取媒体. `CastMediaPublisher` 决定给它什么地址:

| 媒体 | 给电视的地址 |
|------|--------------|
| HTTP 地址, 数据源没有要求请求头 | 源站地址 (直连) |
| HTTP 地址, 数据源要求了请求头 | 先不带这些头试取一次; 取得到则直连, 否则转发 |
| HLS | 要移除广告或需要请求头时经本机的 HLS 代理, 否则直连 |
| 本地文件, BT | 转发 |

**直连优先**, 因为直连时电视独立播放, 应用退到后台甚至被系统回收都不影响. 转发时应用是电视的数据来源, 必须一直运行.
设置里的 "由本机转发视频" 把所有媒体都改为转发, 用于源站按来源地址或 UA 拒绝电视的情况.

试取用的是 FFmpeg 的 User-Agent: 电视上的播放器多基于 FFmpeg, 源站若按 UA 区分对待, 试取的结论要与电视实际的请求一致.

转发复用 HLS 代理的 HTTP 服务 (`HlsProxyServer`), 两处与本机播放时不同:

- 监听所有网卡而不是回环地址, 地址里用本机在电视所在网络上的 IP. 这个 IP 由系统按到电视的路由选出 (`localAddressFor`),
  有多张网卡或开着 VPN 时也指向正确的那一张.
- 路径以一个随机令牌开头, 只响应这一个路径的 GET 与 HEAD. 局域网内的其他设备扫描端口也拿不到内容.

HLS 转发时打开时间戳对齐: 电视上基于 FFmpeg 的播放器不按 `EXT-X-DISCONTINUITY` 重新映射时间戳, 移除广告后留下的断点会让它卡住或进度错乱.

电视的 HEAD 请求, 转发时也用 GET 去取源站而只读响应头: 带签名的地址常只对 GET 有效.

`SeekableInputMediaData` 同时只允许打开一个输入, 而电视会并发几个连接 (顺序读正文的同时去读文件末尾的索引).
各连接因此共用一个输入, 每读一块先定位到本连接的位置, 用互斥锁保证读取不交错.

## 设备状态

`DlnaMediampPlayer` 每秒查询一次设备的传输状态与位置, 没有订阅 UPnP 事件. 事件要设备回连本机的回调地址,
各厂商对 `LastChange` 的实现又参差不齐; 而播放位置本来就只能靠查询得到.

查询到的状态这样映射到播放器状态:

- 用电视遥控器暂停或继续, 同步为播放器的暂停或播放.
- 设备停止且上一次查询的位置距结尾 5 秒以内, 视为播完, 自动下一集因此照常工作.
  一部分设备播完后停在暂停状态, 同样处理.
- 设备在中途停止 (用户退出了电视上的播放界面, 或别的应用占用了设备), 表现为暂停. 再次播放时重新加载, 从停下的位置继续.
- 连续三次调用都没有应答, 报告 `CastDeviceUnreachableException`.

设备不可达不是资源的问题. 它在加载时表现为 `VideoLoadingState.CastDeviceUnreachable`, 在播放中表现为带同样原因的播放器错误,
两种情况都不触发 "播放失败自动换源" (`PlayerLoadErrorHandler.errorTrigger`), 也不自动回到本机播放: 由用户选择重连、换设备或退出投屏.
设备可达但播不了某个资源则是普通的播放失败, 照常换源.

对设备的调用由一把互斥锁串行化, 并且停止上一个媒体的 `Stop` 在返回前就排进队列. 否则快速换源时,
上一个媒体的 `Stop` 可能在下一个媒体的 `SetAVTransportURI` 之后到达, 把刚开始的播放停掉.
退出播放页时发出的 `Stop` 不随播放器关闭而取消, 否则电视会继续播放.

## 设备搜索

`DlnaCastDeviceDiscovery` 用 SSDP 搜索, 只在有人收集 `devices` 时进行, 也就是只在选择设备的界面打开期间.
搜索请求从每一张可用的 IPv4 网卡各发一份: 组播默认走系统默认路由所在的网卡, 开着 VPN 时那通常不是连着电视的一张.

访问设备 (描述文档与控制请求) 的 HTTP client 不经过任何代理, 包括系统代理: 代理服务器到不了用户的局域网地址.
转发媒体时访问源站则照常遵循用户的代理设置.

## 平台

| 平台 | 状态 |
|------|------|
| Android 手机与平板 | 支持. Android 17 起访问局域网需要 `ACCESS_LOCAL_NETWORK` 运行时权限, 打开选择设备的界面时请求; 被拒绝后引导到系统设置 |
| 桌面 | 支持. macOS 由系统在首次访问局域网时询问, 说明文字在 `Info.plist` 的 `NSLocalNetworkUsageDescription` |
| iOS | 不提供. 向组播地址发包需要 `com.apple.developer.networking.multicast` 授权, 它要向 Apple 单独申请并写进描述文件, 自签名安装的包拿不到 |
| Android TV | 不提供 |

是否提供由 `Platform.supportsCasting()` 决定; 不提供的平台上 `EpisodeViewModel.castState` 为 `null`, 界面没有投屏入口.

投屏期间的亮屏与后台行为:

- 直连时不保持亮屏, 手机可以照常熄屏.
- 转发时保持亮屏. 熄屏后系统会限制应用的网络, 电视就取不到视频了. 应用没有为投屏启动前台服务, 所以转发期间需要留在前台.
- "切到后台自动暂停" 和自动进入小窗只看本机播放器, 不影响电视上的播放.

## 测试

- `DlnaMediampPlayerTest`: 用虚拟时间和 `FakeDlnaRenderer` (一个 AVTransport 状态机) 覆盖播放器与设备的各种交互.
- `DlnaCastEndToEndTest`: 全程真实 socket. 对端 `SocketDlnaRenderer` 像电视一样应答 SSDP、用 XML 解析器按规范检查控制请求、
  并自己去取媒体. SSDP 的用例在组播不可用的机器上跳过.
- `CastMediaPublisherTest`: 直连与转发的判定, 以及转发服务的 Range、HEAD 与并发.
- `EpisodeCastRoutingTest`: 切换路由时的接续位置、解析结果的复用与失败上报.
- `RoutedMediampPlayerTest`、`EpisodeVideoCastTest`: 路由本身与界面.
