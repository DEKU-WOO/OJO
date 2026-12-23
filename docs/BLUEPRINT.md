# 📘 OJO（大眼仔）最终工程与产品需求蓝图（总纲）

> **文档定位：** 本蓝图汇总了「微博客户端」笔记本的全部调研成果与最终拍板决策，作为后续 Vibe Coding 与本地工程开发的唯一真理底稿（Single Source of Truth）。

---

## 一、 项目总纲与全局工程原则

### 1. 品牌标识与工程命名

* **双语显示名：** 中文环境显示为 **大眼仔**，英文环境显示为 **OJO**（规避 GitHub 与应用检索中的 `Weibo` 关键词风控）。
* **工程与存储路径：** 仓库名 `OJO`（本地目录 `D:\Code\OJO`），Android 包名 `com.ojo.app`，媒体导出路径统一为系统公共下载目录 `Download/OJO/Images` 与 `Download/OJO/Videos`（基于 `MediaStore.Downloads` / `Environment.DIRECTORY_DOWNLOADS` 写入）。

### 2. 四大全局工程原则

1. **成熟方案优先原则（核心）：** 凡涉及底层技术难点或易踩坑的模块（如微博接口解析、防盗链、超长图分块、实况图 MotionPhoto 封装、WebDAV 同步、验证码拦截），**一律优先复用成熟开源库与参考仓库的验证实现，绝不闭门造车**。
2. **数据与会话解耦原则：** 微博正文、列表与阅读进度锚点持久化在本地 Room 数据库；登录 Cookie 单独加密存储在 Android Keystore。Cookie 过期重登只替换凭证，**绝不丢失本地历史与阅读位置**。
3. **极简克制与 120Hz 流畅原则：** 面向小米澎湃OS 高刷屏幕，打包严格启用 Release + R8 + Baseline Profiles；信息流滑动无冗余入场动画，耗时排序/去重移至后台线程（`Dispatchers.Default`）。
4. **模块化扩展预留原则：** 当前聚焦「刷看 + 评/转/赞互动」，不做原生发博/编辑/删除，但底层照常收割双域名 Cookie、令牌 `st` 并预留全局微博变更事件流（`postChanges`），日后若需发博可直接以独立 `compose` 模块即插即用。

### 3. 技术栈与参考仓库分工

* **技术栈：** Kotlin + Jetpack Compose + Material 3 + Room + DataStore + OkHttp + kotlinx.serialization + Coil（+ `coil-gif`）+ Media3 ExoPlayer + Jsoup + 成熟分块看图库（如 `telephoto`）。
* **参考仓库字典（仅抄接口字段、防爬参数与底层机制，弃用原 UI）：**
  * **OpenWeibo：** 时间序关注流、写操作令牌 `st`、双排序评论、私信、`MediaStore` 媒体保存与全局变更广播。
  * **COBO：** 现代 Compose 状态管理、续看快照思路、互相关注识别、`Media3 + MotionPhoto` 实况图重封装。
  * **weiboX：** 全局风控验证码挂起/唤醒协调器（`CaptchaManager` + 内置 WebView）、`WebDavService` 备份实现。
  * **weibo-crawler / RSSHub / crawl4weibo：** 单用户资料字段、关注流/搜索路由、视频多清晰度档位（`1080p/720p/480p`）解析。

### 4. 开发、版本命名与云端构建工作流

* **本地 CLI 编码 + GitHub Actions 无 JDK 云端编译：** 在 Windows PowerShell 终端使用 Antigravity CLI 在 `D:\Code\OJO` 按 `AGENTS.md` 约束单线程迭代开发，严禁本地执行 Gradle/JDK 编译；推送至 GitHub 后由 Actions 云端编译出 APK 并通过非阻塞 `gh run` 轮询验证与自愈，下载至小米澎湃OS 真机完成 120Hz 实测回归。
* **`vx.y.z-raaa` 动态版本号、R8 Release 自动构建与无痛覆盖安装：** 仓库根目录维护 `version.properties`（`MAJOR`、`PHASE`、`PHASE_RUN_OFFSET`），Gradle 结合 `GITHUB_RUN_NUMBER` 动态计算 `versionCode = runNumber` 与 `versionName = v{MAJOR}.{PHASE}.{z}-r{aaa}`；GitHub Actions 统一执行 `./gradlew assembleRelease` 开启 R8 Full Mode 代码压缩混淆与资源缩减（`app/proguard-rules.pro` 全量保护 `kotlinx.serialization` 序列化模型与枚举、Room 数据库/DAO/迁移、OkHttp/Jsoup/Coil 3/Media3/Telephoto/ZXing/DataStore 及崩溃堆栈行号），输出 `OJO-${versionName}-release.apk` 并归档独立 `OJO-release-mapping`（`mapping.txt`）混淆映射表与 `OJO-release-apk` Artifact；回归阶段 `release` 构建暂沿用与 `debug` 一致的固定自用签名密钥库 `keystore/ojo-debug.jks`（Step 4 再切换为 GitHub Secrets 独立正式签名），确保真机可直接无缝覆盖安装而不丢失登录态与 Room 数据。CI 绿勾后自动创建对应版本号的 GitHub Release（优先读取根目录权威中文更新日志 `RELEASE_NOTES.md`，仅在缺失或为空时回退至最近 Commit 列表），客户端内置国内镜像加速更新引擎（`GHFast` / `GH-Proxy` / `GHProxy-Net` / 自定义源，故障自动回退直连），支持冷启动静默检测、梦幻紫圆角更新/版本说明统一弹窗（支持实时进度与取消下载）及 `FileProvider` 直拉系统安装器无缝覆盖升级。

---

## 二、 全局视觉、色彩与动效规范

### 1. 图标与主题锁定

* **固定应用图标（Adaptive Icon 精确规格，原创母版 `docs/icon_master.png`）：**
  * **背景层：** 极浅薰衣草白纯色底板（`#F7F2FA`），无渐变、无杂色。
  * **前景图形结构：** 原创「水墨晕染亮梦幻紫团子 + 精致四角星芒」造型（对齐 `OjoDangoAiIcon`，整体占比约 `55%` 留出宽敞四周呼吸感、严格落在 `66%` 安全区内接圆内）：圆润饱满的 Clannad 团子穹顶轮廓、内部两条水平居中对称的圆角短竖线眼睛（眼睛区域完全透明镂空，真实透出底层 `#F7F2FA` 浅紫白背景）、右上角一枚缩小精致的内凹四角星芒点缀右肩上方。
  * **前景色彩质感：** 坚持**纯平面 2D 剪影（严禁 3D 球形径向高光与凸起明暗）**，内部采用**通透亮梦幻紫水彩/水墨不规则晕染质感**（浅薰衣草紫 `#D8B4FE`、明快梦幻紫 `#C084FC` / `#A855F7` 至饱和紫罗兰 `#9333EA` / `#7E22CE`，通过多尺度分形云雾噪声、湿边水痕沉淀与宣纸纤维肌理自然晕开，缩小至桌面尺寸依然层次分明）。
  * **禁用动态取色：** **不配置** Android 13+ `<monochrome>` 桌面壁纸取色图层，浅色与深色模式下共用同一套固定图标。
* **禁用动态取色：** 全局关闭 Material 3 `Dynamic Color`，不提供自定义主题色选择器；设置页仅提供 **「浅色 / 深色 / 随系统」** 三档开关，切换时自动同步系统状态栏与导航栏图标反色。

### 2. 梦幻紫双色板（全局锁定）

* **浅色模式（Light 梦幻浅紫）：**
  * 主画布底色（`background` / `surface`）：`#FFF7FC`
  * 次级容器阶梯：`surfaceContainerLow #F8ECFA → surfaceContainer #F2E1F6 → surfaceContainerHigh #ECD5F2`
  * 核心强调色（`primary`）：`#AF52DE`（`onPrimary #FFFFFF`，`primaryContainer #F3D9FF`，`onPrimaryContainer #3F2A49`）
  * 主正文文字（`onBackground` / `onSurface`）：`#3F2A49`；次要信息 `#6E5778` + 低透明度分割线（`#6E5778` 14%）
* **深色模式（Dark 暗紫底 + 亮梦幻紫，杜绝纯黑与纯灰）：**
  * 主画布底色（`background` / `surface`）：`#140A19`
  * 次级容器阶梯：`surfaceContainerLow #1D1124 → surfaceContainer #271830 → surfaceContainerHigh #32203D`
  * 核心强调色（`primary`）：`#AF52DE`（`onPrimary #FFFFFF`，`primaryContainer #3B1E4B`，`onPrimaryContainer #F8DCFF`）
  * 主正文文字（`onBackground` / `onSurface`）：`#F8DCFF`；次要信息 `#BEA2C7` + 低透明度分割线（`#BEA2C7` 14%）
