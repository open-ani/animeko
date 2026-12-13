# MediaSource

数据源 `MediaSource` 是*资源*（[Media][Media]）的提供商。

`MediaSource` 主要提供函数 `fetch`，负责查询一个[条目](../subjects.md)的资源：

```kotlin
interface MediaSource {
    suspend fun fetch(query: MediaFetchRequest): SizedSource<MediaMatch> // 可以理解为返回 List<Media>
}
```

查询以条目为单位。`MediaFetchRequest` 携带条目名称与 ID、条目的全部剧集（`episodes`）以及当前剧集的提示；
数据源返回该条目在本源能找到的全部资源：每一集的单集资源、每条线路（字幕组）以及合集，
不按当前剧集裁剪。按当前剧集筛选由 [MediaSelector](media-selector.md) 完成。
数据源须让每个资源的 `episodeRange` 尽量准确，并保证同一资源的 `mediaId` 在多次查询间稳定，
这样播放页切集只需重建选择器，下载可以为多集复用同一次查询。
`MatchKind.EXACT` 表示通过条目 ID 定位到了条目，`FUZZY` 表示由关键字搜索得到。

## 数据源类型

目前支持三种通用数据源和一些特别支持的数据源：

- `SelectorMediaSource`：通用 [CSS Selector][CSS Selector] 数据源；
- `JsonApiMediaSource`：通用 JSON 接口数据源，用于站点内容只经 JSON 接口（通常是 POST）加载、HTML 页面里没有数据的情况；
- `RssMediaSource`：通用 RSS 订阅数据源；
- 特别支持的数据源：
    - `JellyfinMediaSource`、`EmbyMediaSource`：Jellyfin、Emby 媒体库；
    - `WebDavMediaSource`：WebDAV 媒体目录，支持名称搜索、目录浏览与 Basic 认证播放；
    - `DmhyMediaSource`、`MikanMediaSource`：[动漫花园][dmhy]、[蜜柑计划][Mikan] 站点；
    - `IkarosMediaSource`：[Ikaros][Ikaros] 媒体库。

特别支持的数据源只是实现 `MediaSource` 接口以接入对应平台，本文不赘述。
下面我们将着重了解 `SelectorMediaSource`、`JsonApiMediaSource` 和 `RssMediaSource`。

### Emby 配置

Emby 配置包含可选的服务器名称 `name`，用于数据源列表与选源界面展示。`authMode` 缺省为 `apiKey`，
使用 `userId` 与 `apikey`；`usernamePassword` 使用 `username` 与 `password`，密码允许为空。
账号登录通过 `Users/AuthenticateByName` 获取用户 ID 与令牌，实例内并发请求共享会话，收到 401 时至多重新登录一次。
每台服务器使用独立的数据源 ID 与资源 ID。
Emby 查询使用服务端参数的规范大小写（`UserId`、`SearchTerm`、`Limit` 等），以支持严格区分参数名的服务。
播放时读取 `Items/{id}/PlaybackInfo` 的 `DirectStreamUrl` 与 `RequiredHttpHeaders`；未提供直链时使用静态视频流地址。
资源本身保存条目 ID，由 `ApiVideoResolver` 在每次播放或下载前解析当前地址，服务器令牌只附加到同源请求。
播放请求通过 `X-Emby-Token` 认证，登录会话的设备信息只用于 API 请求；mpv 的请求头列表以逗号分隔，不能直接传入带逗号的登录认证头。
Emby 支持手动查找：搜索结果包含电视剧、季度和电影，并展示服务端提供的年份；打开电视剧后，每季作为一个带名称的播放列表，
用户选择季度与剧集。打开季度或电影时直接列出可播放资源。条目详情使用带 `Ids` 的 `Items` 查询，
支持只开放查询接口的服务器。搜索和剧集列表按服务端分页读取，手动选择的资源与自动匹配使用相同的资源 ID。
电视剧的季度请求最多四个并发，返回的播放列表保持服务端季度顺序。
自动匹配仅接收片名相符或条目 ID 已确认的电影，电视剧的季度搜索不会把片名不符的电影当作该季资源。

