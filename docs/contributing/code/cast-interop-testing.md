# 投屏的互通测试

`DlnaInteropTest` 让应用里实际使用的 `DlnaCastService` 对着一台别人实现的 DLNA 设备投屏: 一台电视,
或电脑上的 DLNA 接收软件. 本文说明怎样准备片段与接收软件并运行它. 为什么需要这个测试见[投屏](cast.md)的 "测试" 一节.

测试会让设备实际播放片段, 不要对着别人正在看的电视运行.

## 片段

测试需要一个目录, 里面是同一段内容的几种形态. 用 FFmpeg 生成:

```shell
mkdir -p media/hls && cd media
ffmpeg -f lavfi -i testsrc2=size=640x360:rate=24 -f lavfi -i sine=frequency=440 -t 60 \
  -c:v libx264 -pix_fmt yuv420p -g 48 -c:a aac clip.mp4
ffmpeg -i clip.mp4 -c copy clip.mkv
ffmpeg -i clip.mp4 -c copy -f hls -hls_time 4 -hls_playlist_type vod \
  -hls_segment_filename 'hls/seg%03d.ts' hls/index.m3u8
```

`clip.mp4` 不要加 `-movflags +faststart`. 索引留在文件末尾, 播放器才会在读开头的同时另开连接去读结尾,
这正是转发本地文件时要应付的情况.

`hls-ad/index.m3u8` 是可选的, 有它才运行移除广告的用例. 它是同样的内容在第 28 秒处插入一段另行编码的广告:

```shell
mkdir hls-ad && cp hls/seg*.ts hls-ad/
ffmpeg -f lavfi -i smptebars=size=640x360:rate=24 -f lavfi -i sine=frequency=880 -t 8 \
  -c:v libx264 -pix_fmt yuv420p -g 48 -c:a aac -f hls -hls_time 4 -hls_playlist_type vod \
  -hls_segment_filename 'hls-ad/ad%03d.ts' hls-ad/ad.m3u8
cp hls/index.m3u8 hls-ad/index.m3u8
```

然后编辑 `hls-ad/index.m3u8`, 在 `seg006.ts` 之后插入:

```
#EXT-X-DISCONTINUITY
#EXTINF:4.000000,
ad000.ts
#EXTINF:4.000000,
ad001.ts
#EXT-X-DISCONTINUITY
```

## 接收端

### 电视

电视与本机接在同一个局域网, 并开启它的投屏 (DLNA) 功能. 设备名用它在应用的投屏设备列表里显示的名字.

### Macast

[Macast](https://github.com/xfangfang/Macast) 用 mpv 播放, 自己实现了 SSDP 与 SOAP. 需要本机已经安装 mpv.

```shell
pip install macast
macast-cli
```

设备名以 `Macast` 开头, 测试按名称的一段匹配, 写 `Macast` 即可. mpv 的 IPC socket 在 `/tmp/macast_mpvsocket*`,
把路径交给 `ANI_CAST_INTEROP_MPV_SOCKET`, 测试就直接向 mpv 核对播放位置, 而不只是相信设备经 UPnP 上报的值.

机器上有地址形如 `x.x.x.0` 的网卡时 (OrbStack 给容器网络建的网桥是这样), Macast 回复来自这张网卡的搜索会抛出异常,
它的 SSDP 线程随之退出, 直到约 30 秒后自行重启, 期间搜不到它. 在它的设置文件里把这些网卡排除
(macOS 上是 `~/Library/Application Support/Macast/macast_setting.json`):

```json
{ "Blocked_Interfaces": ["bridge101", "bridge102"] }
```

### gmrender-resurrect

[gmrender-resurrect](https://github.com/hzeller/gmrender-resurrect) 基于 libupnp 与 GStreamer, 许多电视与盒子的固件用的是同一个 UPnP 库.
Debian 里它的包名是 `gmediarender`:

```dockerfile
FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends gmediarender \
      gstreamer1.0-plugins-base gstreamer1.0-plugins-good gstreamer1.0-plugins-bad gstreamer1.0-libav
ENTRYPOINT ["gmediarender"]
```

```shell
docker build -t gmrender .
docker run -d --name gmrender --net=host gmrender -f "gmrender" \
  --gstout-audiosink=fakeaudiosink --gstout-videosink=fakevideosink --logfile=stdout
```

- 容器要用宿主机网络, SSDP 的组播才到得了它.
- 输出用 `fakeaudiosink` 与 `fakevideosink`, 不要用 `fakesink`. 后者不按时钟同步, 一分钟的片段一秒钟就 "播完" 了.
- 在 macOS 上经 OrbStack 运行时 (这里只验证过 OrbStack), 它会替容器占住本机的 UDP 1900 端口. 这期间本机上其他要绑定这个端口的程序起不来,
  包括 Macast 和 `DlnaCastEndToEndTest` 里搜索设备的用例 (它会被跳过). 两个接收端不要同时开.

## 运行

```shell
ANI_CAST_INTEROP_DEVICE="Macast" \
ANI_CAST_INTEROP_MEDIA=/path/to/media \
ANI_CAST_INTEROP_MPV_SOCKET=/tmp/macast_mpvsocket1234 \
./gradlew :app:shared:app-data:desktopTest --rerun --tests 'me.him188.ani.app.domain.cast.DlnaInteropTest'
```

`--rerun` 不能省: 环境变量不是测试任务的输入, 换了设备再运行时 Gradle 会认为任务没有变化而跳过它.

每个用例每秒往标准输出记一行播放器与设备的状态, 失败时在测试报告里按时间还原经过.

把弹幕画进画面的用例用应用内置的 FFmpeg 实际转码, 本机没有可用的 H.264 编码器时跳过.
画面上的弹幕对不对只能由人来看: 设备是 Macast 时再给一个 `ANI_CAST_INTEROP_SCREENSHOTS=/path/to/directory`,
这些用例把 mpv 当时的画面存到那个目录.

播不了的媒体那个用例在 gmrender-resurrect 上要等约 45 秒: 它遇到播不了的媒体既不停止也不报错.

## iOS 模拟器

`IosDlnaInteropTest` 在 iOS 模拟器里对着同一台设备运行: 不用组播找到它, 再把一个本地文件转发给它播放.
模拟器与本机共用网络和文件系统, 接收端与片段目录都照上面的准备. 模拟器里的进程读不到 shell 的环境变量,
要给变量名加上 `SIMCTL_CHILD_` 前缀:

```shell
SIMCTL_CHILD_ANI_CAST_INTEROP_DEVICE="gmrender" \
SIMCTL_CHILD_ANI_CAST_INTEROP_MEDIA=/path/to/media \
./gradlew :app:shared:app-data:iosSimulatorArm64Test --rerun --tests 'me.him188.ani.app.domain.cast.IosDlnaInteropTest'
```

模拟器不执行 iOS 的本地网络授权, 也不限制组播. 授权询问与没有组播授权时的表现只能在真机上看.

## Android 模拟器

在 Android 模拟器里运行的应用搜不到本机网络上的接收端: 模拟器在自己的 NAT 网段 (`10.0.2.0/24`) 里, 组播出不去,
接收端也不在应用逐个询问的那个网段内. 要在模拟器里走通应用的投屏界面, 得让模拟器网段里的某个地址应答搜索.
`10.0.2.2` 是本机回环地址在模拟器里的别名, 所以在本机上把发到 `127.0.0.1:1900` 的 UDP 报文转给接收端的局域网地址, 再把应答送回去即可.

这样只走得通直连的投屏. 转发时应用给接收端的是模拟器网段里的地址, 接收端连不回来.