* **纯黑隔离例外：** 仅全屏原图查看器与全屏视频播放器的媒体画布采用纯黑（`#000000`）以还原色彩，控制层仍沿用深色梦幻紫体系。
* **全局弹窗、菜单与轻提示视觉统一（`OjoDialogs.kt`）：** 全应用禁用 MD3 默认反色矩形 `Snackbar`，统一接入 `OjoSnackbarHost` 自适应宽度居中悬浮胶囊（`24.dp` 圆角、深色 `surfaceContainerHighest 95%` + 淡紫 `primary 28%` 微描边，浅色 `surfaceContainerHigh 97%` + `outlineVariant 65%` 描边，避让导航栏与软键盘）；全仓 `AlertDialog` 统一使用 `OjoDialogTokens`（`24.dp` 圆角、`tonalElevation = 0.dp`、`surfaceContainerHigh` 底色）；全仓 `DropdownMenu` 统一 `18.dp` 圆角、`surfaceContainerHigh` 底色、`tonalElevation = 0.dp`、`shadowElevation = 8.dp` 与 `0.8.dp` 淡紫细描边。

### 3. 界面排版骨架

* **Read You 正文呼吸感：** 无厚重卡片外框，左右外边距 `20.dp`，头像（`40.dp`）与双行头部信息块（昵称行 + 时间来源行）垂直居中对齐，头像与右侧内容水平间距 `10.dp`（正文、转发框、画廊与操作栏统一对齐 `70.dp` 左边界），头部信息块与下方正文之间保持 `10.dp` 宽松垂直间距，条目上下内边距各 `16.dp`；拉开三层字号对比（主博昵称 `15.sp` SemiBold、正文 `14.5.sp` / 行高 `22.sp` / 字间距 `0.4.sp`、发布时间与来源 `12.sp`；转发框内 `@原博昵称` `14.sp` SemiBold、原博时间 `11.5.sp`）；认证博主昵称右侧配饱满圆润 8 瓣月饼花边纯矢量大 V 徽章 `OjoVerifiedBadge`（主博 `14.dp` / 转发框 `13.dp`，波谷半径 `0.90f` + 纯白粗体 `V`）；转发原博使用 `surfaceContainerLow` 配合 `12.dp` 圆角无描边填充，内嵌三档比例大图横向配图画廊（`4:3` / `1:1` / `3:4`，统一基准宽度 `maxContentWidth * 0.80f` + 安全高度上限 `310.dp` + 行高锁死防跳动底部对齐 + 右侧固定露 `20%` 视野 + `10.dp` 圆角 + 单张原图下载按钮）、原博全宽动态比例内联视频（`3:4`～`16:9` 钳制 + `ContentScale.Crop` / `RESIZE_MODE_ZOOM` 居中裁切）与圆角外链摘要卡片；砍掉冗余的翻译状态行；卡片顶部右侧接入定稿版团子 AI 纯矢量图标 `OjoDangoAiIcon`（底边对齐博主昵称行，`PathFillType.EvenOdd` 真实透明镂空对称竖线眼 + 右上角内凹四角星芒 + 深浅色统一的高通透梦幻紫斜向线性渐变 `#C084FC → #A855F7 → #9333EA`，在深色 `#15111C` 背景下与左侧大 V 徽章同明度协调，Phase 4 正式接入 AI 逻辑）。
* **全屏边缘容器动态对齐物理 R 角：** 通过通用工具 `rememberDisplayCornerRadius()` 在 Android 12+（API 31+）动态读取设备物理屏幕圆角半径（空值或低版本兜底 `40.dp`），统一应用于所有贴合屏幕边缘的全屏宽/全屏高容器（推向右侧的主界面卡片边缘、所有全屏宽度 `ModalBottomSheet` 顶部左右两角），替代 MD3 默认 `16.dp` / `28.dp` 小圆角。
* **Piko 版 X 沉浸滚动与居中极简顶栏（轻量半透明紫调）：** 开启 `enableEdgeToEdge()` 透明状态栏，主页 `LazyColumn` 全屏铺底，通过 `contentPadding` 避让上下栏初始高度；主页顶栏采用居中布局（56.dp 固定高度，正中显示 `OJO`，左侧头像按钮唤起侧边栏，不设右上角搜索图标，搜索统一收口至底部「发现」Tab）；**上下两栏统一采用无边线 `surface.copy(alpha = 0.96f)` 半透明紫调表面**，不引入高开销实时模糊，保证 120Hz 满帧且全程零闪烁；**整个顶部栏（`statusBarsPadding()` + 56.dp 居中 `OJO` 行 + 横向分组切换栏）作为唯一刚性整体，仅通过 `graphicsLayer { translationY }` 随信息流 1:1 整体上推与同步归位**，杜绝多段式错位；底部导航栏采用 `16.dp` 方向累计阈值 + `180ms` 平滑 `graphicsLayer { translationY }` 显隐；屏幕最顶部（`y = 0` 起，高度精准贴合 `WindowInsets.statusBars`）常驻纯 `Brush.verticalGradient` 柔和渐变遮罩（`0.0f` 为 `background.copy(alpha = 0.92f)`、`0.35f` 为 `background.copy(alpha = 0.68f)`、`0.70f` 为 `background.copy(alpha = 0.36f)`、`1.0f` 为 `Color.Transparent`），顶栏推走后下边缘精准止于状态栏底边不压内容、无实心额头与硬切线；上滑（`dy < 0`）零拦截直达 `LazyColumn` 实现第一像素 1:1 跟手滚动。
* **双层视差推拉侧边栏与 Read You 一二级设置菜单：** 替代默认覆盖式抽屉，在主页非横向滚动画廊区域右滑或点击左上角头像时，主界面整体向右平移至屏幕约 `82%～84%` 处（右侧保留 `16%～18%` 暴露区，带动态屏幕 R 角裁切与轻阴影，点击或左滑关闭）；底层侧边菜单栏固定铺底，随展开进度从 `95%` 平滑放大至 `100%` 并伴随轻微透明渐显；侧边栏精简为顶部个人资料头 + 核心导航项 + 左右对称内缩 `24.dp` 分割线 + 左下角固定「设置」入口与右下角底部对齐的版本号（`BuildConfig.VERSION_NAME`）；点击「设置」进入 Read You 宽松呼吸感一二级设置菜单（大号标题 `30.sp` + 宽间距图标/主副标题无右侧箭头），一级菜单收敛为 **「外观与主题」「关注分组管理」「备份与恢复」「开发者选项」「帮助与关于」** 五大分类（其中「帮助与关于」集成应用内镜像源更新与系统「默认打开微博链接」直达入口），支持系统侧滑与返回键逐级回退。

### 4. 流体物理动效规范（`OjoMotion.kt` 统一收口）

* **统一三档重量级与直觉曲率：** 全应用禁止各页面散落过短硬编码动画时长，统一引用 `ui/theme/OjoMotion.kt`（进场 `EnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)`，退场 `ExitEasing = CubicBezierEasing(0.25f, 0.0f, 0.2f, 1.0f)`）：
  * **重型（整页空间变换）：** 层级横滑 `320ms / 270ms`（硬保底 `>= 240ms`）；一镜到底（`SharedTransitionLayout` `boundsTransform`）采用柔和 `340ms` 进场与 `280ms`（硬保底 `>= 260ms`）退场曲线，保持 `navStack` 退至 `null` 时的 `using null` 与满屏占位不变。
  * **中型（局部浮层 / 抽屉 / 全屏媒体）：** `290ms / 240ms`（硬保底 `>= 220ms`），全面覆盖楼中楼弹窗（关闭时先 `sheetState.hide()` 播完向下滑出动画再置空状态）、AI 四圆角悬浮窗、内置 WebView、全屏看图器与全屏视频播放器；侧边栏与全屏看图器手势松手归位强制 `.coerceAtLeast(220)` ms，杜绝猛甩瞬移。
  * **轻型（栏位 / Tab / 菜单 / 提示胶囊）：** `190ms / 170ms`（硬保底 `>= 160ms`）。