服务器凭据保存在本机的数据源配置参数中，与已有 API Key 配置使用同一存储路径；密码字段在编辑器中遮蔽显示。

`EmbyServerConnectionTest` 是可选的桌面端真实服务器测试。设置 `ANI_EMBY_TEST_URL`、`ANI_EMBY_TEST_USERNAME`、
`ANI_EMBY_TEST_TITLE` 与可选的 `ANI_EMBY_TEST_PASSWORD` 后运行 `:datasource:jellyfin:desktopTest --tests '*EmbyServerConnectionTest'`，
会验证登录、片名搜索、播放地址解析及 1024 字节的 Range 读取；未配置服务器时跳过。
可设置 `ANI_EMBY_TEST_ITEM_ID` 指定搜索结果中必须存在并通过播放验证的条目 ID。
真实服务器的手动浏览验证由 `EmbyServerBrowsingTest` 提供，设置相同的服务器与账号变量，并提供
`ANI_EMBY_TEST_BROWSE_KEYWORD`、`ANI_EMBY_TEST_BROWSE_SUBJECT_ID`、`ANI_EMBY_TEST_CHANNEL_LABEL`、
`ANI_EMBY_TEST_ITEM_ID` 和 `ANI_EMBY_TEST_EPISODE_SORT`，验证搜索、打开季度、选集与视频 Range 读取。
API Key 服务器可用 `ANI_EMBY_TEST_API_KEY` 和 `ANI_EMBY_TEST_USER_ID` 替代用户名密码变量。

### `SelectorMediaSource`

`SelectorMediaSource` 会根据配置，使用 [CSS Selector][CSS Selector] 和正则表达式，从 HTML
页面中提取资源信息及其播放方式。

#### 列表模式与自动匹配

> 自 Animeko v6.2。

数据源像一个网站：搜索得到条目列表，打开条目得到线路与剧集列表，选中一集得到可播放的资源。
这是数据源的基础形态，只要求把站点上的东西列出来，不要求判断条目是否属于请求、剧集是不是第几集，
由用户决定哪一条对应正在观看的剧集。自动匹配是这之上的可选一层。

Selector 配置据此分两层：

- **列表规则**：搜索结果怎么列、条目页的线路和剧集怎么列、播放页怎么提取视频。只写这一层，
  数据源就可以浏览和手动选集。
- **自动匹配**（`searchConfig.autoMatch`，以及 `tier` / `channelTiers`）：在列表之上让 `fetch`
  自动搜索并筛选出当前剧集的资源。全部可选，缺省时按默认策略自动匹配；`enabled: false`
  表示该源只供浏览，`fetch` 不发起任何请求。这类源在自动匹配页没有结果，在手动查找中照常可用。

拆分的原因：自动选择要在十几个数据源之间挑出正确的条目和正确的一集，需要条目名过滤、集号正则、
线路名正则、阶级等一整套判断规则；把它们与列表规则混在一起，编写门槛高，而站点上名字不含集号的资源
（OVA、特典）无论怎么配也自动选不出来。列表规则独立后，这些资源可以通过浏览手动选中。

运行时协议上，浏览是 `MediaSource` 本身的一部分：按关键字搜索条目、打开条目得到线路与剧集、
把一集转换为 `Media`。它不做任何匹配，关键字由调用方给出，结果原样返回，同名线路也不合并；
`fetch` 是建立在它之上的自动模式。搜索不改写关键字，但数据源会告诉调用方一个条目名在本站默认该用什么关键字
（与自动匹配搜索它时发出的相同），供调用方预填输入框。所有数据源都应当是这种形态；尚未迁移的数据源（RSS、BT、媒体库）
以“搜索不到任何条目”的默认实现过渡，新数据源必须实现浏览。手动选中一集时由调用方指定它对应哪一集，
`Media.episodeRange` 由此而来。同一集不论从哪条路径得到，`mediaId` 相同，下载去重与偏好记忆因此不区分来源。

