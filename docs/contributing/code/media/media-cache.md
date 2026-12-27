# 缓存 `Media`

用户可管理的视频下载见 [下载管理](media-downloads.md)。本文中的“缓存”指底层媒体存储机制。

Ani 目前支持缓存许多类型。主要可以分为三类：

- BT（磁力链接，种子文件）；
- HTTP 协议的视频文件（如 MP4）；
- HLS 流式传输资源（如 M3U8）。

BT 资源由 BT 引擎处理（Anitorrent），HTTP 和 HLS 资源由下载器 `HttpDownloader` 处理。

## BT 缓存的持久化

`TorrentMediaCacheEngine` 用两张表记录 BT 缓存：`torrent_cache` 以 `mediaId` 为主键保存种子数据与下载目录，
一个合集只有一行；`torrent_cache_episode` 以 `(mediaId, episodeId)` 为主键保存每集的完成状态、
种子内的文件路径与流量统计。同一合集的多集共用一行 `torrent_cache` 与一个下载会话，各自有一行 `torrent_cache_episode`；
删除某集只删除它的剧集行，合集没有剩余剧集时才删除种子行与文件。
`torrent_cache` 上的完成状态与文件路径列只用于恢复没有剧集行的旧记录（数据库版本 24 之前创建的缓存）：
恢复时按记录的剧集判断旧行的文件是否属于该集，是则沿用，否则重新从种子中选择文件，并补建剧集行。

## HTTP 下载的完整性

状态为完成的下载必须能播放，因此 `KtorHttpDownloader` 只合并完整的分片。读到 EOF 不能说明响应体完整：
服务器提前结束 HTTP/2 流时，OkHttp 不会对照 `Content-Length` 报错。每个分片下载后都要核对字节数：
按字节范围请求的分片与范围长度比较，并要求响应的 `Content-Range` 与请求一致；其余分片与 `Content-Length` 比较，
服务器没有给出长度或响应体经过内容编码时无法核对。不符的分片按下载失败处理，进入分片重试。

不核对分片长度的已发布版本会把被截断的分片记为下载完成并照常合并。`KtorPersistentHttpDownloader`
恢复记录时把这样的分片退回未下载；任务已经合并时分片文件已被删除，整个任务退回暂停并重新下载。

[//]: # (TODO： 缓存)