* **MD3 一镜到底容器变换：** 使用官方 `SharedTransitionLayout`，实现全宽不透明信息流微博卡片原地放大为详情页（`sharedBounds`，全屏不透明画布底色仅作用于最底层页面容器确保深色模式纯净无泛白；主页底部导航栏以顶层 `zIndex` 悬浮于信息流上方，显隐进度直接绑定 `navStack.isNotEmpty()` 避免过渡态丢失；返回详情页时重置残余双击/下拉状态，防止误触发回顶与刷新）、缩略图原地放大为全屏看图器（`sharedElement`），返回精确缩回原位。
* **吸收 liquid-glass 交互编排：**
  * **浮层原地生长：** 视频倍速/分辨率长按气泡、底部「更多 ⋮」菜单均从触发按钮边缘配合弹簧曲线原地撑开。
  * **状态对称接力（无底托 4 团子连续行波加载指示器）：** 全应用统一使用原创无底托 `OjoDangoWaveLoadingIndicator`（4 只透明镂空双竖线眼梦幻紫团子直接悬浮，绝不使用圆形托盘或背景卡片，按正弦行波公式 `offsetY_i = amplitude * sin(phase - i * 1.45f)` 周期 `1100ms` 连成平滑 S 型连续波浪并随切线轻微俯仰）；顶栏下沿建立 `clipToBounds()` 裁切轨道，下拉时列表跟手阻尼下移（上限 `96.dp`）并随拉动进度联动 4 团子波浪，未松手绝不提前触发请求；松手后列表弹性回弹，刷新完成并执行原地锚定后，4 团子指示器先向上原路缩回顶栏后方（`160ms`），紧接着增量提示胶囊从顶栏下沿滑出至同一悬浮位（`200ms`），停留 `2000ms` 后原路向上滑回顶栏后方消失（`180ms`）。
  * **连续滑移指示器：** 分组、详情页转发/评论、消息四分类的指示条随滑动进度连续位移并伴随微弹性拉伸。
* **克制边界：** 信息流上下快速滚动时**不做**卡片逐条飞入/缩放入场动画，保证浏览冷静、稳跑 120Hz。

---

## 三、 七大功能模块详细规格

### 模块一：底层登录、会话加密与风控兜底

* **零匿名冷启动分流：** 彻底砍掉访客模式。启动读取 Keystore 加密 Cookie，有效则秒开主页并加载本地缓存，为空或接口返回失效则直跳登录页。
* **MD3 外壳 + WebView 双域名收割：** 外层套标准 MD3 `Scaffold`（顶栏标题 + 刷新按钮 + 线性进度条），内置 WebView 加载微博官方登录页，登录成功跳回瞬间自动提取 `m.weibo.cn` 与 `weibo.com` 双域名 Cookie，调用 `/api/config` 验证并获取令牌 `st` 后自动销毁 WebView 切入主页。顶栏右上角保留小图标入口支持**手动粘贴 Cookie 字符串兜底**。
* **全局风控拦截器：** 统一拦截行为验证码状态码（如 `ok: -100`），挂起当前请求并弹出轻量内置小 WebView 完成滑块验证，通过后自动重试原请求。

### 模块二：主页信息流与顺序阅读机制

* **关注流与前置降噪：** 支持全部关注流与自定义关注分组横向切换；所有信息流与搜索结果在入库及渲染前，统一经过**本地关键词屏蔽词库与用户黑名单**拦截。
* **原地锚定刷新（逆序拉取 + 顺序阅读）：**
  * 采用全应用统一的无底托 4 团子连续行波加载指示器（`OjoDangoWaveLoadingIndicator`）与自定义零冲突下拉状态机：下拉带阻尼位移（`96.dp` 上限）且跨过阈值触发轻震动（`TextHandleMove`），松手才触发刷新并弹性回弹。
  * 新微博插入索引 `0` 的同一帧，列表自动补偿滚动位置**锁定当前屏幕顶部原微博不跳回顶部**；刷新器上缩藏入顶栏后，增量提示胶囊对称滑出 `↑ 获取了 X 条新微博`（停留 2 秒后原路向上滑回顶栏后方）。主动切换关注分组时同样自动保存旧分组锚点、恢复新分组锚点后触发一次原地锚定刷新并滑出增量提示胶囊（冷启动保持仅展示本地缓存不抢占视线）。
  * **时间断层（Gap Loading）：** 跨天刷新出现未读断层时，在交界处插入可点击的「还有更多未读微博，点击向下加载」分割条。
* **长微博（超 140 字）加载策略：**
  * 解析主博与转发原博正文时统一剥离末尾多余 `...全文` 链接与叠字省略号（保留单一干净的 `…`），并同步标记转发原博长文状态支持原地展开。
  * 后台通过**四道安全阀**（列表停稳 600～800ms 防抖、单通道间隔 300～500ms 串行排队、本地缓存不重复抓、报错自动熔断）静默预加载 `/statuses/extend` 全文。
  * 信息流内**保持折叠态**并显示「查看全文」，点击正文、查看全文、评论按钮或转发原博卡片平滑一镜到底跳转至 `PostDetailScreen`（支持嵌套跳转原博与逐层返回）。
* **信息流媒体卡片：**
  * **横向大图画廊：** 放弃九宫格小缩略图，默认将 `/orj360/`、`/wap360/`、`/thumbnail/`、`/bmiddle/` 升级加载新浪 CDN **`mw1024`** 清晰度档位（剥离 query 参数后严格过滤 `.mov`/`.mp4`/`.m3u8` 及 `livephoto.us.sinaimg.cn` 等伴生视频 URL，结合 `pic_infos` 构建 `mw1024 → bmiddle → large → thumbnail` 多级自动回退链，检测到 `width <= 2 || height <= 2` 异常图同步自动降级，并显式禁用 `RGB_565` 确保小字锐利）。建立「统一基准宽度（`maxContentWidth * 0.80f`）+ 三档比例裁切（横图 `>1.15` 锁 `4:3` / 方图 `0.85~1.15` 锁 `1:1` / 竖图 `<0.85` 锁 `3:4`，`ContentScale.Crop` 居中裁切）+ 安全高度上限与固定行高防跳动」规范：主博与详情页 `maxItemHeight = 360.dp`、转发框 `maxItemHeight = 310.dp`，同条微博混排时预先取最大高度锁死 `LazyRow` 行高并配合 `verticalAlignment = Alignment.Bottom` 底部对齐，确保无论单图/多图/横竖图首图均占 `80%` 宽度且右侧稳定留出约 `20%` 视野。`LazyRow` 占满全宽并设 `start = 70.dp` 内边距实现**静止态严格对齐正文左边界、左滑时通栏破界延伸**；每张图右下角叠加无底纯白线性「单张原图下载」图标（带微弱底角渐变）。
  * **全局点赞图标锁定：** 全应用微博、评论点赞与侧边栏入口统一采用原创双态圆润大拇指矢量图标 `OjoThumbUpIcon`（未赞 `1.75.dp` 圆头描边 / 已赞 `primary` 实心填充 + 透明镂空竖缝）。
  * **主页返回二次确认：** 处于主页根视图时拦截系统返回，轻提示「再按一次退出大眼仔」，`2000ms` 内再按退出应用。
  * **内联视频：** 主博、转发原博与详情页内联视频容器统一拉满所在内容列全宽（`Modifier.fillMaxWidth()`），按元数据原始宽高比动态钳制于 **`3:4`～`16:9`**（无有效尺寸默认 `16:9`），静态封面使用 `ContentScale.Crop`、播放器 `PlayerView` 使用 `AspectRatioFrameLayout.RESIZE_MODE_ZOOM` 实现居中铺满裁切（`9:16` 竖版视频在全宽 `3:4` 画框内无黑边、不拉伸变形且居中保留核心画面与字幕）；信息流内静音自动播放，左下角无底纯白等宽数字**实时倒计时**，右下角并排无底纯白线性**静音开关**与**最高清视频下载按钮**（底层铺极淡渐变压暗防白底不可见）；当主博或转发原博已解析出视频卡片时，正文清洗收尾自动剥离末尾冗余的 `xxx的微博视频` / `xxx的秒拍视频` / `微博视频` 链接后缀。
  * **操作栏收口（5 等分均匀排布）：** 底部操作栏采用等宽 5 槽位（转发 / 评论 / 点赞 / 真实收藏书签 / 更多 `⋮`），收藏按钮直连网页端有效接口 `weibo.com/ajax/statuses/createFavorites` & `destoryFavorites`（JSON 请求体 + 双域名 Cookie + `X-XSRF-TOKEN`）实现乐观更新、轻震动、Room 防淘汰保护与失败自动回滚；原右上角「更多 ⋮」下沉至最右侧，统一收纳保存全部原图、屏蔽博主、关键词过滤等低频动作。

### 模块三：详情页交互、二级页面与长图分享