支持浏览的数据源通过 `supportsBrowsing` 声明：接口上的浏览方法有默认实现（空结果 / 抛出异常），
运行时无法区分「支持但没搜到」与「不支持」，所以未声明的源不出现在手动查找的源列表中，浏览记忆也不对它回放，
默认实现只用于兼容。线路标识 `BrowseChannel.name` 在同一条目内可以重复，站点没有线路概念时为 null，
调用方以线路在列表中的位置区分，记住用户的选择时同时记录位置与标识。`BrowseEpisode.episodeSort`
是数据源对集号的解析结果，只用于手动查找时预选与当前集同号的一项；浏览记忆回放只按位置，不看它。界面层不自行解析。
手动查找与记忆回放的取舍见[选源界面](media-selector-ui.md)。

浏览不读写搜索缓存：缓存按请求条目与关键字组织，服务于切集时不重复请求；
浏览的关键字由用户给出，缓存命中率低而语义含混，不值得共享。

条目格式按页面顺序返回结果，`autoMatch.preferShorterName` 只在自动匹配阶段把名称短的条目排到前面。
集号正则 `matchEpisodeSortFromName` 允许为空：列表规则不要求解析集号，空表示整个剧集名就是集号文本。

自动匹配的搜索关键词是一条链：先用 `autoMatch.searchUseSubjectNamesCount` 个条目名各搜一次；它们都没搜到名字能对上的条目时，
再依次尝试 `MediaFetchRequest.fallbackSearchKeywords`（带季度标记的别名、由系列关系推出的基础名），搜到为止。
站点给各季起名以第一季为基础（「出包王女 第二季」），Bangumi 的中文名却沿用官方译名（「更多 出包王女」），
只用后者搜索会一无所获，而取首词后它变成「更多」，更搜不到。回退只在前面都失败时发起，本来搜得到的条目不会多发请求。
「搜到了」的判据与选择器过滤 WEB 资源的名称规则相同，所以这里认为搜到的，选择器不会再以名字不符为由排除。
回退关键词只用于搜索，不加入名称匹配：基础名同时是第一季的名字，加入匹配会放过第一季的资源。
搜索缓存同时充当这条链的记忆：缓存行按关键词写入，只有搜到过条目页的关键词才有行；下次查询把有行的关键词排到最前，
它们搜到了就不再碰其余的，所以「更多」这类搜不到的关键词只在第一次和缓存过期后各花一次请求。
有行只说明搜到过条目页，不说明名字对上了，因此记忆只决定顺序，不参与判定。

链上的每个名字发给站点前先变成关键字（`MediaSourceEngineHelpers.getSearchKeyword`）。站点的搜索大多只做子串匹配，
而站点对季度、副标题、标点和「剧场版」这类标记词的写法与条目名各不相同，关键字带上其中任何一样都可能一无所获。
所以默认只取名字开头最可能原样出现在站点上的一段，宁可搜出整个系列，再由名称匹配挑出本季；
搜索支持分词或模糊匹配的站点可以关掉 `autoMatch.searchUseOnlyFirstWord`，用去掉标点的全名搜得更准。
切分关键字时当作标点的字符比名称匹配时多（全角问号、全角括号等），两处不共用一张表：
搜索时它们只是站点可能换一种写法的标点，匹配时却可能是两季名字唯一的差别（「辉夜大小姐想让我告白」与「辉夜大小姐想让我告白？」）。
标记词同理，只在搜索时去掉。

#### 配置的兼容形式

订阅 JSON 会被所有版本的客户端读取，而导出格式的版本号一旦升高，不认识该版本的客户端就会整个拒绝该源。
因此自动匹配字段除了 `autoMatch` 这一处，还接受平铺在 `searchConfig` 顶层的写法，`preferShorterName`
还接受写在各条目格式配置里的写法，导出格式版本号不变：读取时没有 `autoMatch` 键就按平铺字段组装，
两者都有时以 `autoMatch` 为准；写出时两处都写，只认识平铺写法的客户端仍能读到，
只是不认识 `enabled`，会把只供浏览的源当作普通源使用。平铺写法待这类客户端淘汰后移除。

