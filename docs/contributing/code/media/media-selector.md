# MediaSelector

自动选择的实采回归用例、清洗规则和采集命令见
[实采数据驱动的自动选择回归测试](../../../../app/shared/app-data/src/desktopTest/resources/media-selector-traces/README.md)。

MediaSelector 是用于管理一组 `Media`
，通过对其进行过滤、应用用户偏好以及上下文信息，最终选择出单个 `Media` 资源的选择器接口。

MediaSelector 主要包含以下四个阶段：

1. **过滤**：基于条目和剧集信息，遍历每个 media，决定是保留还是排除一个
   media。当被过滤时，会携带排除原因。
2. **排序**：通过第一阶段的 media，将会按阶级（数据源或 channel 级，代表质量）、字幕类型等属性排序。
3. **偏好**：根据用户对这个番剧的偏好，只采取满足用户喜好的 media。
4. **选择**：支持手动或自动方式来选中某个 [Media]：
    - 手动调用 `select` 方法。
      点选当前正在播放的资源同样记录偏好, 但不广播资源切换事件, 播放与进度保持不变。
    - 自动通过 `trySelectDefault`、`trySelectCached` 或 `trySelectFromMediaSources` 等方法完成。
    - 临时选择 `selectTemporarily`：只更新本会话的选择，不写偏好。用于播放本地文件（拖入窗口或在自动匹配页选择）、
      关掉「记住选择」时的手动查找点选，见[选源界面](media-selector-ui.md)。

   最终选定的资源会存入 `selected: StateFlow<Media>`，并通过 `events` Flow 广播变更。

## 前提问题

在详细介绍算法之前，我们先解决一些动机问题。

### 为什么需要过滤和排序