* **微博详情页（顶栏标题「微博正文」）：**
  * **沉浸式刚体可推顶栏与顶栏下沿下拉刷新：** 完全复刻主页刚体顶栏架构（`statusBarsPadding()` + `56.dp`「← 微博正文」，通过 `NestedScrollConnection` 驱动 `graphicsLayer { translationY }` 整块推离/归位），并在最顶层叠加 `WindowInsets.statusBars + 16.dp` 垂直渐变遮罩（`0.0f..0.65f` `background.copy(alpha = 0.92f)` → `1.0f` `Transparent`）消除硬切线；右上角 `OjoDangoAiIcon` 与博主昵称首行底边对齐；顶栏下沿接入同款无底托 4 团子下拉刷新轨道，下拉同步刷新微博详情（同步 Room 与 `PostChangeBus`）及当前列表。
  * **去固定吸顶、去分割线、去底部常驻操作栏：** 全页置于单一非吸顶 `LazyColumn` 中随手势自然整体滚动，完全移除 `HorizontalDivider` 与底部常驻互动栏，依靠留白与排版层级区分区块。
  * **正文下方合一 5 按钮双模互动栏：** 按「转发 / 评论 / 点赞 / 收藏 / 更多 `⋮`」排布；「转发」与「评论」**短按**原地切换下方流并高亮计数（列表区保持最小高度锚定防跳顶），「点赞」**短按无效**；**长按（约 280ms + 震动）**「转发/评论」在 5 按钮栏正下方原地向下挤出动态 3 行内联输入框（转发支持「同时评论给原博」勾选框），**长按**「点赞」触发赞/取消赞切换。
  * **评论区、楼中楼、自发评论删除与富媒体内联输入闭环：**
    * 激活评论流时在 5 按钮栏垂直下方右对齐展示「按热度（`flow=0`） / 按时间（`flow=1`）」切换胶囊，主通道直连 `weibo.com/ajax/statuses/buildComments`（分别回退 `hotflow` 与 `comments/show`）实现真实按时间排序；ViewModel 为双排序与转发流维护独立状态桶与游标。评论配图解析全面兼容 `pic`、`pic_infos`、`url_struct`（含 `pic_infos`/`pic_ids`/`actionlog` 载荷）及纯 `pid` 兜底拼接 `sinaimg.cn`，统一构建 `mw1024 → bmiddle → large` 回退链并过滤视频后缀；主评论与楼中楼均在正文下方、4 按钮互动栏上方通过 `FallbackMediaAsyncImage`（`allowRgb565(false)`）渲染紧凑圆角缩略图（圆角 `12.dp`、最大高度 `150.dp` 按比例自适应）并预留 `onCommentImageClick(imageUrl, largeUrl)` 回调供 Phase 2B 接入全屏看图器。
    * 楼中楼 `ModalBottomSheet` 配置 `skipPartiallyExpanded = true` 一次性顺滑展开；主评论与楼中楼子评论针对当前登录账号（`authorId == currentUid`）在头部最右侧提供 `16.dp` 删除按钮及 MD3 二次确认弹窗，确认后调用 `comments/destroy` 同步更新列表、Room 与 `PostChangeBus`。
    * 每条主/子评论底部附带「回复 / 转发 / 复制 / 点赞」防误触 4 按钮栏（约 280ms 长按触发），长按点赞直连 `m.weibo.cn/api/comments/like` 与 `weibo.com/ajax/statuses/likeComment`；长按回复/转发原地向下挤出默认 3 行动态撑高内联输入框，支持进程内存级单槽位草稿（不落盘、同目标自动回填/跨目标「恢复上次草稿」）、左下角「单图上传（`statuses/uploadPic` 自动压缩 `<=4MB`）+ 微博官方全量 124 个默认表情纯图标网格（`LazyVerticalGrid` 7 列 × `40.dp`、`160.dp` 4 行滚动视口）」、右下角悬浮「取消 / 发送」，以及高优先级 `BackHandler` 优先收起键盘与输入框（退出销毁强制清空）。
* **长图分享定型（Phase 2A 已落地）：** 基于 `com.google.zxing:core` 离线二维码 + `LongImageShareGenerator`（`Dispatchers.Default` 固定 `1080px` 宽、浅色紫调卡片美学），绘制博主信息头、完整正文（长文自动静默拉取 `/statuses/extend` 补全）、转发原博底卡、配图硬上限（整张长图总计最多绘制前 **2** 张配图；主博无图则取转发原博前 2 张；原配图总数 `> 2` 时在第 2 张下方绘制圆角浅紫提示条 `#F3E8FF / #7C3AED`「还有 N 张图片未展示 · 扫码查看原微博」）、单张超长图顶部节选保护（等比高超 `2200px` 仅通过 `BitmapRegionDecoder` 截取顶部 `2200px` 并叠加底边白色渐隐与「超长图片已节选」）、按目标宽度精确控制 `inSampleSize` 高清解码（绘完即 `recycle()`，上限 `16000px`，JPEG 质量 **`92`**）与底部原博直达二维码（`https://m.weibo.cn/detail/{id}`）；通过动态物理 R 角 `LongImageShareSheet` 支持滚动预览、弹窗根 `Box` 最顶层（按钮栏正上方 `zIndex` 置顶）轻量紫调悬浮反馈胶囊（保存成功/失败即时弹出，停留 `2200ms` 自动淡出，杜绝被 `ModalBottomSheet` 独立窗口遮挡）、Android 10+ `MediaStore.Downloads` 保存至 `Download/OJO/Images/OJO_share_*.jpg` 与 `FileProvider` 系统 `ACTION_SEND` 分享。
* **他人与自己用户主页（Phase 2A 已落地，现代社交精简风 + 全量资料）：**
  * 保留 16:9 窄幅封面图（无封面采用梦幻紫渐变兜底，上滑折叠并模糊融入顶栏与状态栏），头像半压底边带同色描边；他人主页右侧并排「私信」图标与「关注 / 已关注 / 互相关注」胶囊按钮（直连 `friendships/create` & `destroy` / `destory` 乐观更新与失败回滚），自己主页切换为「我的互动」快捷入口；顶栏右上角「搜 TA 的微博」放大镜与「关注 / 粉丝」数字已全量接入 `SearchScreen` 与 `RelationListScreen`。
  * **全量个人信息：** 桌面主通道并行请求 `profile/info` + `profile/detail`（失败回退 `m.weibo.cn` `getIndex`），完整解析昵称、认证与理由、简介、IP 属地、关注/粉丝/微博数、性别、生日、所在地、注册时间、教育、公司与阳光信用；首屏展示核心字段，其余通过「展开更多资料 ▾」原地柔和展开。
  * 内容分页提供 **「全部 / 原创 / 图文视频」** 三个独立状态桶轻量 Tab（对接 `statuses/mymblog` 与移动端 `107603{uid}` 回退），全应用侧边栏「个人主页」与头像、信息流/详情页博主与转发原博作者、主评论与楼中楼子评论头像/昵称均已串联接入，支持多层交替嵌套返回。
* **发博/编辑/删除边界：** 当前版本不做，保留底层扩展位。

### 模块四：多媒体分级加载、全屏查看器与播放器

* **导出目录规范：** 所有保存的静态图片、长图分享与封装后的实况动态照片统一写入 `Download/OJO/Images`；所有下载的 MP4 视频统一写入 `Download/OJO/Videos`（Android 10+ 走 `MediaStore.Downloads` 无需申请存储权限）。
* **WiFi / 移动网络清晰度自动分流引擎（`data/media/MediaQualityManager.kt`，Phase 2B 第二步已落地）：**
  * 通过 `ConnectivityManager` + `NetworkCallback` 实时区分 `WIFI` / `CELLULAR` / `OFFLINE`，设置页新增 Read You 二级菜单 **「媒体与清晰度」**（副标题「WiFi / 流量画质分流与信息流视频自动播放」），支持 DataStore 持久化并实时生效：
    * **信息流图片清晰度：** 默认「自动（WiFi `mw1024` / 流量 `bmiddle`）」，可覆写「始终高清 / 省流」；全屏看图与保存原图不受限，始终优先 `large`。
    * **视频清晰度策略：** 默认「自动（WiFi 优先 `1080P/720P` / 流量优先 `720P/480P`）」，可覆写「始终最高清 / 省流标清」。
    * **信息流视频自动播放：** 默认「仅 WiFi 自动静音播放」，可切换「始终自动 / 关闭」。
    * **默认播放速度：** 默认 `1.0x`，支持 `0.75x / 1.0x / 1.25x / 1.5x / 2.0x / 3.0x` 六档持久化配置（`StateFlow` + `CompositionLocal` 透传），信息流内联与全屏起播新视频自动应用并实时同步至活跃播放器；全屏内临时调整倍速仅作用于当前会话，切换视频自动恢复默认倍速。
* **超长图与实况图（Live Photo，Phase 2B 第一步已落地）：**
  * **超长图：** 高宽比 $\ge 3$ 时信息流加极简「长图」角标，进入全屏自动切入 **`me.saket.telephoto:zoomable-image-coil3`** 分块高清解码引擎（复用 `OjoCacheManager` Coil 3 `ImageLoader`，`allowRgb565(false)`），按屏宽（`FillWidth` + `TopCenter`）从顶部顺滑滚动浏览。
  * **实况图：** 信息流仅显静态图 + 左下角「LIVE」标（严禁列表自动播以保 120Hz）；全屏停稳至实况图页（`settledPage`）延迟约 `120ms` **自动播放一遍**伴生动态视频（严禁预播非当前页），播完平滑淡出恢复高清静图；点击左下角 `LIVE` 标识或长按画面仍可随时重播；翻页、放大或触发下滑关闭时立即停止并释放播放器；下载时参考 COBO 方案在 `OjoMediaSaveManager` 中完成 `.mov`/异常轨道无损重封装（`MediaExtractor` + `MediaMuxer`，线性 PCM 自动转码 AAC），写入标准 Google/小米兼容 **`GCamera:MotionPhoto` + `Container:Directory` + `MicroVideoOffset`** XMP 元数据后拼接 MP4 流，原子落盘至 `Download/OJO/Images/OJO_LIVE_${timestamp}.jpg` 并触发 `MediaScannerConnection.scanFile`（伴生视频异常时优雅降级保存高清静态原图并轻提示）。