条目格式与线路格式各有多种实现，每种都有自己的配置对象（`selectorSubjectFormat*`、`selectorChannelFormat*`）。
写出时只写当前选中的格式，未选中的格式只在被改动过时才写，否则省略；读取时缺少的格式配置即为默认值，
任何版本的客户端都如此。这样订阅文件里只剩下真正生效的选择器，而编辑器里切换格式时已填写的内容也不会丢失。

`MediaFetcher` 先将结果写入共享回放缓存，再发布成功或失败等终态。
完成标记与结果按序通过 `flatMapLatest` 的缓冲区；重试时忽略旧查询的标记，
因此观察到终态时可以读取该次查询的完整结果（失败时为已收到的部分结果）。

### `JsonApiMediaSource`

`JsonApiMediaSource` 面向把搜索、剧集列表与播放地址都放在 JSON 接口后面的站点。配置
（`JsonApiSearchConfig`）按三个阶段描述接口：搜索条目、取条目的剧集列表、为一集签发播放地址。
每个阶段是一个请求模板（地址、方法、请求头、请求体，变量用 `{name}` 代入）加几个
JSONPath 表达式；公共请求头（如 `apikey`）与地址前缀在三个阶段间共用。

#### 设计目标与取舍

- **与 Selector 源共用自动匹配层。** `JsonApiSearchConfig.autoMatch` 就是 `SelectorAutoMatchConfig`，
  搜索缓存也写进同一张 `WebSearchSessionCache` 表（剧集的站点 id 从播放页地址按模板反解，
  不单独存列）。关键字链（主名、回退关键字、记忆关键字的顺序与节流）是两种源共用的 `keywordSearchChain`。
- **请求节流是源级的。** 三个阶段的请求共用一个最小间隔（`requestInterval`），而不是像 Selector 源那样
  只在搜索之间等待：接口站点对剧集与播放请求同样限流，而且自动匹配一次会连着发搜索、剧集与播放请求。
- **线路是声明出来的。** 有的站点剧集列表里没有线路，线路只在播放响应的候选数组里以一个
  标识字段出现。因此线路格式 `declared` 让用户按 `名称=匹配值` 列出线路，每条线路列出全部剧集；
  播放时按资源所在线路的匹配值挑候选。资源 id 总是带线路（`源.条目id-线路-剧集id`）：
  同一集的各线路只差线路这一个维度，合并它们会让自动选择与失败换线路无从区分。
  声明的线路对每个条目都存在，但站点未必给每个条目的每条线路候选（例如新番与旧番走不同线路），
  所以默认在线路没有候选时退用第一条候选，让自动选中的资源总能播放；代价是播的可能不是所选线路，
  编辑器的播放详情页会标出这种退用。
- **搜索结果先按条目名过滤再取剧集。** 名字对不上的条目选择器也会排除，不值得为它们各发一次剧集请求。
  站点给出别名时（`selectAliases`）条目名或任一别名对上就算匹配，资源与搜索缓存里的条目名取对上的那个：
  选择器下游用同一判据按资源的条目名再过滤一次，保留站点标题会让只有别名对上的条目在那里被排除。
- **播放地址在播放时签发。** 签发的地址有效期短（通常几十分钟），不能写进 `Media`。
  资源的 `download` 是 `ResourceLocation.WebVideo(页面地址, apiParameters = 播放请求的变量)`；
  `apiParameters` 非空表示"由接口解析"，播放与缓存前 `ApiVideoMediaResolver` 从 `MediaSourceManager`
  找到同 id 的源（它实现 `ApiVideoResolver`）当场签发，平台 WebView resolver 不打开页面。
  同一集的播放响应在源内短暂记忆（60 秒），同一集换线路不重复请求。
  用 `WebVideo` 的可选字段而不是新的 `ResourceLocation` 子类，是因为下载记录的反序列化遇到未知
  子类时会丢弃整个列表，旧版本客户端打开新版本写入的下载列表就会丢掉全部记录。
  已知限制：缓存下载中途地址过期后，下载器没有换地址重试的接口，与 Selector 源带签名的直链相同。
