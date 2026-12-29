# AGENTS.md — OJO（大眼仔）Android 客户端开发约束与工程总纲

本文件是 `D:\Code\OJO` 项目的永久执行规范。所有在终端中运行的 Coding Agent 在读取或修改代码前，必须严格遵守以下约束。

---

## 一、 工作目录与执行策略（硬性约束）

1. **工作目录与 Git 状态确认**
   - 项目根目录固定为 `D:\Code\OJO`（Windows / PowerShell 环境）。
   - 执行任何修改前，先确认当前位于 `D:\Code\OJO` 并运行 `git status` 确认工作区状态。
2. **单线程顺次执行**
   - 全程单线程顺次执行，**严禁调用任何 Sub Coding Agent（子智能体）或 Browser Use Agent**。
   - 每次修改坚持最小必要范围，先精准定位目标文件，再动手改动；不要擅自大面积重构与当前任务无关的模块。
3. **受控联网与参考仓库规则**
   - **允许联网，但仅限“定向只读参考”：**
     - 允许查阅 Android / Jetpack Compose / Material 3 / Room / Coil / Media3 / Telephoto 等官方文档及依赖版本。
     - 允许查阅以下指定开源参考仓库的源码与接口字段（优先使用 `gh api` / `raw.githubusercontent.com` 精准拉取目标文件，禁止漫无目的广撒网搜索）：
       - `q2473745877-del/OpenWeibo`（时间序关注流、写操作令牌 `st`、双排序评论、私信、MediaStore 保存、`postChanges` 事件流）
       - `Costben/COBO`（Compose 状态管理、续看快照、互相关注识别、`Media3 + MotionPhoto` 实况图重封装）
       - `bidabrain/weiboX`（全局风控验证码挂起/唤醒协调器 `CaptchaManager`、`WebDavService` 备份）
       - `DIYgod/RSSHub`（`lib/routes/weibo/` 关注流、搜索、图床/视频解析）
       - `Praeviso/crawl4weibo`（视频多清晰度档位字段解析）
       - `dataabc/weibo-crawler`（用户资料与评论字段映射）
   - **仅借鉴底层接口字段、防爬参数、数据结构与成熟封装机制，严禁照搬上述仓库的 UI 布局。**

---

## 二、 编译、提交与 GitHub Actions 云端验证闭环（硬性约束）

1. **严禁本地编译与搜索 JDK**
   - 本机**无 JDK / Android SDK 编译环境**。
   - **严禁**运行 `./gradlew`、`.\gradlew.bat`、`gradle`、`javac`、`java` 等任何本地编译/测试命令。
   - **严禁**在磁盘、环境变量或注册表中搜索 JDK / Java / Android SDK。
   - 所有编译、Kotlin 语法检查、R8 Full Mode 压缩混淆、资源缩减与正式 APK 打包统一交由推送后的 **GitHub Actions**（`./gradlew assembleRelease`）云端验证，同步产出 `OJO-release-apk` 与 `OJO-release-mapping`（`mapping.txt`）。
   - **独立正式签名红线：** `release` 构建严格通过 GitHub Secrets（`OJO_KEYSTORE_BASE64`、`OJO_KEYSTORE_PASSWORD`、`OJO_KEY_ALIAS`、`OJO_KEY_PASSWORD`）在 `$RUNNER_TEMP` 临时解码注入并在 `if: always()` 步骤销毁；CI 环境下缺失任意签名环境变量或密钥文件时直接抛出 `GradleException` 中止构建，**严禁静默降级为 Debug 签名**。`version.properties` 维护 `MAJOR` / `PHASE` / `PHASE_RUN_OFFSET`（支持 `z == 0` 起始的 `v1.0.0-rXXX` 正式版序列，`versionCode` 绑定 `GITHUB_RUN_NUMBER` 单调递增）。
2. **静态核对与 Git 提交**
   - 代码修改完成后，先做人工/静态核对（import、包名、资源引用、Gradle 依赖坐标、Compose 签名），并运行 `git diff --check` 确认无空白符或格式错误。
   - **更新日志源（硬性要求）：** 每一轮任务在 `git commit` 前，**必须**同步用面向用户的简明中文覆写根目录 `RELEASE_NOTES.md`（仅保留当次发版要点，按需使用 `### ✨ 新增`、`### ⚡ 优化`、`### 🐛 修复` 分组，每条 1 句简明中文，严禁出现英文 commit 前缀、文件名或哈希值）。GitHub Actions 发布 Release 时自动优先读取该文件。
   - 随后执行 `git add .`、`git commit -m "<type>(<scope>): <concise summary>"`（遵循 Conventional Commits，如 `build(init): ...` / `feat(feed): ...` / `fix(ci): ...`）以及 `git push origin main`。
3. **非阻塞云端 CI 轮询与自动自愈**
   - 推送后，**严禁运行会阻塞超时的 `gh run watch`**。
   - 仅使用非阻塞轮询检查最新构建状态：
     1. `gh run list -L 1 --json databaseId,status,conclusion,headSha`
     2. `gh run view <run_id> --json status,conclusion`
     3. 若尚未完成，在 PowerShell 中等待 `Start-Sleep -Seconds 60` 后再查。
   - **失败自愈（最多自动重试 3 轮）：**
     - 若 `conclusion` 不为 `success`，运行 `gh run view <run_id> --log-failed` 拉取报错日志。
     - 定位并修复问题后重新 `git diff --check` → `commit` → `push` → 轮询。
     - 连续自动修复 **3 轮**仍未绿勾时立即停止，向用户汇报完整报错上下文与卡点，严禁死循环刷提交。