* **全屏原图查看器（`ui/media/FullscreenImageViewer.kt`，Phase 2B 第一步已落地）：**
  * 挂载于 `OjoHomeScreen` 全屏无边距透明 `Dialog`（置顶覆盖包括楼中楼 `ModalBottomSheet` 在内的任意页面，挖孔屏 `SHORT_EDGES` 满屏纯黑 `#000000`）；彻底去掉顶部返回与更多按钮，仅支持**系统侧滑返回**与**未放大态下的单指下滑拖拽关闭**（跟手缩放 + 黑底透明度渐隐，严禁上滑关闭，放大或超长图滚离顶部时不误触发）。
  * **单击沉浸开关：** 默认显示系统状态栏（`WindowInsetsControllerCompat` + `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`，退出 100% 恢复原状态栏与图标反色）、单图模式仅保留右下角下载按钮、多图模式展示底部**迷你圆角缩略图横条**（梦幻紫微高光边框并居中跟随 `HorizontalPager`）与底部居中「下载全部」胶囊（顺序批量保存带 `正在保存 2/9…` 进度回调）及右下角单张下载按钮；**单击任意处**同步显隐全部控件与系统状态栏；所有保存提示以置顶悬浮胶囊呈现。
  * **全链路看图/保存入口：** 已接通信息流原创/转发配图与「更多 ⋮ → 保存全部原图」、详情页主博/转发/主评论/楼中楼子评论配图、用户主页时间线配图与高清头像点击、以及「我的点赞/收藏」归档列表配图。
* **全局播放器池、内联静音自动播放与全屏四区盲操播放器（Phase 2B 第二步已落地并迭代抛光）：**
  * **多清晰度解析与规范化去重（`WeiboFeedParser`）：** 优先解析桌面端/新版 `playback_list`（精确 `quality_label`、码率与分辨率，含 `1080P/2K`），结合 `template=WxH` 参数与短边分辨率识别；解析旧版 `urls` / `media_info` 时按去除 query 签名参数后的规范化路径/文件标识严格去重，并将与 `720P` 同路径或同分辨率的「高清」合并仅保留明确像素数字标签（严禁重复），去重后按 `4K > 2K > 1080P > 720P > 540P > 480P > 360P > 高清 > 标清` 降序排列（同时提供 `isVideoUrlExpired` / `isVideoQualitiesMissingOrExpired` 校验 `Expires` 时间戳与 `dedupeVideoVariants` 兼容本地旧缓存）。
  * **全局单实例播放器池与过期流静默刷新（`data/media/OjoPlayerPool.kt` & `PostDetailRepository`）：** 全局最多保留 1 个活跃主 `ExoPlayer`（携带防盗链 Referer / UA、默认关闭循环 `REPEAT_MODE_OFF`），并搭建进程级共享 **`SimpleCache`（统一落盘于 `cacheDir/video_cache` 与 `OjoCacheManager` 统计目录对齐，启动自动清理旧版残留 `media_cache`，`LeastRecentlyUsedCacheEvictor` 容量与开发者选项「媒体磁盘缓存上限 `500M / 1G / 2G`」实时联动，清空媒体缓存时同步安全释放并清空 `SimpleCache`）** 供主播放器与副预览播放器共用实现本地 0ms 缓存命中；支持进度无损切换清晰度、单档播放失败自动回退下一档、全局默认播放速度实时联动，以及「信息流内联 → 全屏 → 返回信息流」同实例零黑屏 Surface 无缝接力；当点击视频进全屏检测到 URL `Expires` 已过期/清晰度缺失，或播放触发 HTTP 403/410、`PlaybackException` 时，单次会话内最多自动静默请求 1 次最新单条微博（优先 `weibo.com/ajax/statuses/show` 获取完整 `playback_list` 含 1080P，回退 `m.weibo.cn/statuses/show`），回写更新 Room `PostDao` 后无缝重载续播；详情页下拉刷新（`refreshPostFromNetwork`）同步覆写 Room 中的最新 `mediaJson` / `retweetedJson`；应用 `ON_STOP` 自动暂停防后台偷跑声音。
  * **最高清视频导出：** `OjoMediaSaveManager.saveVideoToDownloads` 自动选取最高清 progressive MP4 档位（排除 `.m3u8` HLS），通过 `MediaStore.Downloads` 原子写入 `Download/OJO/Videos/OJO_${postId}_${timestamp}.mp4` 并刷新相册。
  * **信息流内联视频：** 主博、转发与详情页内联视频统一全宽并按 `rawRatio.coerceIn(3f / 4f, 16f / 9f)` 渲染，`ContentScale.Crop` 封面配合 `RESIZE_MODE_ZOOM` 居中铺满裁切；`LazyColumn` 停稳 `250ms` 后自动锁定视口最居中且可见比例 `>= 60%` 的带视频卡片静音起播；居中播放/重播图标与右下角静音/有声、最高清下载图标统一采用**无黑底纯白图标**（叠加轻微投影保障亮画面可读性，外围均保留至少 `36.dp × 36.dp` 透明点击热区，与图片卡片无底下载图标视觉统一），底层铺 `36.dp` 柔和渐变遮罩（`Transparent → Black 28%`）衬托左下角实时递减倒计时与右下角图标；点击视频直接带着当前进度与同一 `ExoPlayer` 实例（自动解除静音）进入全屏。
  * **全屏沉浸视频播放器（`ui/media/FullscreenVideoPlayer.kt`）：** 纯黑画布默认隐藏全部控件与系统栏（`SHORT_EDGES` 挖孔屏满屏），单击显隐并 **3 秒无操作自动淡出**，双击播放/暂停/重播，播完停在重播按钮；**全部操作按钮（静音、下载、播放/暂停、倍速胶囊、分辨率胶囊、旋转全屏、中央重播按钮）与 `FullscreenImageViewer` 视觉完全统一**（暗紫半透明底色 `#CC21142B` + 淡梦幻紫 `0.75.dp` 微描边 `#4DD4B8FF`，单档不可选分辨率按钮保留同色系暗紫底并降低文字与描边透明度呈紫调置灰态）；系统侧滑返回退出并自动恢复竖屏与系统栏；配备 `24.dp` 边缘安全隔离带的**四区盲操手势**（下半屏 `50% ~ 92%` 水平进度盲滑、左 1/3 垂直亮度、右 1/3 垂直音量、中 1/3 垂直下滑**仅对横屏视频**切换横竖屏，超过 `touchSlop` 首帧轴向锁定共存）；底部重构为 **X 风格三色极简细轨进度条**（自定义 `Canvas`：常态 `3.dp` / 拖拽 `5.dp`，未缓冲底轨白 `22%` / 预读缓存白 `48%` / 已播进度梦幻紫 `primary`，拖拽态保留原起跳点半透明圆点标记）；拖动进度条或下半屏左右盲滑时**主画面不断流**，游标正上方（左右 `coerceIn` 防越界）浮现圆角 **实时视频帧预览小窗**（进入全屏即常驻初始化静音副 `ExoPlayer`，共享 `SimpleCache` 优先绑定主播放器同源当前 URL、`SeekParameters.CLOSEST_SYNC` + 稳定 `TextureView` 绑定 + `STATE_READY` 解码预热 + `100ms / >=400ms` 节流刷新；首帧渲染后连续拖动保留上一帧不再覆盖转圈，异常或 `2500ms` 超时自动降级为清晰封面底图 + 大号等宽目标时间戳与相对偏移如 `01:18 (-00:12)`），并按横向位移每 `9.dp` 触发机械表冠 `CLOCK_TICK` 震动（`25ms` 防抖，回原点或触首尾触发确认脉冲）；右下方 **「倍速」「分辨率」「旋转」** 通过 `rememberUpdatedState` 修复短按循环闭包问题（起播新视频默认同步全局倍速，会话内临时改速不篡改全局默认），长按（`>180ms`）在根层按钮正上方独立弹出暗紫玻璃气泡菜单（不扰动底栏 `Row` 基线对齐），基于各选项 `positionInRoot` 真实 `[topY, bottomY]` 区间实现指哪选哪绝对坐标滑选（跨行 `TextHandleMove` 震动，停留按钮下方或横向偏离 `>72.dp` 松手取消，单档分辨率置灰禁用仍显示标签）。