- **接口的请求头不发给视频主机。** 视频请求只带 User-Agent、Referer 与播放阶段单独配置的 `videoHeaders`，
  站点的 API key 不会流向 CDN；反过来视频主机要求的 Origin 一类请求头也不混进接口请求。
- **剧集列表自带的地址也在播放时重取。** 有的站点剧集列表就给出可播放地址，不需要签发请求
  （`JsonApiEpisodeFields.selectVideoUrl`，此时播放阶段的请求可留空）。这类地址同样不写进 `Media`：
  列表里的直链也可能带签名有时效，而播放时按条目 id 重取一次剧集列表读这一集的地址，代价与签发请求相同。
  资源仍走 `ApiVideoMediaResolver` 而不是 `HttpStreamingFile`，因为后者的 resolver 不带 Referer。
  同时配置了签发请求时，只对列表里没有地址的剧集发它。
- **编辑器的测试面板只在请求变化时重新请求。** 测试器缓存每个阶段的原始响应，只改 JSONPath 时
  用缓存重新解析。请求体代入变量后必须是合法 JSON（字符串位置自动转义），编辑器在发送前就能发现模板错误。

浏览方法与自动匹配产出相同的 `Media`（同一集两种途径得到相同的 `mediaId`），浏览时条目与剧集的站点 id
从页面地址按模板反解，模板对不上的地址视为不属于本源。

## 数据源阶级

> 自 Animeko v4.8。Channel 级阶级自 v4.9。

每个数据源拥有一个阶级 [`MediaSourceTier`][MediaSourceTier]。阶级值越低表示质量越高：`0`
为最高阶级。阶级影响 [MediaSelector](media-selector.md) 的两个环节：