4. **任务收尾输出报告（强制要求）**
   - 每次云端 CI 验证通过（或连续 3 轮自愈失败停止）后，必须在终端输出一份结构化中文执行报告，固定包含以下 4 项：
     1. **改动文件与核心逻辑摘要**（明确列出修改/新增的文件及对应职责）；
     2. **Git 提交与 CI 详情**（Commit SHA、GitHub Actions `run_id`、总耗时与重试次数、Artifact 名称）；
     3. **已知边界或遗留项**（如有未在本轮处理的关联点需明确标注）；
     4. **真机验收检查点**（列出下载 APK 安装后需在小米澎湃OS 真机验证的具体交互项）。

---

## 三、 OJO 项目核心架构与设计红线（不可偏离）

1. **品牌、包名与存储路径**
   - 显示名：中文 **大眼仔** / 英文 **OJO**；Android 包名：`com.ojo.app`。
   - 媒体导出目录：系统公共下载目录 `Download/OJO/Images`（图片、长图分享、实况动态照片）与 `Download/OJO/Videos`（MP4 视频），Android 10+ 统一通过 `MediaStore.Downloads`（`Environment.DIRECTORY_DOWNLOADS`）写入。
2. **技术栈与成熟方案优先原则**
   - 核心技术栈：Kotlin + Jetpack Compose + Material 3 + Room + DataStore + OkHttp + kotlinx.serialization + Coil（含 `coil-gif`）+ Media3 ExoPlayer + Jsoup + 成熟分块看图库（如 `telephoto`）。
   - **凡涉及底层难点（接口解析、超长图分块、实况图 MotionPhoto 封装、WebDAV、验证码拦截），优先引入成熟库或复用参考仓库验证过的实现，禁止闭门造车。**
3. **视觉、图标与主题锁定**
   - **全局禁用 `Dynamic Color`**，不随系统壁纸变色；仅提供「浅色 / 深色 / 随系统」三档切换。
   - **紫调双色板：** 浅色为 N3 淡紫层次（画布 `#F9F6FC`，强调 `#6750A4`，正文 `#1D1A22`）；深色为暗紫底 + 亮梦幻紫（画布 `#15111C`，杜绝纯黑纯灰，强调 `#D4B8FF`，正文 `#ECE6F5`）。仅全屏看图器与全屏视频画布使用纯黑 `#000000`。
   - **固定桌面图标（Adaptive Icon，母版见 `docs/icon_master.png`）：**
     - 背景层为极浅薰衣草白纯色底板（`#F7F2FA`）；前景图形为原创「水墨晕染紫调团子 + 四角星芒」（对齐 `OjoDangoAiIcon` 造型，圆润饱满团子穹顶 + 水平居中对称圆角短竖线眼睛完全透明镂空透出底板 + 右上角内凹四角星芒，严格落在 `66%` 安全区内接圆内），主体与星芒填充深浅交织的梦幻紫宣纸水墨晕染纹理（`#7E60C4` → `#6750A4` → `#4A3185`）。
     - **严禁配置** Android 13+ `<monochrome>` 桌面壁纸取色图层，浅色与深色模式共用同一套图标。
   - **排版与动效：** Read You 无边框大留白排版 + Piko X 滑动隐藏上下栏；全应用动效统一收口至 `OjoMotion.kt`（直觉双曲线 `EnterEasing` / `ExitEasing`、三档重量级：重型整页 `320/270ms` 与一镜到底 `340/280ms`、中型浮层抽屉/全屏媒体 `290/240ms` 与手势松手归位硬保底 `>= 220ms`、轻型栏位菜单胶囊 `190/170ms`，严禁各页面散落过短时长或跳过退场动画）；信息流高速滚动时**严禁**添加卡片入场动画，保证澎湃OS 120Hz 满帧（耗时去重/排序放 `Dispatchers.Default`）。
4. **核心业务边界**
   - **零匿名浏览：** 启动有有效 Keystore Cookie 直接进主页，无会话/过期直跳内置 WebView 登录页（自动收割 `m.weibo.cn` + `weibo.com` 双域名 Cookie 与令牌 `st`，保留右上角手动粘贴兜底）。
   - **数据与会话解耦：** 微博与阅读锚点存本地 Room，Cookie 过期重登不丢失阅读位置；下拉刷新采用“原地锚定”不跳顶 + 断层加载（Gap Loading）。
   - **功能边界预留：** 当前不做原生发微博/编辑/删除 UI，但底层保留双域名 Cookie、`st` 令牌及全局变更事件流（`postChanges`），确保未来可直接以独立 `compose` 模块接入。
   - **隐私红线：** 备份导出（本地 SAF JSON / 手动 WebDAV）包含 AI 节点与屏蔽词，但**严禁导出微博登录 Cookie**；绝不把真实 Cookie、API Key 或签名密钥硬编码或提交进 Git 仓库。

---

> 参考仓库动态清单与巡检边界见 [`docs/UPSTREAMS.md`](docs/UPSTREAMS.md)（仅限只读参考，严禁添加为 `git remote`）。