### 模块五：发现、搜索与个人消息中心

* **个人消息中心（优先级严格为：评论 > 点赞 > 私信 > @我，Phase 3B 已落地）：**
  * **数据库与本地已读状态：** `OjoDatabase` 升至 v3（提供 `MIGRATION_2_3`），新增 `MessageReadStateEntity` & `MessageReadStateDao`（主键 `category`：`COMMENT` / `LIKE` / `DM` / `MENTION`，持久化 `lastReadItemId`、`lastReadTimestamp`、`unreadCount`），点进对应分类 Tab 或查看会话即刻落库清角标/红点；退出登录同步清空已读状态防跨账号污染。
  * **接口封装与多态空响应防御（`data/message/MessageModels.kt`、`WeiboMessageParser.kt`、`MessageRepository.kt`）：** 全链路通过 `JsonElement` 先行判定数组与 `data.list` / `data.data` / `data.msgs`，遇到微博 `{"ok":0,"data":false}` / `null` 平滑返回空列表不抛异常；接入 `m.weibo.cn/message/cmt`（收到评论含回复上下文与原博摘要）、`m.weibo.cn/message/attitude`（兼容单条与聚合赞）、`m.weibo.cn/message/msglist`（私信会话列表）、`m.weibo.cn/message/mentionsAt`（兼容 @微博 与 @评论），以及点对点私信 `m.weibo.cn/api/chat/list`（`since_id` 向上翻历史）与 `POST m.weibo.cn/api/chat/send`（`st` 令牌自动刷新重试，兼容 `errno=100006` 重试并严格校验 `ok == 1`）。
  * **运行期按优先级串行轻轮询（`data/message/MessagePollingManager.kt`）：** 单一协程队列严格按 **① 评论 → ② 赞 → ③ 私信 → ④ @我** 顺序串行检测，相邻请求强制 `350~500ms` 随机抖动；冷启动无本地基准时静默写入基准不误报历史未读；绑定 `MainActivity` 认证态生命周期（冷启动 `1000ms` 首检、切回前台且距上次超 `15 秒` 时 `850ms` 补跑、前台停留每 `45~60s` 循环、`ON_STOP` 立即取消、`onDestroy(isFinishing)` 彻底释放，零后台常驻耗电）。
  * **分级提醒与悬浮胶囊：** 评论 / 私信 / @我有新增时驱动底部「消息」Tab 总数字角标与页内子 Tab 数字角标，单轮按 `评论 > 私信 > @我` 仅合并发出**一条**顶部半透明 MD3 悬浮胶囊（`statusBarsPadding()`、3 秒自动收起、支持上滑手势关闭、点击直达对应 Tab 或私信会话）；收到的赞仅亮低调小红点，不计入底部数字角标也不弹窗。
  * **四分类消息页与点对点私信页（`ui/message/MessageScreen.kt`、`ui/message/DirectMessageScreen.kt`）：** 替换主页底部「消息」占位，顶部固定「评论 / 赞 / 私信 / @我」`HorizontalPager` + 连续滑移指示条（默认落点「评论」），全页延续 Read You 宽留白无多余分割线美学与无底托 4 团子波浪指示器；私信页支持自然气泡排版、时间分组、触顶 `since_id` 加载更早历史并锚定阅读位置、`imePadding()` + `navigationBarsPadding()` 输入栏及图片消息预览；已彻底接通 `UserProfileScreen`「私信」按钮直达对话。
* **热搜发现页 & 话题页（极简统一风，Phase 3A 已落地）：**
  * **热搜发现页（`ui/discover/DiscoverScreen.kt`）：** 顶部固定 MD3 圆角搜索栏（点击进入原生搜索页）+ 横向 7 大分榜切换（`热搜总榜 / 文娱 / 科技 / 社会 / 体育 / 生活 / 游戏`，总榜双通道 `weibo.com/ajax/side/hotSearch` ↔ 移动端 `106003type=25&filter_type=realtimehot`，分榜对接 `entertainment`/`hot_band` 与移动端 `filter_type` 回退）+ 纯文字高密度排行（等宽序号 + 词条 + 极淡热度与字标，严格剔除 `is_ad`/`promotion`/`ad_info`/`荐`/`商`/无真实排名置顶推广）+ 无底托 4 团子互斥下拉刷新。
  * **原生多维度搜索页 & `#话题#` 聚合页 & 搜 TA 的微博（`ui/search/SearchScreen.kt`）：** 三态复用统一组件；自由搜索态提供可编辑框（IME + `400ms` 防抖）+ DataStore 最近 20 条去重搜索历史（单删/清空）+ `综合 / 实时 / 找人` 三 Tab（`HorizontalPager` + 连续滑移指示条）+ `全部 / 仅关注 / 仅看图 / 仅看视频` 过滤胶囊（解析后二次校验确保媒体筛选 100% 准确，所有帖子强制经过本地 `BlockRuleEntity` 屏蔽词库与黑名单拦截）；点击热搜或全应用正文 `#话题#` 直达干净聚合态（无导语卡片与主持人栏）；主页右上角放大镜直达「搜 TA 的微博」态（`searchProfile` + 移动端兜底）。
* **关注 / 粉丝关系管理页（`ui/profile/RelationListScreen.kt`，Phase 3A 已落地）：** 顶栏 `← @昵称` + `关注 / 粉丝` 双 Tab（`HorizontalPager` + 连续滑移指示条），对接 `weibo.com/ajax/friendships/friends`（`relate=fans`）及移动端 `231051_-_followers/fans` 容器兜底，准确展示「互相关注 / 已关注 / 关注」状态（取关二次确认防误触），查看自己关注列表时支持通过 `OjoModalBottomSheet` 勾选调整关注分组；用户主页与侧边栏「关注 / 粉丝」数字入口均已全量串联。
* **个人归档与关系管理（三合一「我的互动」分页页）：** 侧边栏按「个人主页 → 我的评论 → 我的点赞 → 我的收藏 → 屏蔽词与降噪」排布，点击评论/点赞/收藏直达统一 `MyInteractionsScreen`（`HorizontalPager` + 连续滑移指示条；空态首次加载/重试与顶部下拉刷新严格互斥，保证任意时刻最多仅出现一处 4 团子波浪指示器），分别提供「我的评论」（对接 `m.weibo.cn/message/myCmt` 主通道 + `weibo.com/ajax/message/myCmt` 备用通道，兼容 `data == false` 空响应 + 删除确认闭环；点击原博摘要卡片直接构造占位 `PostEntity` 压入详情页路由栈打开 `PostDetailScreen`，保持 `MyInteractionsScreen` 挂载态确保返回精准回到原 Tab 与滚动位置）、「我的点赞」（信息流点赞真实落库 Room + 远端三通道探测 + 本地已赞强制置顶合并 + 取消点赞同步）与「我的收藏」（复用 `FeedPostItem` + 取消收藏同步）。

### 模块六：AI 悬浮助手与多媒体预处理

* **双引擎二选一架构与独立设置页（Phase 4A 已落地基础骨架）：**
  * **偏好持久化（`data/ai/AiPreferencesRepository.kt` & `AiProviderConfig.kt`）：** DataStore 持久化 `aiEnabled`（总开关，默认 `true`）、`aiEngineMode`（`SYSTEM_AI` / `CUSTOM_API`，首次启动通过 `SystemAiDispatcherRegistry.resolve(context)` 自动探测，命中可用系统 AI 默认 `SYSTEM_AI`，否则回退 `CUSTOM_API`）、`includeTopComments`（默认 `true`）、自定义节点列表（`apiKey` 经 `KeystoreCrypto.encryptSecret` 独立别名加密落盘）、`routingMode`（默认 `AUTO_FAILOVER`）、`lockedNodeId`、`lastHealthCheckDate`、`hasSeenCustomApiGuide` 与用户可配置快捷指令列表（`quickPrompts`，内置 `📝 总结吃瓜` / `💬 高情商神评` / `🔍 事实核查` / `🌐 翻译成中文`，支持新增/编辑/删除/恢复默认）；脱敏日志 `OjoAppLogger` 自动屏蔽 `Authorization: Bearer ...`、`api_key`/`apiKey`、`sk-` 与 `AIza...` 密钥；与 Phase 3C `BackupRepository` 完整接通 AI 节点、路由偏好与快捷指令备份/恢复（`MERGE` 按 id/baseUrl+model 去重合并，`OVERWRITE` 覆盖，恢复后即时刷新并经 Keystore 加密落盘，严禁导出微博登录 Cookie）。
  * **默认模式 — 系统 AI（小米澎湃 OS 超级小爱优先）：** 仅定义极简 `SystemAiDispatcher` 扩展接口与 `SystemAiDispatcherRegistry`，现阶段唯一注册 `XiaoAiDispatcher`（严禁编写未验证的其他品牌猜测适配）；`XiaoAiIconLoader` 仅渲染 `AdaptiveIconDrawable.foreground` 并按 `alpha > 16` 裁剪透明留白保持原色，失败回退 `OjoDangoAiIcon`。
  * **扩展模式 — 自定义 API（Phase 4B + 4C 已全量落地）：** 独立 `AiHttpClient`（不复用 `WeiboHttpClient`，无内置代理交由 V2RayNG 自动分流，连接 `15s` / 读取 `60s`）与智能 `/chat/completions` Base URL 归一化（兼容 Gemini OpenAI 端点、DeepSeek、智谱 GLM、阿里通义、硅基流动、Kimi 与自定义空白快捷预设）。
