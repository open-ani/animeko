# 从哔哩哔哩导入追番

设置 → 账号 → 账号管理 → "从哔哩哔哩导入" 把用户在哔哩哔哩的追番列表导入 Ani 的收藏。
代码在 `app-data` 的 `domain/bilibili` 与 `ui-settings` 的 `BilibiliImportPage`。

## 流程

1. **扫码登录**：`BilibiliClient` 调用网页端的扫码登录接口生成二维码，每 2 秒查询一次状态。
   手机无法扫描自己屏幕上的二维码，页面提供 `bilibili://browser?url=<二维码地址>`，在已登录的哔哩哔哩 App 中打开同样进入确认页。
   登录得到的 Cookie 只保存在内存中的 `BilibiliSession`，不写入磁盘，读取完追番、重新开始或离开页面即丢弃。
   `BilibiliClient` 每次导入创建自己的 `HttpClient`，不用 `HttpClientProvider` 的共享客户端：
   共享客户端安装了 `HttpCookies`，会把登录 Cookie 留在全局的 Cookie 存储里，还会按自己的编码重新拼接 `Cookie` 头，
   使 `SESSDATA` 失效。专用客户端不经过应用的代理设置。
2. **读取追番**：`x/space/bangumi/follow/list` 的 `type=1`（番剧与国创），每页 30 条，页间隔 300ms。
   只有本人登录时才返回真实的 `follow_status`（1 想看、2 在看、3 看过）和 `progress`（"看到第3话 12:34"，看完一集时为 "已看完第3话"）；
   匿名读取公开列表时所有条目都是在看、进度为空，所以导入必须登录。
3. **对应条目**：Ani 服务器的 `POST /v1/schedule/bilibili-subjects` 按 `media_id` 返回 Bangumi 条目，数据来自 bangumi-data 的
   `bilibili*` 站点（服务端每次更新放送表时一并更新）。没有收录的番不导入。
   一个 `media_id` 可能对应多个条目（老番把几季放在一页）：想看与看过对每个条目都适用，在看的进度无法分到各季，不导入。
   多部番也可能对应同一个条目（大陆与港澳台各有一个页面）：只导入状态最靠后、进度最大的一部，否则它们会先后覆盖同一个条目。
4. **预览**：逐个从服务器读取条目与它在 Ani 的收藏（`fetchSubjectCollection`，并发 4），由纯函数 `planBilibiliImport` 计算修改。
   不能用本地缓存：缓存可能比服务器上的收藏旧，按旧状态计算会把收藏改回去。预览只更新本地缓存，不修改收藏。
5. **写入**：用户确认后，`setSubjectCollectionTypeOrDelete` 设置收藏类型，剧集进度通过 `EpisodeCollectionRepository.setEpisodesWatched`
   一次写入本地队列，由 `EpisodeCollectionSyncer` 批量推送。服务器再把修改同步到 Bangumi。
   写入在应用级的协程作用域中进行，离开页面不会中断。

## 修改规则

收藏只新增或推进，不撤销用户在 Ani 已有的进度：

- 收藏类型只沿 "未收藏 → 想看 → 在看 → 看过" 前进；已是看过、搁置、抛弃的不修改。
- 由导入改为看过时，全部本篇标为看过。
- 导入后为在看时，"看到第 N 话" 之前的本篇标为看过；第 N 话可能只看了一部分，不标。进度为 "已看完第 N 话" 时也标第 N 话。
  哔哩哔哩的集数可能是条目内编号（`ep`），也可能沿用系列编号（`sort`），依次匹配。都不匹配时，N 不超过条目的集数则按位置；
  超过时（哔哩哔哩把几季放在一页，编号接着上一季）只标系列编号小于 N 的本篇，系列编号也对不上时不标。
  进度是 PV、OAD、全片等非本篇时不标剧集。
- 已看过的剧集不重复写入。