- **排序**：有效阶级低的资源排在前面，详见[排序阶段](media-selector.md#排序阶段)；
- **快速选择**：阶级不超过阈值（目前为 `0`）的 WEB 数据源查询完成且有精确匹配结果后会被立即选择，
  无需等待其他数据源。超过阈值的数据源只能在等待一段时间、或 WEB 数据源全部查询结束后通过兜底逻辑被选择。
  入口为 `MediaAutoSelector.select` 的 WEB 阶段。

阶级来源于数据源配置 `MediaSourceArguments.tier`，通常由订阅提供；用户未配置时使用回退值
`MediaSourceTier.Fallback`（`2`）。

### Channel 级阶级

> 自 Animeko v4.9

`SelectorMediaSource` 支持 channel（俗称“线路”）：同一个页面上的多个播放列表。
数据源解析出的 channel 名称会写入资源的 `Media.properties.alliance` 属性。

`SelectorMediaSourceArguments.channelTiers` 可以为单个 channel 指定阶级，覆盖数据源整体的
`tier`；未列出的 channel 回退到数据源阶级。资源的**有效阶级**因此为：

```
有效阶级 = channelTiers[channel 名] ?: 数据源 tier
```

排序与快速选择都按有效阶级进行。这意味着：

- 同一数据源的不同 channel 可以与其他数据源交叉排序；
- 数据源整体阶级较高（数值大），但拥有一个 tier 0 channel 时，该 channel 的资源仍可被快速选择立即选中；
- 反之，数据源整体是 tier 0，但被降级的 channel 的资源不会被立即选中，只能走兜底。

订阅 JSON 中的配置示例（`SelectorMediaSourceArguments` 片段）：

```json
{
  "name": "示例源",
  "tier": 2,
  "channelTiers": {
    "线路A": 0,
    "线路B": 1
  }
}
```

新增字段对旧版本客户端向后兼容：解码器开启了 `ignoreUnknownKeys`，旧客户端会忽略
`channelTiers` 并继续使用数据源级阶级。

## 订阅启用状态

`MediaSourceSubscription.enabled` 持久化订阅的启用状态，默认值为 `true`。
禁用的订阅不参与自动或手动刷新。TV 设置中的订阅开关同时批量启用或禁用该订阅的所有数据源，
单个数据源仍可独立调整启用状态，不改变所属订阅状态。

`MediaSourceSubscriptionUpdater` 在订阅仓库事务之外下载订阅，在事务内检查当前启用状态并应用数据源差异。
订阅开关与差异应用共用仓库的串行更新边界，确保下载期间禁用订阅后不会应用过期响应。

## 数据源标签

订阅可以在数据源条目上写 `tags`，告诉客户端这个数据源需要特殊处理。标签写在条目上而不是 `arguments` 里，
因此对所有数据源类型通用。标签随订阅更新覆盖到本地配置 `MediaSourceConfig.tags`，用户不能修改；
本地添加的数据源没有标签。

```json
{
  "schemaVersion": 2,
  "mediaSources": [
    { "id": "example", "tags": ["hls-ads"], "factoryId": "web-selector", "version": 2, "arguments": { } }
  ]
}
```

已知的标签见 `MediaSourceTags`：

- `hls-ads`：这个数据源的 HLS 播放列表可能插有广告。过滤插播广告要在起播前探测时间戳，会推迟开播，
  所以默认的「智能」模式只对带这个标签的数据源过滤，见 `HlsAdFilteringMode`。

客户端忽略不认识的标签，旧客户端忽略整个 `tags` 字段，所以新增标签不需要提升 `schemaVersion`。
订阅文件由第三方维护，已发布的标签不能改名。

### WebDAV 配置

WebDAV 在自定义数据源模板中配置 `name`、`baseUrl`、`username` 与 `password`。
`baseUrl` 是要扫描的媒体根目录，支持 HTTP(S) 和包含中文的路径；匿名访问可将账号与密码留空。
私有地址与局域网主机名标记为 LAN 资源，公网地址标记为 Online；使用 HTTP 时 Basic 凭据没有传输加密，建议使用 HTTPS。
数据源通过 `PROPFIND` (`Depth: 1`) 遍历子目录，每个包含视频的目录是一个可浏览条目，完整相对目录名与视频文件名参与搜索。
目录索引在实例内缓存五分钟，最多扫描 2000 个目录；大型文件库应指定更小的媒体根目录。
自动匹配按文件名解析全部剧集，无法解析集号的文件仍可在手动查找中选择。
播放与下载通过 `ApiVideoResolver` 获取文件 URL 与 Basic 认证头，持久化的资源 URL 不包含账号密码。
目录响应中的外部主机、根目录外路径和非直接子项不参与扫描。

服务器凭据保存在本机的数据源配置参数中，与已有 API Key 配置使用同一存储路径；密码字段在编辑器中遮蔽显示。

## 扩展数据源支持

有以下多种方法扩展数据源支持：

- （最简单）编写通用的数据源的配置。可以在 APP 内“设置-数据源管理”中添加 `Selector`、`JSON API` 和 `RSS`
  类型数据源。只需编写一些 CSS Selector 或 JSONPath 配置即可使用。
- 实现新的 `MediaSelector`。参考 `IkarosMediaSource`（位于 `datasource/ikaros`）。通常需要为 Animeko
  仓库提交代码，增加一个新的模块。

[Media]: ../../../../datasource/api/src/commonMain/kotlin/Media.kt

[MediaSource]: ../../../../datasource/api/src/commonMain/kotlin/source/MediaSource.kt

[MediaSourceTier]: ../../../../datasource/api/src/commonMain/kotlin/source/MediaSource.kt

[dmhy]: http://www.dmhy.org/

[Mikan]: https://mikanani.me/

[Ikaros]: https://ikaros.run/

[CSS Selector]: https://developer.mozilla.org/zh-CN/docs/Web/CSS/CSS_selectors