* **自动体检与智能路由（仅自定义模式激活，Phase 4B 已落地）：**
  * **三色状态点：** 🟢 畅通（`<2500ms`）/ 🟡 高延迟（`≥2500ms`）/ 🔴 异常熔断 / ⚪ 未检测。
  * **多模态自动探测（`AiHealthChecker.kt`）：** `1×1` 像素 Base64 PNG `max_tokens = 1` 探针自动识别多模态（🖼️）与纯文字（📝，不支持图片时自动回退纯文本探针），支持在设置页节点卡片点按徽章手动覆盖并锁定。
  * **静默复测与路由（`AiRoutingEngine.kt`）：** 首屏关注流加载完成约 `2.7s` 后，仅在 `aiEnabled && CUSTOM_API && 存在启用节点 && lastHealthCheckDate != 今日` 时于 `Dispatchers.IO` 串行复测（间隔 `300ms`，系统 AI 模式绝不发探针）；支持「手动锁定」「故障降级」「负载均衡」三档路由策略，输出有序候选链供 SSE 对话引擎消费与首字节前故障降级。
  * **防呆闭环（`ui/settings/AiSettingsScreen.kt`）：** 首次切至自定义模式且无节点时弹出新手引导（确认按钮带 `3s` 强制倒计时防误关，设置页留 `?` 无倒计时复看）；退出设置页时若启用自定义且全部启用节点均为纯文字模型，弹出含图/视频无法使用 AI 识图确认提醒。
* **全应用 `OjoDangoAiIcon` 双模式全闭环、SSE 流式悬浮窗与划词问 AI（Phase 4A + 4C 已全量落地）：**
  * **统一错误响应解析透传（`AiErrorFormatter.kt`）：** 体检（`AiHealthChecker`）与流式对话（`AiChatEngine` / `AiAssistantBottomSheet`）共用统一 OpenAI 兼容错误解析器，提取 `error.code`、`error.type`、`error.message`（兼容顶层 `code`/`msg`/`message`）；不再将 `HTTP 429` 一刀切翻译为额度不足，而是按限流/并发（`1302`/`1305`/`rate_limit`/`RPM`/`TPM`/`too many requests`/`concurrenc`）与额度/账号受限（`1113`/`insufficient_quota`/`balance`/`billing`/`credit`/`real-name`/`实名`）精准分类并附带原始错误码与精简信息，其余 `429` 及其他非 `2xx` 直接透传 `HTTP <statusCode> <code>: <message>`；UI 展示严格截断至 `72` 字以内（节点卡片错误独立一行展示防挤占节点名称），完整脱敏摘要写入 `OjoAppLogger` 的 `[W/AI]` 日志且严禁泄露 API Key。
  * **SSE 流式对话引擎（`data/ai/AiChatEngine.kt`）：** 复用 `AiHttpClient` 与 `AiRoutingEngine`，将 `AiMediaPreprocessor` 本地预处理图转 `data:image/jpeg;base64,...` 单载荷发送（严禁直传新浪防盗链外链）；Okio `BufferedSource` 逐行解析 `data: {...}` 至 `data: [DONE]`，兼容推理模型 `delta.reasoning_content` 与 `delta.content`；产出首字节前遇超时/非 2xx 自动顺延切换下一个健康节点；支持协程 `Job.cancel()` + OkHttp `Call.cancel()` 即时停止输出。
  * **流式四圆角悬浮窗与神评一键填入（`ui/ai/AiAssistantBottomSheet.kt` & `AiQuickCommentSheet.kt`）：** 对齐 `InAppWebViewScreen` 的底部弹出同心物理四圆角悬浮卡片（全屏 `Dialog` + 半透明暗色遮罩 `48%`，`slideInVertically` / `slideOutVertically` 进出场，避让状态栏/挖孔、手势条与软键盘，四周微边距 `10dp/8dp`，四圆角 `(displayRadius - 10.dp).coerceAtLeast(24.dp)`）；单行紧凑顶栏（左侧节点胶囊支持原地临时切模型重新生成 + 右侧 `×`）；上下文摘要标签（如「已附带视频封面」「已附带 4 张拼图 · 前 5 条热评」）嵌在首条用户消息气泡内随聊天滚动；默认折叠的「已深度思考 ▾」区块；自动识别 `【神评推荐】` 结构化输出并渲染每条神评「复制」与「填入评论」胶囊（详情页直接展开带预填文本的内联评论框，非详情页弹出 `AiQuickCommentSheet` 直连 `PostDetailRepository.createComment` 一键发送）；底部横向快捷指令胶囊 + 自由多轮追问 + 流式停止（■）按钮；未配置节点时点击团子 AI 自动跳转至 `settings/ai_assistant`。
  * **详情页划词「问小爱 / 问 AI」（`ui/components/OjoSelectionToolbar.kt` & `PostDetailScreen.kt`）：** 仅包裹详情页主博正文、转发原博正文与评论/楼中楼正文（严禁在主页信息流 `LazyColumn` 套用 `SelectionContainer`）；同时接管 Compose BOM `2026.11.01` 新版 `LocalTextContextMenuToolbarProvider` 与旧版 `LocalTextToolbar`，100% 屏蔽系统自带 `ActionMode` 浮动菜单，仅以防裁切自适应 `Popup` 展示紧凑双按钮气泡（无白底原色小爱图标「问小爱」/ `OjoDangoAiIcon`「问 AI」| 细竖线 |「复制」，顶部空间不足自动翻转至选区下方）；双剪贴板代理（`LocalClipboard` + `LocalClipboardManager`）拦截选区文本，确保点击「问小爱 / 问 AI」**绝不污染系统剪贴板**；`listState.isScrollInProgress` 与页面销毁时自动清选区防列表回收闪退；划词触发绑定页面级持久 `CoroutineScope`。
* **双模式共用多媒体预处理与文本打包管线（Phase 4A 已落地 `AiMediaPreprocessor.kt` & `AiPostContextBuilder.kt`）：**
  * **2～9 张配图后台拼图：** 复用 Coil 3 `ImageLoader`（`allowHardware(false)`、`allowRgb565(false)`、保留微博 `Referer`），在 `Dispatchers.Default` 上绘制 `Bitmap.Config.ARGB_8888` 网格图（2 张按宽高比 1×2/2×1，3～4 张 2×2，5～9 张 3×3），格子间 `5px` 浅色分隔线与左上角高对比度圆角序号角标（`1`～`9`），长边限 `<= 1536px` 以 JPEG 82% 写入 `cacheDir/ai_share/`（纳入 `OjoCacheManager` 自动清理与待清理临时文件统计）。
  * **传输机制：** 系统 AI 模式下通过 `FileProvider` 定向 `ACTION_SEND (image/*)` + `EXTRA_STREAM` + `EXTRA_TEXT` + `FLAG_GRANT_READ_URI_PERMISSION` 显式启动小爱组件（无图片接收组件时降级纯文字/系统分享面板），跳转瞬间静默将正文与指令写入剪贴板并弹轻提示；纯文字走 `ACTION_SEND (text/plain)` 主通道与 `ACTION_PROCESS_TEXT` 兜底；自定义 API 模式下复用同一预处理文件转 Base64 单载荷发送（严禁直传新浪防盗链外链）。
  * **特殊形态：** 全屏看图器触发时跳过拼图仅处理当前单张；超长图（高宽比 > 3）或全屏单图限长边 `1536px`（JPEG 80%）轻压缩；视频微博严禁上传原视频/外链，统一提取视频封面图 + 标题文案；GIF 提取静态缩略图或首帧静图。
  * **上下文打包（`AiPostContextBuilder`）：** 统一组装预设吃瓜总结与评论生成指令 + 博主昵称 + 微博正文 + 转发原博（若有）+（可选）前 5 条高赞评论，超长转发链约 `2000` 字截断防爆。

### 模块七：独立数据备份与存储清理

