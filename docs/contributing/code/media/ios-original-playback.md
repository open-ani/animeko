# iOS 原文件播放

Emby 和 WebDAV 原文件在 iOS 通过 mpv 播放。解析器使用原文件标记选择播放器，
网页视频和明确的 m3u8 地址由 AVPlayer 处理。
`AniIosMediampPlayer` 在两个内核间转发播放意图、倍率、音量和元数据。

`MpvPlayer` 使用 MPVKit 提供的预编译 libmpv，在 UIKit 的 Metal 图层上渲染。
Swift 桥接负责播放、跳转、速率、音轨和内封与外挂字幕。播放器等待原文件时间轴和
起播位置就绪后自动续播。拖动调用 mpv 的精确跳转，同一轮提交的多个请求合并到最后的位置。
每次播放使用当前屏幕原生像素尺寸的固定 Metal 渲染目标。视图挂载前从活动窗口场景读取屏幕。
UIKit 根据视频显示比例和当前视口缩放画面，
全屏切换和分屏尺寸变化也会在暂停时更新画面位置和大小。
iOS 失去活动状态时暂停 mpv 渲染，重新激活时恢复原有播放意图。暂停的原文件从后台返回时，
播放器在当前时间重新请求一帧，并保留暂停状态。

Animeko 主程序静态链接 MPVKit 自带的 FFmpeg。`application.framework` 链接动态的
`MediampFFmpegKit` 以支持 AVPlayer 转换，App 负责将其嵌入 IPA。发布检查验证这两个链接关系。

原文件以 HTTP Range 按需读取。Emby 同源地址的令牌可以通过 URL 传递。
携带私有 HTTP 请求头的链接使用会话内的字节中继，中继跨源跳转时移除私有请求头。
资源关闭时释放播放器、连接和中继。

GitHub Actions 的 iOS mpv 探针用带两条音轨和内封 ASS 的 MKV 验证 HTTP Range、
实际画面、挂载前起播的渲染尺寸、续播、拖动、外挂字幕、连续倍率切换和暂停时扩大视口。
探针的设备 IPA 可用于复测真实音频输出。
探针通过独立动态框架加载转换用的 FFmpeg，覆盖两个版本的 FFmpeg 在同一进程中的播放路径。