- 数据源的条目搜索是不准确的。假设正在观看“日常”第一集，向数据源搜索“日常”，会得到“日常”以及其他任何包含“日常”的条目，如“坂本日常”；
- 数据源的剧集是不准确的。详见：[为什么要考虑两种序号](#为什么要考虑两种序号)。

### 为什么要考虑两种序号

因为数据源对于有分割放送的系列的查询是不准确的。数据源给出的序号是可能有歧义的，届时我们必须选取 `ep`
或 `sort` 匹配。

例如“无职转生”系列，在播放 `无职转生 第2部分` 的第 2 集（`ep=2`, `sort=13`）时，数据源可能会返回以下情况：

- (Q1). `无职转生`（01 ~ 11 话）和 `无职转生 第2部分`
  （01 ~ 12 话）
- (Q2). `无职转生`（01 ~ 11 话）和 `无职转生 第2部分`
  （12 ~ 23 话）
- (Q3). `无职转生`（01 ~ 23 话）

为了播放正确的剧集，我们可以使用条目内序号 `ep` 或者系列内序号 `sort` 匹配。一个正确的匹配算法应当：

- 对于 Q1 情况，根据名称*精确匹配*到 `第2部分` 的番剧，然后播放其中的 `02`（匹配 `ep`）。
- 对于 Q2 情况，根据名称*精确匹配*到 `第2部分` 的番剧，然后播放其中的 `13`（匹配 `sort`）。
- 对于 Q3 情况，根据名称*模糊匹配*到番剧，然后播放其中的 `13`（匹配 `sort`）。

#### sort 和 ep 匹配优先级的考虑

在上面的示例中，注意到有时候需要使用 `sort` 匹配，有时候又需要使用 `ep`。

一个合理的优先级方案是：

- 当精确匹配条目（番剧）标题时，优先使用 `ep` 匹配，其次使用 `sort`。
- 当模糊匹配条目（番剧）标题时，优先使用 `sort`，其次使用 `ep`。

更准确的剧集选择需要数据源能识别到季度信息和分割放送。

> 考虑边界情况：使用上述示例，但假设正在 `无职转生 第2部分` 的第 1 集（`ep=1`,
`sort=12`），如果优先级不是上述方案，则会匹配错误。

> [!WARNING]
>
> 此行为暂未在 Ani 4.8.0 中实现。4.8.0 实现的算法总是优先匹配 `sort`。
> 此问题在 [#1448](https://github.com/open-ani/animeko/issues/1448) 中跟踪。
> 下面的拆分季规则覆盖了 Q1 到 Q3 里当前条目是后半的情况。

### 拆分季的季内序号

Bangumi 把一季拆成几个条目时（`无职转生 第2部分`、`Re:0 第四季 夺还篇`，见[条目系列](../subjects.md#条目系列和续集)），
站点未必照拆。对 2026-10 几个常用网页源的抓取显示，后半的集在站点上只有三种编号：

- 后半自己一页，从第 1 集编号：站内序号等于 `ep`；
- 整季合成一页，从第 1 集编号，页名用前半的名字、季名或两段篇章名；
- 后半自己一页，但接着前半往下编（`第二季 Part.2` 是 14 至 25）。

后两种的站内序号都是**季内序号** `sort - max(季首 sort, 1) + 1`：
Bangumi 对同一季各段的 `sort` 连续编号，所以 `sort` 减去季首就是整季里的位置；sort 为 0 的序章不占号，
站点要么不给它编号，要么按官方记作第 0 集。它既不是 `ep`，也只在季首 `sort` 为 1 时等于 `sort`，
所以 `sort`/`ep` 两种匹配都对不上合并页：按 `ep` 会选到前半的同号集，按 `sort` 对 Re:0 这种全系列连续编号的会落到页面之外。

规则只对后半生效（第一段的季内序号就是 `ep`），只看数据源页面（BT 和本地缓存按通常规则），
并按页面的编号方式而不是按资源逐个判断。一个页面是一个数据源里同一条目名、同一线路的全部资源：
同一页的不同线路可能一个接着编、一个从 1 编，要分开看。先由页名判断页面属于哪一季、是哪一段：

| 页名 | 页面 |
| --- | --- |
| 带系列里其他季的季度编号（`第三季`、`Ⅲ`、`Season 3`，`第一季` 总是算存在） | 其他季，按其他季度排除 |
| 本季有季度编号而页名没有、也不含本季特有的篇章名，且系列里有没编号的另一季 | 那一季的（通常是第一季），按其他季度排除 |
| 当前条目自己的名字，或含有当前这段的分段标记（`第2部分`、`Part 2`、`夺还篇`）且不含其他段的标记 | 当前条目自己的页 |
| 前半的名字、季名、含有其他段的标记，或季度编号是本季的 | 本季的合并页或其他段的页 |
| 都不是，只与本季的名字相似 | 当作合并页 |

再按页面的编号接受站内序号：从大于 1 的序号开始编的页接受季内序号或 `sort`；
当前条目自己的页从 1 编时只认 `ep`，但条目数超过本段集数两个以上时页面装的是整季，认季内序号；
其他页只认季内序号，并且条目数必须超过前面各段的总集数加上前面各段可能占号的条目数（正片中间的特别篇、sort 为 0 的序章），
否则它只装着前半，或者多出来的只是编了号的特别篇：`86` 前半 11 集之后有 11.5 集，只有 12 个条目的合并页分不清第 12 个是它还是后半第 1 集。

自己的页面上多出的一两个条目通常是编了号的总集篇或特别篇，不能因此当成整季；超过两个才当成整季，
代价是用后半名字命名的合并页在后半刚开播的头两集会选到前半。
与条目名只是相似的页面不按 `ep` 匹配：它可能是合并页，按 `ep` 就选错了，宁可漏掉一个后半自己的页面。
站点把特别篇编进正片序号的长页面靠条目数认不出来，这种页面上后面各集的季内序号都会偏移，前面各段的特别篇数只能用来跳过最短的那种。

季内序号匹配的资源 `episodeMatchKind` 为 `SEASON`。页名去掉分段标记后与条目名或季名一致的记为精确匹配，
能进入快速选择。标题匹配规则对本季的页面用去掉分段标记的页名，并把前半的名字和季名也算作当前条目的名字，
`无职转生Ⅱ 到了异世界就拿出真本事 Part 2` 这样的页名才能与 `无职转生 第二季 ～到了异世界就拿出真本事～` 对上。

对 2026-10 抓取的 231 个页面、431 条线路按 10 个后半条目各两集做回放，共 1134 行，每行的正确答案按页名、条目数和编号方式人工核对：
不用拆分季信息时 65 行会选到错的集、146 行漏掉；用拆分季信息后没有选错，也没有漏掉。
条目数与各段集数对不上、人工也判断不了的 7 条线路（14 行）不计（序章是否占号、多出或缺少的条目是不是特别篇），
其中只比前半多一个条目的 3 条按上面的规则跳过，其余的仍按季内序号选。

拆分季由服务端从系列主线识别（sort 连续并且名字去掉分段标记后相同的相邻条目是同一季），随条目的系列关系下发，
`SubjectSeriesInfo.compute` 直接取用，客户端不自己识别。客户端只解析站点页名里的季度编号和通用分段标记。

页面规则独立于候选列表（`SplitSeasonPageMatcher`），[手动查找](media-selector-ui.md#手动查找)打开线路时按同一规则预选剧集，
自动选择与手动查找对同一页面给出同一项。

弹弹 play 的弹幕自动匹配也用这条规则，把弹弹的一部番剧当作一个页面（`SplitSeasonDanmakuMatcher`）。
弹弹常把拆分季合成一部番剧从 1 编号，并且只关联到第一段的 Bangumi 条目，所以后半在弹弹查不到关联时先用前面各段的条目查。
弹弹关联到当前条目的番剧，名字认不出时当作当前条目自己的页面。
后半只按标题和季内序号匹配，不按 `sort`、`ep` 或集名模糊匹配：合并番剧上还没有当前集时，它们会落到前半的同号集，
弹幕错集比匹配不到更难发现，匹配不到时用户还能手动选。
回归数据和核对方法见[拆分季弹幕匹配的实采回归数据](../../../../app/shared/app-data/src/desktopTest/resources/dandanplay-split-season/README.md)。

## 过滤阶段

在整个[资源查询-选择-播放流程](../media-framework.md#资源查询-选择-播放流程)中，资源主要是在
`MediaSelector` 环节过滤和排序。

> 这里说“主要是”，是因为 `MediaSource` 自身可以进行一些非常保守的过滤（例如按集号）。
> 数据源返回整个条目的资源，不按当前剧集裁剪；按剧集筛选是 `MediaSelector` 的第 0 条规则。

> [!TIP]
>
> 所有的过滤和排序算法的代码入口点位于 [MediaSelectorFilterSortAlgorithm][MediaSelectorFilterSortAlgorithm]。

过滤阶段目前是独立考虑每个 media 的。

过滤算法可以用以下简化的代码描述：

```kotlin
// class MediaSelectorFilterSortAlgorithm

fun filterMediaList(
    list: List<Media>,
    preference: MediaPreference,
    settings: MediaSelectorSettings,
    context: MediaSelectorContext,
): List<MaybeExcludedMedia> =
    list.filter { filterMedia(it, preference, settings, context) }

private fun filterMedia(
    media: Media,
    context: MediaSelectorContext,
    settings: MediaSelectorSettings,
    preference: MediaPreference,
    mediaListFilterContext: MediaListFilterContext?
): MaybeExcludedMedia {
    if (rule1()) return exclude()
    if (rule2()) return exclude()
    if (rule3()) return exclude()
    // ...
    return include()
}
```

### `MaybeExcludedMedia`

Sealed class [`MaybeExcludedMedia`][MaybeExcludedMedia] 表示一个可能被排除的资源，包含其被排除的原因。它包装一个
`Media`, 并将其标记为包含或者排除：

- 如果是包含（`MaybeExcludedMedia.Included`），还会携带一些元数据 `MatchMetadata`，方便后续排序：
   ```kotlin
   data class MatchMetadata(
       val subjectMatchKind: SubjectMatchKind, // FUZZY or EXACT
       val episodeMatchKind: EpisodeMatchKind, // NONE, EP, SORT, SEASON
       /** 条目名称相似度 */
       val similarity: @Range(from = 0L, to = 100L) Int,
   )
   ```
- 如果是排除（
  `MaybeExcludedMedia.Included`），还会携带被排除的原因。所有可能的原因将在 [过滤阶段](#过滤阶段) 列举。

### 过滤规则列表

参考代码中 [`MediaSelectorFilterSortAlgorithm.filterMediaList`][MediaSelectorFilterSortAlgorithm]。

第 0 条规则是**当前剧集匹配**：`episodeRange` 包含当前剧集的 `sort` 或 `ep` 才保留，
否则以 `MediaExclusionReason.EpisodeMismatch` 排除；`episodeRange` 为 `null`（无法解析集数）也视为不匹配。
条目名以 OVA 结尾的条目额外接受 `OVA` 类型的特别篇。
正在观看拆分季的后半时，数据源页面上的集改按[季内序号](#拆分季的季内序号)匹配。它先于本地缓存豁免，
否则看第 2 话时会自动选中第 1 话的缓存。自动匹配页不展示这类排除；
[BT 资源页](media-selector-ui.md#bt-资源页)把集数不符作为一种排除原因展示在已被排除的资源里，
取消按集筛选后列表基于不含第 0 条规则的条目级候选，没有这一原因。

页名是[服务端下发的名字](media-source.md#服务端下发的数据源名字)的数据源页面属于当前条目，这一点已经核实过，
所以它不经过条目名匹配规则，并记为精确匹配，能进入快速选择；下发的名字不加入条目名，其他页面仍按条目名匹配。
共用页面上的集已经由数据源对到了条目的剧集上，第 0 条规则对它只认 `sort`，不按 `ep` 或特别篇同号放宽，
也不套用拆分季的规则。专属页面照常对集，包括拆分季：下发的名字说明页面是谁的，不说明它怎么编号。

`MediaSelector.subjectCandidates` 跳过第 0 条规则、保留其余规则与排序，
提供整个条目的候选，供[批量下载](media-downloads.md#添加下载)按线路规划各集的资源，
以及 BT 资源页取消按集筛选时展示。

## 排序阶段

排序入口为 [`MediaSelectorFilterSortAlgorithm.sortMediaList`][MediaSelectorFilterSortAlgorithm]。
排序是**稳定**的，按以下优先级逐级比较，前一级相等才比较下一级：

1. **是否被排除**：`Included` 在前，`Excluded` 全部排在最后；
2. **播放器兼容性**：当前平台播放器不能正常播放的字幕类型靠后；
3. **资源类型**：本地缓存永远最前；其余按用户偏好的类型（`preferKind`，WEB 或 BT）排序；
4. **下载代价**：`Local` < `Lan` < `Online`；
5. **阶级（tier）**：按资源的*有效阶级*升序。有效阶级优先取该资源所属 channel 的阶级
   （`MediaSelectorSourceTiers.channelTiers`，以 `Media.properties.alliance` 为 channel 名），
   未配置时回退到数据源阶级，详见[数据源阶级](media-source.md#数据源阶级)；
6. **发布时间**：新的在前；
7. **条目名称相似度**：高的在前。

由于 channel 阶级参与第 5 级比较，同一数据源不同 channel 的资源可以与其他数据源交叉排序。
例如 A 源的 channel A/B 为 tier 0、B 源的 channel C 为 tier 1 时，排序为
`A/channelA、A/channelB → B/channelC`，而不是按数据源整体分块。

快速选择（`MediaAutoSelector.select` 的 WEB 阶段）同样按 channel 粒度判定：
只有有效阶级不超过阈值的资源才会被立即选择。

## Web 自动选择

切集时，本地缓存检查之后、本节所有阶段之前，播放页先按[浏览记忆](media-selector-ui.md#浏览记忆)回放：
命中即已完成选择，执行循环见到已有选择就不提交；未命中才进入下面的流程。回放与自动选择在同一协程里串行。

播放自动选择和播放失败换源统一调用 `MediaAutoSelector.select`。
`MediaSelectorAutoSelectUseCase` 只负责读取配置、subject 偏好及启用上次使用的源；
`MediaAutoSelector` 在一个执行循环中管理源订阅、阶段、内部纯决策及最终选择。
配置、阶段与决策类型都归属该类，不再提供 `.autoSelect` 或单独的快速选择入口。
首次自动选择以本地缓存为最高优先级：已有可用缓存时立即选择，即使记忆的 Web 源也已完成。
尚无缓存结果时，先等待所有本地缓存查询结束；空结果、失败或禁用均可放行。
缓存检查期间不会选择 Web 或 BT，也不会开始 Web 的两段计时；用户手动选择仍可结束等待。
缓存全部未命中后，按番剧记忆的 Web 源优先，并阻塞其他网络源的自动选择。
没有记忆的 Web 源，或记忆的 Web 源有线路在本次播放页访问中加载/播放失败且存在未失败的已播线路时，用本播放页里最近一个自动选中且累计播放了 30 秒（不含暂停与缓冲）的在线线路代替（不修改保存的偏好）：
前一集的源放不了而自动换过源时，下一集不必再从失败的源开始逐个试。同一个源内依次尝试当时的页面与线路、
当时的页面、名称精确匹配的其他页面；记忆的源就是它时，也先用当时的线路，因为记忆的线路可能正是放不了的那条。
`PREFERRED_SOURCE` 阶段跳过本次访问已失败的线路，已失败的最近播放线路也不参与该阶段。
`lastPlayedWebLine` 由 `AutoSelectExtension` 持有，失败线路集合 `failedWebLines` 由 `PlayerExtensionContext` 持有，两者都只在本播放页内有效，不写入偏好；
`PlayerLoadErrorHandler.handleError` 在处理失败换源前将失败的在线线路记入 `failedWebLines`；用户手动选择该线路时立即清除它的失败记录（同时清除 `lastPlayedWebLine`），自动选中该线路并累计播放满 30 秒后也会清除它的失败记录。
偏好 BT 时不使用 `lastPlayedWebLine`，在线资源那时只是没有 BT 的退路。
记忆源不存在或最终选不出资源后，开始两个截止时间：

| 阶段 | 允许选择 |
| --- | --- |
| 0 至第一截止时间（默认 5 秒） | 未失败且有效 tier 0 的精确匹配 |
| 第一截止时间至累计 15 秒 | 未失败且任意 tier 的精确匹配 |
| 累计 15 秒起（或最后可达阶段） | 允许已失败线路参与；精确匹配优先于模糊匹配，同匹配等级内未失败线路优先于已失败线路 |

每个阶段都先按匹配等级、再按是否失败、再按有效 tier 分组，只在最优组内应用偏好和既有排序（因此已失败的精确匹配仍优先于模糊匹配，且全部源均已结束或到达最后可达阶段时，若只剩失败线路仍会选用它）。
精确匹配使用 `SubjectMatchKind.EXACT`，相似度阈值不再决定能否提前选择。
源列表顺序不能覆盖 tier。所有候选仍需通过既有过滤，并来自成功完成的 Web 源。

截止时间只为尚未结束的源而等：Web 源全部结束后不会再出现新候选，等下去也不会改变结果，
因此立即做出计时器到达最后可达阶段时的同一选择。
设为无限等待的阶段永远不会到达，此时仍不选择更高 tier 或模糊匹配。
查询失败、需要验证码、被禁用都算结束；被限流的源到点会自动重试一次并可能返回结果，所以不算结束，截止时间照常生效。
自动启用的上次使用源在自动选择开始前启用，避免它在禁用状态下被当作已结束。

首次选择在 Web 全部结束且无 Web 候选时，按原有完成条件和偏好尝试已就绪的 BT 资源；
没有启用的 Web 源（包括全部禁用）时，等待所有剩余源完成后再选择。
有 Web 候选时，BT 不能绕过两段截止时间提前抢选；没有可选资源时结束。
15 秒是允许降级的时间，不是查询总超时：仍有源查询且没有候选时继续监听。
关闭快速选择时，等待 Web 源全部完成后选择精确结果；没有精确结果时，同样只在有源被限流时才等到第二截止时间再选模糊匹配。
播放失败换源仍只尝试 Web，两个截止时间均为 1 秒，
并在最后阶段无结果时返回，保留黑名单且不覆盖等待期间的手动选择。

`MediaAutoSelectSnapshot` 从源状态及对应结果直接计算过滤与偏好候选，
不读取 UI 候选流的旧回放。源完成时读取 fetcher 已发布的最终结果，再生成决策快照。
执行循环处理快照和定时器事件，只有它提交选择；提交使用 compare-and-set，且不保存自动选择偏好。

[MediaSelectorFilterSortAlgorithm]: ../../../../app/shared/app-data/src/commonMain/kotlin/domain/media/selector/filter/MediaSelectorFilterSortAlgorithm.kt

[MaybeExcludedMedia]: ../../../../app/shared/app-data/src/commonMain/kotlin/domain/media/selector/MaybeExcludedMedia.kt

## BT 与等待完成的选择

未启用 WEB 阶段时，同一个 `MediaAutoSelector` 执行按完成条件选择：

- 先选本地缓存，未命中时等待缓存查询完成；然后才考虑已完成的记忆 WEB 源及 BT。
- 等偏好类型的启用源全部完成后，按原有偏好规则选择；没有匹配候选时结束。
- 偏好类型没有启用的源，或没有类型偏好时，等待所有源完成。
- 等待 BT 完成不受记忆 WEB 源阻塞，也不使用 WEB 的两段超时。

下载缓存请求只需 `session.awaitCompletion()` 后调用 `mediaSelector.trySelectDefault()`，
不进入播放自动选择的计时流程。