* **集中备份与恢复（Phase 3C 已落地）：**
  * **统一信封与可选 AES-256-GCM 加密（`data/backup/BackupModels.kt`、`BackupCrypto.kt`）：** `OjoBackupEnvelope`（`schemaVersion = 1`、`appVersion`、`exportedAt`、`encrypted`、`payload` / `saltBase64` + `ivBase64` + `ciphertextBase64`），载荷统一打包本地屏蔽词库与黑名单（`blockRules`）、关注分组显隐与排序（`groupPreferences`）、主题/缓存档位/更新镜像/搜索历史/AI 路由偏好（`appPreferences`）、自定义 AI 节点列表（`aiNodes`）与快捷指令模板（`aiQuickPrompts`，Phase 4B/4C 已全量接通，`MERGE` 去重合并与 `OVERWRITE` 覆盖，恢复后即时刷新并经 Keystore 加密落盘）；**严格排除微博登录 Cookie、Keystore 会话凭证与 `st` / `XSRF-TOKEN`**；加密采用 `PBKDF2WithHmacSHA256`（100,000 次迭代 + 16 字节随机 Salt）派生 256-bit 密钥 + `AES/GCM/NoPadding`（12 字节随机 IV），解密失败或损坏统一抛出「密码错误或备份文件已损坏」。
  * **本地 SAF 单文件导入/导出 + 手动 WebDAV 同步（`data/backup/WebDavClient.kt`、`BackupRepository.kt`、`ui/settings/BackupRestoreScreen.kt`）：** SAF 通道免存储权限读写 `OJO_backup_yyyyMMdd_HHmm.json`；WebDAV 复用无 Cookie 干净 `OkHttpClient`，服务器地址/账号/应用密码/远端目录（默认 `/OJO/`）使用 Android Keystore 独立别名加密落盘，封装 `testConnection()`（`PROPFIND` + `OPTIONS` 回退 + 中文 `401/403/404/409` 诊断）、`ensureDirectory()`（逐级 `MKCOL` 兼容 `201/405`）、`uploadBackup()`（`PUT /OJO/ojo_backup.json`）与 `downloadBackup()`（`GET`），日志入口新增 `Basic` Authorization 与 `appPassword` 脱敏；恢复前支持「合并恢复（默认）」与「完全覆盖」，绝不触碰本地登录 Cookie 与阅读锚点。
* **Room 与媒体缓存可配置淘汰策略 & 自动巡检引擎（开发者选项，Phase 3C 已闭环）：**
  * **可配置持久化上限（DataStore）：** 自动清理周期支持 **`30 天` / `60 天`（默认）/ `90 天`**；时间线保留条数上限支持 **`5,000 条` / `1 万条`（默认）/ `2 万条`**；媒体磁盘缓存上限（图片与视频缓存池）支持 **`500M`（默认）/ `1G` / `2G`**（通过 `applyDiskCacheLimitSuspend` 安全释放播放器并同步重构 Coil `DiskCache` 与 Media3 `SimpleCache` 上限）。
  * **冷启动延迟 4000ms 静默巡检：** 在 `OjoApplication` 启动后于 `Dispatchers.IO` 延迟执行一次巡检：先收集全部分组 `ReadingAnchorEntity` 锚点及每组前后各 **30 条**缓冲微博白名单（兼容 `>900` 保护 ID 的 SQLite 安全回退），叠加 `liked = 1` / `favorited = 1` 豁免集合后执行双阈值淘汰；同步递归清理 `cacheDir/share/`（长图分享临时图）、`cacheDir/long_share_tmp/` 及 `cacheDir/updates/` 下超 24 小时旧 APK 安装包，将上次清理时间戳与清理数量持久化至 DataStore 并写入 `[I/Cache]` 摘要日志。
  * **Media3 视频缓存键去参（`OjoPlayerPool.kt`）：** `CacheDataSource.Factory` 挂载自定义 `CacheKeyFactory`，自动剥离微博视频 CDN 链接中的动态签名参数（`Expires`、`ssig`、`KID`、`template` 等），仅保留规范化 `host + path` 作为缓存键，避免签名刷新后重复缓存占满磁盘。
  * **详细统计与手动清理：** 开发者选项实时展示总占用/总上限进度条、Room 数据库条数与体积、图片/视频磁盘缓存占用与文件数、待清理临时文件数（已涵盖 `share` / `long_share_tmp` / `updates`）、**上次自动清理时间与淘汰统计**以及本次运行内存/磁盘缓存命中与网络加载计数，提供「清空媒体缓存」与「清空时间线缓存」双按钮。
* **全局崩溃捕获与 500 条滚动运行日志排障（开发者选项）：**
  * **崩溃捕获（`OjoCrashHandler`）：** 在 `OjoApplication.onCreate()` 最早期挂载 `Thread.setDefaultUncaughtExceptionHandler`（链式保留默认处理器），闪退前同步阻塞写入版本、设备、当前路由与完整堆栈至 `filesDir/logs/last_crash.txt`；启动挂载与读取记录时自动校验 `versionCode`，若严格低于当前 `BuildConfig.VERSION_CODE` 则自动删除过期崩溃文件并记录 `[I/CrashHandler] 已自动清理旧版本崩溃记录`（同版本崩溃保持置顶直至手动清空或升级）。
  * **运行日志（`OjoAppLogger`）：** 毫秒级时间戳（`MM-dd HH:mm:ss.SSS`）、线程安全 **500 条**内存环形缓冲（最新置顶展示）、单线程异步滚动落盘至 `filesDir/logs/ojo_current.log` + `ojo_prev.log`（单文件 `1 MB` 自动轮转，总上限约 `2 MB`）并在写入入口统一执行敏感字段正则脱敏（`Cookie`、`SUB`、`SUBP`、`WBPSESS`、`XSRF-TOKEN`、`st`、`Bearer`、`sk-`、`api_key` 等替换为 `***`）；HTTP 非 2xx 及 HTTP 200 下 `ok != 1` / `result == false` 自动附加脱敏后单行前 `300` 字符响应摘要；开发者选项提供屏幕内轻量筛选胶囊（`全部 / 异常(E+W) / 网络(HTTP) / 路由(Route) / 业务`）、**「复制最近 200 条」**（时间正序完整上下文，不受筛选影响）与 **「导出完整日志 (.txt)」**（系统 SAF `CreateDocument` 合并导出 `ojo_prev.log` + `ojo_current.log`）。

---

## 四、 MVP 分期开发路线图（Antigravity CLI + GitHub Actions）

| 阶段                              | 核心交付模块与目标                                                                                                                                                                                                           | 验收里程碑                                                             |
|:--------------------------------- |:---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |:---------------------------------------------------------------------- |
| **Phase 0：工程骨架与 CI 绿勾**   | Gradle 工程初始化、`vx.y.z-raaa` 动态版本号与固定签名密钥、GitHub Actions 云端打包 APK workflow、锁定梦幻紫双色板、基于 `docs/icon_master.png` 裁切的紫调水墨大眼仔 Adaptive Icon、Read You + Piko X 沉浸式空壳（动态物理 R 角、双层视差推拉侧边栏与版本号、Read You 一二级设置菜单、可配置缓存统计、全局崩溃捕获与 200 条环形运行日志排障、统一半透明紫调刚体顶底栏与顶部垂直渐变状态栏遮罩） | 云端 CI 稳定产出可无痛覆盖安装的带版本号 APK，小米真机安装确认桌面图标、梦幻紫深浅视觉、120Hz 顺滑滚动与排障日志/缓存配置闭环 |
| **Phase 1：MVP 核心闭环**         | **模块一**（WebView 双域名登录/Keystore/Room/风控滑块）+ **模块二**（真实关注流/分组/原地锚定刷新/时间断层/长文静默预加载/本地屏蔽）+ 基础看图与内联视频                                                                     | 真机稳定登录、刷关注分组、顺序阅读不跳顶、重登不丢进度                 |
| **Phase 2：完整互动与媒体进阶**   | **模块三**（详情页双排序评论/楼中楼/长按评转赞/生成长图分享/他人主页全量资料）+ **模块四**（WiFi/流量清晰度分流/超长图分块/实况图 MotionPhoto 封装并导出至 `Download/OJO/`/全屏看图单击沉浸/全屏视频四区盲操与长按震动气泡） | 日常刷博、看图存实况图、看视频与评论互动彻底脱离官方 App               |
| **Phase 3：发现消息与数据主权**   | **模块五**（热搜总榜与分榜/原生搜索与话题页/按优先级运行期消息轮询与红点胶囊/收藏赞过管理）+ **模块七**（本地 JSON + WebDAV 备份/60天1万条与双 500MB 缓存清理）                                                              | 补齐吃瓜搜索、消息提醒与换机备份全链路                                 |
| **Phase 4：AI 赋能与 120Hz 抛光** | **模块六**（默认小米小爱图文直达 + 自定义 API 自动体检路由 + 后台网格拼图 + 划词问 AI）+ `SharedTransitionLayout` 一镜到底微调 + Release/R8/Baseline Profiles 打包测试                                                       | 澎湃OS 真机满血 120Hz 流畅运行，AI 吃瓜与神评闭环打通                  |
