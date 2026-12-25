# inkcal 原生 Android 客户端实现文档

> 读者：接手实现的 agent。目标：不翻 Vue 源码也能做出功能对等的原生 App。
> 事实来源：`web/server.py`、`src/db.py`、`web/ui/src/**`（截至 2026-09-30）。文档与代码冲突时以代码为准，并回来改本文。
> 项目规则见根目录 `AGENTS.md`，尤其 §1「绝对边界」，实现客户端时同样适用。
>
> **实现进度（0.34，2026-12-25）**：**修 0.33 真机实测的 3 个交互问题并发布 `v0.34`**。① **IME `adjustResize` 修复**：将 `AndroidManifest.xml` 里错写在 `<application>` 上（被系统静默忽略）的 `android:windowSoftInputMode="adjustResize"` 移至 `<activity android:name=".MainActivity">`，彻底解决 Calo 弹键盘时顶栏被顶进状态栏且输入框与键盘之间留出整块黑洞的问题；同步调整 `SettingsScreen` 的 `.imePadding()` 顺序，并在 Calo 弹键盘时若停在底部附近自动滚出最新消息。② **详情页点击全屏看图**：4:3 预览图不再直接双指缩放，改为单击打开纯黑底全屏看图器（支持双指缩放 1x–5x、边界钳制拖拽、双击 1x↔2.5x、多图左右翻页并与详情页同步，未放大单击或返回关闭），关闭时详情页仍零返回拦截。③ **选择照片页拆为独立 `PhotoPickerActivity` 并配模态滑入/滑出动画**：按 M3 全屏模态语义（`✕` 关闭）配 `res/anim/modal_{enter,exit,stay}.xml` 自下而上滑入 / 向下滑出动画（API 34+ 用 `overrideActivityTransition`，API 26–33 用 `ActivityOptions` + `overridePendingTransition`），取代旧版关闭零动画的 Compose `Dialog`；提交/上传/改期统一跑在 `AppContainer.appScope` 并经 `dataSignal.bump()` 刷新首页。
>
> **实现进度（0.33，2026-12-25）**：**集中修复 26 项交互与布局问题并发布 `v0.33`（待真机验收）**。① 登录与壳层：登录 401/429 留在登录表单并内联报错（`LoginResult` + `loginError`）；锁定深色主题与暗色系统栏；统一语义色与圆角令牌（`theme/Color.kt` / `InkcalShapes`）；`MainScaffold` 改用 `AnimatedContent`（M3 fade through）+ `rememberSaveableStateHolder` 保留 Tab 状态、支持重点击回顶、补全 Filled/Outlined 双态图标（Calo 内联聊天气泡矢量），IME 弹出时隐藏底栏并 `consumeWindowInsets` 防双垫；`SetupScreen` 补 `ImeAction` 与密码显隐；新增 `AppContainer.serverChangeSignal` 在切服务器时重置全部页面内存状态。② 记录/周/月/餐卡：统一 16dp 水平边距；`DateSeparator` 改两行紧凑排版防折行；`ArrowHeader` 严格居中；周视图改 `PullToRefreshBox` + `LazyColumn` 吸顶，柱图补图例/参考线/选中高亮/固定高度信息栏防跳动并去重空态；月视图补加载条与重试、未来日期置灰禁点、今天改底色+圆点防双圈；`jumpTo` 显示跳转进度、`today` 随前台刷新；长按菜单改触觉反馈 + `ModalBottomSheet` 并补顶部非阻塞进度条与防吞点击；餐卡低置信度高亮、`×N` 内嵌缩略图。③ 详情页：固定 `TopAppBar`、大图 `clipToBounds` + 缩放边界 + 双击缩放、单图间距与缩略图联动居中、并排操作按钮与危险色删除态、去重 loading、低置信度高亮；**按用户确认不显示 `decision.reasoning`**。④ Calo：多张删除确认卡按 `(messageId, assetId)` 独立状态并精确传参、删除成功 Snackbar 提示；历史会话抽屉改 `LazyColumn` 可滚动并打开刷新；草稿托管进 VM；思考气泡动画、居中加载、`EmptyState` 可滚动、气泡限宽 85% + 可长按复制、Markdown 保留有序列表编号（共 18 类 110 例单测）、引用竖线撑满、代码块横滑、步骤整行可点、统计卡 P/C/F 统一配色。⑤ 选择照片与设置页：**按用户确认直接删除副标题「灰掉的是已判定为非食物的照片」**；重开自动刷新、分析中禁关与进度文案、局部立即标记 `processed`、底栏加 `navigationBarsPadding` 与「清除」按钮、`SnackbarHost` 归位、日期 `stickyHeader` 与 `toggleable` 无障碍语义；设置页字段独立 `isError`/`supportingText`、`.imePadding()` 与复用全局 `SnackbarHost`、出生日期整行可点、性别按钮去多余对钩、退出登录二次确认、加载条移顶并补失败重试。
>
> **实现进度（0.32，2026-12-05）**：**换用正式应用图标（可颂墨拓，纸底 `#F4EFE6` / 墨色 `#3A2A1F`）**，无行为变更。Android 侧为自适应图标：带拓印纹理的透明前景 `ic_launcher_foreground` + 安卓 13 主题图标用的填实剪影 `ic_launcher_monochrome` + `values/ic_launcher_background` 纸底纯色，可颂外接圆按安卓标准圆（108dp 画布 / 72dp 可见区 / 52dp 直径）居中；模板遗留的 `drawable/ic_launcher_{foreground,background}.xml` 已删除（别再引回，会覆盖成绿色机器人）。网页端新增 `web/ui/public/` 的 favicon / apple-touch-icon / 192·512 图标 / `site.webmanifest`，由 Vite 构建复制进 `web/static/`。详见 §2。
>
> **实现进度（0.31，2026-11-25）**：**修复冷启动自动刷新极慢与启动偶发 `HTTP 404` 退回填地址页两个线上问题**。① 冷启动固定只拉最近 7 天（~15 KB，不再被历史上翻过 73–365 天留下的 `earliestLoaded` 拖成 147 KB / 5 秒慢请求），落盘缓存同步裁剪到最近 7 天窗口；`/api/dates` 改为并行拉取不阻塞首屏渲染；冷启动刷新显示顶部转圈指示并防 `loadMore` 抢占 `seq`；置顶锚点升级为「日期 + 首条 assetId」覆盖同日新餐。② 新增 `ProxyRetryInterceptor`（仅对幂等 `GET` 请求，命中 `frps` 半开死连接池吐出的 HTML 404 或 `502/503/504` 时短退避自动重试最多 6 次）与 `probe()` 瞬时 `IOException` 重试；`SetupScreen` 在已保存服务器地址但瞬时连不上时改显简洁的「暂时无法连接服务器 + 重试」，不再误把人踢回首次启动填地址表单。新增 `domain/StartupPolicy.kt` + 6 个单测（共 18 类 109 例）。
>
> **实现进度（0.30，2026-11-23）**：**详情页拆为独立 `MealDetailActivity`，由 Android 系统原生接管跨 Activity 预测性返回**。0.28～0.29 在单 Activity 内用 Compose 手写两阶段动画仍存在淡出僵硬与圆角无法匹配各机型物理屏幕的问题；现彻底删除手写覆盖层状态机（`AospBackOverlay.kt` / `PredictiveBackMath.kt`），将详情页升级为独立 `MealDetailActivity`（不注册任何 `BackHandler` / `PredictiveBackHandler`），由系统 WindowManager Shell 原生渲染跨 Activity 预测性返回——自动匹配真机物理屏幕圆角、系统/ROM 原生惯性曲线、底页视差与暗化遮罩。记录页与 Calo 聊天页统一通过 `MealDetailActivity.newIntent()` 打开；写操作跑在 `AppContainer.appScope` 上保证离开页面不取消请求（§3.3），并通过 `dataSignal.bump()` 与 `globalMessages` 联动首页刷新与 Snackbar 提示；窗口主题 `Theme.Inkcal` 改为深色基类 `android:Theme.Material.NoActionBar` 防止切换闪白。新增 `domain/DetailRefresh.kt` + 3 个单测（共 17 类 103 例）。见 §8.4 / §16.1 / §16.4。
>
> **实现进度（0.29，2026-11-23）**：**修复 0.28 预测性返回松手瞬间消失的曲线 bug**。0.28 用 `CubicBezierEasing(0, 0, 0, 1)` 驱动 `commitProgress` 又把缓动后的值直接除以 `0.45` 算前景 alpha，该曲线在 `t=0` 处斜率无穷大、前 32ms（仅 2 帧）就冲过 0.48 导致前景 alpha 瞬间归零。现改为 `LinearEasing` 驱动线性时间进度，在 `PredictiveBackMath` 内部分离「位移/缩放的 `easeOutCubic` 缓动（滑出 96dp）」与「前景透明度的独立线性淡出窗口（12%–72% 线性时间，约 38ms→230ms）」，并补上防 2 帧闪没单测。
>
> **实现进度（0.28，2026-11-23）**：**按 AOSP `CrossActivityBackAnimation` 两阶段模型重构详情页预测性返回**。详情覆盖层提升至 `MainScaffold` 顶层（`ui/app/AospBackOverlay.kt`，压过底部 `NavigationBar` 并延伸至状态栏/导航栏下方），统一承接记录页与 Calo 聊天页两个入口（移除 `Dialog` 兜底）；纯几何计算抽离到 `domain/PredictiveBackMath.kt`（补 6 个 JVM 单测，共 17 类 106 例）。① 跟手期前景保持完全不透明、缩放 1.00→0.90、对侧留 8dp 边距、带阻尼跟随 `touchY`、动态 28dp 圆角、底页带暗化遮罩与视差露出；② 松手提交期从当前形变快照无缝接力，沿同一 `swipeEdge` 方向继续滑出 48dp 并快速淡出，动画彻底结束后才卸载（修掉 0.24 在 `AnimatedVisibility` 内写 `detailRecord?.let` 导致的松手闪没）；③ 取消弹回与提交动画改跑在外部 `CoroutineScope` 上（修掉 `ComposePredictiveBackHandler.onBackCancelled()` 取消 `activeJob` 导致的弹回失效）；④ 全部变换在 `graphicsLayer {}` 内部零重组读取。见 §8.4 / §16.1 / §16.4。
>
> **实现进度（0.26，2026-11-05）**：**相册改为显示该日全部照片**。原先 `/api/album-photos` 把已入库和被 SigLIP2 判非食物的都过滤掉，用户看到的是残缺相册——分不清「这天只拍了三张」和「另外几张被系统吃掉了」。现在服务端返回全量并带 `processed` 字段，客户端给已入库的盖灰色遮罩 + 「已入库」（不可选），其余照片一律正常可选；`classified_non_food` 仍在数据里返回但**不在 UI 呈现**（0.25 加过的「非食物」角标已删除）。理由写在 §8.5(a)。
>
> **实现进度（0.25，2026-11-04）**：**修选择照片页把非食物照片置灰**。SigLIP2 误杀了真餐（当晚麦当劳套餐照只打 0.286，判定线 0.35），而 App 把 `classified_non_food` 的照片灰到 0.35 alpha、`toggle()` 里直接 `return`，等于关掉了系统里**唯一**允许绕过本地过滤的补救通道——用户主动从相册选图。现改为照常可选，只在左上角加「非食物」角标；日期头由「N 张可选 / 均不可选」改为「N 张」。真实非食物仍由 Luna/Gemini 二次判定返回 `not_food`。完整理由写在 §8.5(a)，别再改回去。其余与 0.24 相同。
>
> **实现进度（0.24，2026-10-22）**：**详情页的预测性返回重做**。0.18～0.23 六个版本走的是「把详情塞进 Nav3 栈里、靠 `predictivePopTransitionSpec` 手写跟手动画」的路子，反复调不好，**已整条回滚**（那六个 tag 保留在远端，代码基线回到 0.17）。现在改成：详情在 `RecordsTab` 内做**同窗口全屏覆盖层**（`AnimatedVisibility` 推进/退场），跟手动画由页面自己的 `PredictiveBackHandler` + `graphicsLayer` 完成，数值照抄 Telegram Android（缩放 1.00→0.90、位移 ≤56dp 且方向跟随手势边缘、跟手时加 28dp 圆角）；松手确认走 `onClose()`，松手取消用 `Animatable.animateTo(spring)` 弹回。因为不再是独立 `Dialog` 窗口，Snackbar 也不再被挡，0.15 那套「详情期间改走系统 Toast」的临时方案随之删除（§8.4 / §16.1 / §16.4）。**版本号从 0.23 直接跳到 0.24**：`versionCode` 必须大于已发布的 24，Obtainium 才会认作更新。其余与 0.17 相同。
>
> **实现进度（0.17，2026-10-16）**：**M3 规范对齐工程开工**（审计结论、阶段划分与待办见 §16）。本批落地两项图标修正：详情页「单张移除」的第一步由文字 `✕` 改为图标按钮（内容描述「删除这张照片」——文字符号没有无障碍语义，字重与基线也跟图标不是一套），设置页出生日期的 `trailingIcon` 由文字按钮「选择」改为日历图标按钮（M3 规定该槽位放图标）。**一级 Tab 切换的转场同时由横向滑动改为 M3 规定的 Top level 过渡（fade through）**——横向平移是 Lateral 的语汇，点底部导航项必须用 Top level（§16.1 第 1 项）。同时**撤回两项审计初期提出的建议**并把结论写进对应小节：设置页是表单不是列表，不改 `ListItem`（§8.7）；选择照片页「返回键先退出选择态」不采用（该页点击即选中、没有独立浏览态，M3 的选择模式规则不适用，§8.5）。无障碍语义与选中态双通道表达记为待办，留最后统一做（§16）。其余与 0.16 相同。
>
> **实现进度（0.16，2026-10-15）**：修「自动刷新后新卡片不在列表顶部」。记录页与选择照片页是**同一个根因**：LazyColumn 在 item 集合变化时会按 key 把「原来第一个可见项」钉在视口顶部，于是插到它前面的新内容被顶到视口**上方**——记录页那个锚点是旧的日期头（冷启动先画缓存、网络数据整体替换时新记录插到了前面），选择页那个锚点是页脚（首屏加载时列表里只有页脚，7 天的照片全插在它前面，打开就直接停在列表最底部）。修法：记录页在用户仍贴着顶部时把视口钉回顶部、已翻到别处则一律不动；选择页在首屏数据到达时钉回顶部。见 §8.1 / §8.5 / §14 第 29 行。其余与 0.15 相同。
>
> **实现进度（0.15，2026-10-04）**：修详情页重分析的反馈缺失——提交成功后不关表单、不清空 notes，且 Snackbar 被全屏 Dialog 挡住看不见（现改为详情打开期间用系统 Toast）。其余与 0.14 相同。
>
> **实现进度（0.14，2026-10-04）**：修正 0.13 的 Tab 转场方向 bug——方向原先想从 Nav3 的 `contentKey` 推，实际拿不到路由对象，退化成"怎么切都朝同一边滑"；现改为在 Tab 点击处比较下标（§8 转场约定）。其余与 0.13 相同。
>
> **实现进度（0.13，2026-10-04）**：一批交互体验优化落地——一级 Tab 切换由渐入渐出改为方向性滑动转场；餐卡长按弹出菜单（查看详情 / 重新分析… / 删除整餐…，后两者带确认表单）；周/月视图改为 HorizontalPager，左右滑动切周/月（箭头与「今天」变成 pager 遥控器，滑不进未来）；P/C/F 三值按网页端配色上色（餐卡、日期分隔线、详情页三处）；**日视图删掉 TopAppBar**（它与吸顶分隔线的内容恒等，见 §8.1）。配套改动：`RangeViewModel` 从单一区间状态改为**按区间分槽缓存**（相邻两页同屏时各显示各的数据），详见 §8.2 注记与 §14 第 26–27 行。
>
> **实现进度（0.12，2026-10-03）**：**首期功能全部完成**——三 Tab、日/周/月三视图、餐卡详情、设置页（体征/Calo 窗口/服务器/关于）、选择照片、Calo 聊天，含 §8.6 的 data-version 轮询；首期清单里只剩首期外的 §8.8。逐项状态见 §14 的「进度」列，实施顺序的完成情况见 §15；每个行为小节开头也标了状态。
>
> **0.12 是首期收尾版**：补上 §8.6 轮询，修掉两处自查发现的 bug（聊天乐观消息 id 撞 key 崩溃、周/月视图写后不刷新），并做了一批小修（设置页拆「服务器/关于」分组、BMR 失败可重试、相册上限提示与结果分类、Markdown 链接可点、图标去废弃告警）。明细见 §14 的第 23–25 行。
>
> **0.11 只有修复**：记录页与 Calo 页内嵌 TopAppBar 的 `windowInsets` 与 Scaffold 重复垫了状态栏，标题与列表之间出现一段空白；现显式清零（约定见 §8，本版本无功能变化）。
>
> **0.6 只有非功能性改动**：`network_security_config` 去掉真实地址白名单（见 §3.1），仓库转为 public 并清理了内网地址痕迹。功能与 0.5 相同。
>
> **维护约定**：每完成一次客户端改动，必须在**同一工作单元内**更新本文——至少同步 §14 的「进度」列、§15 的勾选，以及上面这行进度摘要；接口、行为或约定有变化时改对应章节。不要留给下一位接手的人。这条与 `AGENTS.md` §9 同源，不是可选项。

## 0. 范围与原则

1. 纯客户端。只调用现有 Flask API，不改后端（§13 的可选项必须先征得用户同意）。
2. 原生：Kotlin + Jetpack Compose + Material 3，不用 WebView，不套壳。
3. 能用系统或 Material 控件就不手搓。只有周柱状图需要少量自绘（§8.2），其余都有现成控件。
4. 功能对等：当前 Vue 版所有功能都要有（§14 对照清单）。外观不要求一致，按 Material 3 习惯来。
5. App 只认 inkcal 的 HTTP API，不接 SigLIP2、Luna、Gemini、Immich 等上游，它们都在 NUC 上。
6. 不在客户端复刻业务规则。热量汇总、分组、BMR 都由服务端给，客户端只做缺口公式（§7）。

## 1. 技术选型

| 项 | 选择 | 理由 |
|---|---|---|
| 语言/UI | Kotlin 2.x + Jetpack Compose + Material 3 | 原生控件最全 |
| minSdk | 26 | 够用 |
| 网络 | OkHttp + Retrofit + kotlinx.serialization | cookie 与超时控制成熟 |
| 图片 | Coil 3（compose） | 磁盘缓存，可共用 OkHttpClient 带 cookie |
| 导航 | Navigation Compose | 三个顶级目的地 |
| 状态 | ViewModel + StateFlow | 官方推荐 |
| 本地存储 | DataStore | 服务器地址、会话 ID、cookie；不要 Room |
| Markdown | Markwon（AndroidView 包 TextView） | Compose 暂无官方 Markdown |
| 相册选择 | PickVisualMedia / PickMultipleVisualMedia | 系统 Photo Picker，免权限 |

不要引入：Room、Firebase、第二个 HTTP 库、任何图表库、exifinterface（本地上传的日期判定在服务端做，见 §8.5(b)）。

## 2. 构建环境（NUC 实测，2026-09-30）

- 已有：java/javac 21、adb、/dev/kvm；4 核、7 GB 内存、378 GB 空闲磁盘。
- 没有：Android SDK、Gradle、sdkmanager、模拟器；ANDROID_HOME 为空。
- 第一步装 cmdline-tools、platform-tools、一个 platforms;android-3x、build-tools；Gradle 用项目自带 wrapper。全局安装前必须先问用户（AGENTS 规则）。
- 7 GB 内存偏紧：设 `org.gradle.jvmargs=-Xmx2g`，验证以真机 `adb install` 为主，模拟器为辅。
- agent 无法点真机。每个里程碑交付可安装的 debug APK，由用户试用；同时用 JVM 单元测试覆盖纯逻辑（§12）。
- 目录：新建 `android/`，与 `web/` 平级，不动 `web/ui`、`web/static`。`.gitignore` 加 `android/.gradle`、`android/**/build`、`local.properties`、`*.jks`。

**应用图标（2026-12-05 起，可颂墨拓）**：自适应图标由 `res/mipmap-*/ic_launcher_foreground.webp`（拓印纹理、透明底）、`res/mipmap-*/ic_launcher_monochrome.webp`（安卓 13 主题图标的填实剪影）和 `res/values/ic_launcher_background.xml` 的纸底 `#F4EFE6` 组成，可颂外接圆按安卓标准圆（108dp 画布 / 72dp 可见区 / 52dp 直径）居中；旧密度位图 `ic_launcher` / `ic_launcher_round` 同包保留（minSdk 26 实际走自适应图标）。模板遗留的 `res/drawable/ic_launcher_{foreground,background}.xml` 已删除，**不要从 Android Studio 模板重新引回**（会覆盖成绿色机器人）。`android/play-store/ic_launcher-playstore-512.png` 为上架商店用图；iOS 与 Icon Composer 分层文件本项目未纳入（无 iOS 客户端）。

## 3. 服务器连接与认证

### 3.1 服务器地址
首次启动让用户输入 Base URL（如 https://inkcal.example.com，内网也可以填 `IP:端口`），存 DataStore，设置页可改。外网走 FRP + 反向代理（建议上 HTTPS）。

**地址规范化（`domain/ServerUrl`，已实现）**：用户只填 `192.168.5.158:5800` 这类裸地址时自动补 `http://`；结尾统一补 `/`（Retrofit 要求 baseUrl 以 `/` 结束）；首尾空白去掉；空串或解析不出的返回 null（UI 提示「请填写服务器地址」）。规范化后的值才落 DataStore，**换服务器时会同时清掉 cookie 与记录缓存**，避免把上一台的会话/数据带过去。

**明文 HTTP 策略（2026-10-02 变更）**：早期做法是在 `network_security_config.xml` 里逐个列出放行的私网地址，但那是把真实内网地址写进仓库和 APK（而 APK 是公开下载的），而且该配置不支持网段、每换地址就得改代码重新发版。现在改成 `cleartextTrafficPermitted="true"`，不再放白名单——App 只连用户自己填的地址，白名单的实际防护收益有限。**服务器上了 HTTPS 后应把它改回 `false` 收紧**。

### 3.2 登录（Flask session cookie）
- 服务端认证是可选的：未设 INKCAL_USER/INKCAL_PASS 时无需登录。
- 未登录访问 `/api/*` 返回 HTTP 401，体为 error=unauthorized（只有页面路由才 302 到 /login，App 不用页面路由）。
- 登录：`POST /api/login`，JSON 体含 `user` 与 `password` 两个字段（注意是 password，不是 pass）。成功 200 且 Set-Cookie 会话 cookie（HttpOnly、SameSite=Lax、30 天）；401 bad credentials；429 too many attempts（每 IP 300 秒内 5 次失败）。
- 登出：`POST /api/logout`。
- 用 OkHttp CookieJar 持久化到 DataStore。任何请求收到 401：清 cookie、弹登录页，登录成功后回原页面重试。
- 启动时不预先探测是否需要登录，直接请求 `/api/data-version`：200 即免登录或已登录，401 进登录页。
- 账号密码只在登录时使用，不明文落盘；如要自动重登，用 EncryptedSharedPreferences，先问用户。

### 3.3 超时（慢操作很多）
| 场景 | 读超时 |
|---|---|
| 普通 GET/PUT/DELETE | 20 s |
| 图片（/api/image、/api/local-image） | 20 s，失败后重试一次 |
| POST /api/reanalyze | 120 s |
| POST /api/chat/send | 300 s（同步跑 agent loop，非流式） |
| POST /api/analyze-album-photo、POST /api/manual-upload | 300 s |

这些请求期间 UI 显示进度并禁用重复提交。用户离开页面时不要取消请求（服务端已在执行，取消只会丢结果），用 application 级 scope 发起。

**实现注记（0.9）**：按接口分超时由 `AppRepository.kt` 里的 `TimeoutInterceptor` 做，映射函数是 `readTimeoutSecondsFor(path)`（按后缀匹配，所以 Base URL 带子路径也认）。两点值得记：
- 单张 `manual-upload` 用 300 s，但 `analyze-album-photo` 用 **600 s**——一次最多带 10 张、整批过一次 Luna harness，AGENTS.md 记录过一轮可跑 ~11 分钟，300 s 不够。
- 之前这里漏做了分超时（全用 20 s），症状是**服务端已经写完记录、客户端先报失败**：用户看到"重新分析失败"，回去一刷新记录其实是新的。`TimeoutTest` 现在钉住了这张表。

## 4. 时间与日期（必须照做，AGENTS §1 铁律）

- 一条记录属于哪天 = `photo_time` 字符串前 10 位（YYYY-MM-DD，照片拍摄地当地日历日）。严禁把 photo_time 解析成 UTC 或系统时区的 Instant 再取日期，会造成凌晨照片日期倒退一天。
- photo_time 形如 `2026-09-30T12:34:56+08:00`。显示时分取下标 [11,16) 子串；详情的「时间+时区」：把 T 换成空格取前 16 位，再拼末尾 ±HH:MM（有则拼）。一律用字符串切片，不走 java.time 转换。
- 「今天」= 东八区当前日期：`LocalDate.now(ZoneId.of("Asia/Hong_Kong"))`，不是手机本地时区（与网页 hktNow 一致）。
- 周一为一周起点。周视图不能前进到未来周，月视图不能前进到未来月。
- 文案：星期 周日/一/二/三/四/五/六；短日期 8月27日；详情 2026年08月27日。

## 5. 数据模型（JSON 契约）

数值字段可能是整数或小数，统一用 Double。DTO 必须 ignoreUnknownKeys=true，缺失字段给默认值。

### 5.1 Record（已分组的一餐，只含主记录）
- id: Int；asset_id: String（幂等键，手动记录形如 manual-2026…）
- source_type: immich / photoprism / manual；可能缺失，缺失时 asset_id 以 manual- 开头则为 manual，否则 immich
- photo_time: String
- thumbnail_url: 可空，上游原始 URL，需经 /api/image 代理
- replacement_image: 可空，本地替换图路径，经 /api/local-image 取
- meal（短标题）、meal_detail（明细，旧记录可能为空串）
- calories、protein_g、carbs_g、fat_g
- confidence: high / medium / low
- emoji: 可空，纯文本补录时代替缩略图
- merged_into: 主记录恒为 null
- photos: List<Photo>，组内全部照片，主行在前，其余按 photo_time 升序
- 区间查询（start+end）的记录额外带 date；单日查询不带。客户端统一用 `photo_time.take(10)` 得到日期，不依赖 date 字段。

### 5.2 Photo（photos 元素）
asset_id、thumbnail_url、photo_time、meal、meal_detail、calories、protein_g、carbs_g、fat_g、emoji。刻意没有 confidence 和 replacement_image。

### 5.3 同餐组语义（UI 必须理解）
- 主行 merged_into 为 null，一餐一张卡；photos 数量大于 1 时卡片显示角标 ×N（含义：N 张照片已合并为一餐）。
- 形态 A（状态延续，吃前/吃后）：从行数值全为 0，总值只在主行。详情里从行显示「已并入整餐估算」，绝不显示 0 kcal（2026-08-29 事故教训）。判据：asset_id 不等于主行 asset_id，且四个数值全为 0。
- 形态 B（独立条目）：从行带自己的数值；服务端已把组头数值累加、餐名用 ` + ` 拼接。客户端直接显示组头，不要再累加。
- summary 由服务端按原始行求和，两种形态都正确；客户端不要对 photos 重算热量。

### 5.4 Summary
键名是 calories、protein、carbs、fat、meals（不带 _g）。

### 5.5 Burn
date、active_kcal、steps、source、created_at、updated_at；当天无数据时整体为 null。

### 5.6 Decision（AI 决策审计）
id、session_date、action（add/update/skip）、relation（new_meal/same_meal/rejected 或空）、asset_ids: List<String>、target_asset_id、group_with、reasoning、prompt_for_gemini、result。
文案：action → 新增/合并更新/跳过；relation → 新餐/同餐/非食物。

### 5.7 聊天
- Session：id、title、created_at、message_count、last_active。
- Message：id、session_id、role（user/assistant）、content、tool_log: List<ToolCall>、response_id、created_at。
- ToolCall：name、args（对象）、result（对象，结构随工具变化，见 §10）。

## 6. API 清单（相对 Base URL，JSON，UTF-8）

日期参数一律 YYYY-MM-DD，非法返回 400 带 error 字段。

### 读
| 方法 路径 | 参数 | 返回 |
|---|---|---|
| GET /api/dates | 无 | 有记录日期的字符串数组，**新→旧**（`src/db.py::get_available_dates` 为 `ORDER BY d DESC`）。最后一项即最早日期，用来判断时间轴是否到底 |
| GET /api/records | date，或 start+end（不超过 366 天）；都缺省=今天 | 单日：date、records、summary、burn。区间：start、end、records、summary、burns（日期到 Burn 的字典） |
| GET /api/today | 无 | 同单日 |
| GET /api/week | start（任意日期，服务端取该周周一；缺省本周） | start、end、by_day（日期到 records/summary/burn）、summary、burns |
| GET /api/data-version | 无 | version（字符串）、pending |
| GET /api/decisions | date（必填） | date、decisions |
| GET /api/burn | date（缺省今天） | date、burn |
| GET /api/settings | 无 | chat_window、user_height、user_weight、user_birthdate、user_gender、bmr。身高/体重/出生日期未填时为空串，user_gender 默认返回 "male"（不会空）；bmr 为 null 表示未填齐。不要拿空串自己判断是否填齐——BMR 由服务端给 |
| GET /api/album-photos | cursor（缺省今天）、days（1 到 30，默认 7） | dates（date + photos[asset_id、thumbnail_url、photo_time、source、processed、classified_non_food]）、next_cursor。**返回该日全部照片**（含已入库的，带 `processed: true`）；只有被用户删除的 `ignored_assets` 不出现 |
| GET /api/chat/sessions | 无 | sessions，新→旧 |
| GET /api/chat/messages | session_id（缺省或无效=最新会话） | session_id、messages；一条会话都没有时 session_id 为 null、messages 为空 |
| GET /api/image | url（URL 编码） | 图片字节 |
| GET /api/local-image | path（URL 编码） | 图片字节 |

`/api/skipped` 存在，但当前网页 UI 不展示，App 也不做。

### 写
| 方法 路径 | 请求 | 响应/错误 |
|---|---|---|
| PUT /api/settings | JSON，只传要改的键：chat_window（5 到 50，越界被钳制）、user_height（50 到 260）、user_weight（20 到 300）、user_gender（male/female）、user_birthdate（YYYY-MM-DD） | 返回同 GET；非法值 400，error 为 invalid <key>。该路由只支持 GET 和 PUT |
| PUT 或 POST /api/burn | date、active_kcal、steps、source | ok、burn |
| DELETE /api/record | asset_id、mode（meal 默认，或 photo） | ok、deleted（asset_id 列表）、promoted；404 record not found |
| POST /api/reanalyze | asset_id、notes（必填非空） | ok、record；400 缺参；404；502 image unavailable（纯文本补录无图或原图取不到）；500 缺 Gemini key |
| POST /api/analyze-album-photo | 见 §8.5 | 见 §8.5 |
| POST /api/manual-upload | multipart，见 §8.5 | 见 §8.5 |
| POST /api/move-record | asset_id、date | ok、asset_id、old_date、new_date、immich_matched；404 |
| POST /api/chat/sessions | 空 | ok、session_id（App 用惰性新建，不调用，见 §10） |
| POST /api/chat/send | session_id（可空）、message | 成功 ok、session_id、reply、tool_log；失败 502，带 error、tool_log、session_id；空消息 400 |
| POST /api/login、POST /api/logout | 见 §3.2 | |

`/api/upload-image`（替换某条记录的图片）前端没有任何调用，App 不做。

**App 当前未使用**（实现状态，不是遗漏）：`GET /api/today`（用 `/api/records?date=` 代替）、`GET /api/week`（周视图改用区间接口，见 §8.2 注记）、`GET /api/burn` 与 `PUT/POST /api/burn`（消耗只读展示，没有录入 UI）、`/api/skipped`。`/api/chat/*` 自 0.10 起已全线在用。

## 7. 热量缺口与 BMR（客户端唯一要算的业务公式）

```
tdee(burn, bmr)    = bmr != null ? bmr + (burn?.active_kcal ?: 0) : 2500
deficit(kcal, ...) = tdee - kcal      // 正=有缺口，负=超标
```
三级降级：有 BMR 和当天 burn → BMR + active；有 BMR 无 burn → 仅 BMR；无体征 → 固定 2500（仅兜底常量）。

- bmr 来自 GET /api/settings，App 启动拉一次缓存在全局（单例 Repository）；设置页保存成功后用响应里的 bmr 刷新缓存并触发全局刷新。
- 日/周/月里「超标变红」的阈值都用 TDEE，不是 2500（无体征除外）。
- BMR 由服务端算，客户端不要自己算。

## 8. 页面与行为规格

全局结构：Scaffold + Material 3 NavigationBar，三个顶级目的地：记录 / Calo / 设置。
- 记录与 Calo 之间可用 HorizontalPager 左右滑动切换（可选，做不好就只保留点击），设置页不参与滑动。**未做**：目前只改了切换转场（见下条），Tab 之间还不能左右滑动。
- **Tab 切换转场（2026-10-04 改，0.14 修正方向）**：`NavDisplay` 的 `transitionSpec` 覆盖默认的渐入渐出——点序号更大的 Tab 时新页从右侧滑入、旧页向左退出，反向相反（`MainScaffold.tabSlide(forward)`，280ms）。
  - **方向必须在 `onClick` 里定**（`forward = index > currentIndex`），**不要**从 Nav3 的 `contentKey` 反推：`Scene.entries` 里的 entry 已被默认装饰器链重建，`contentKey` 不是我们的路由对象，用它比 Tab 下标恒为 -1/-1，方向会退化成"怎么切都朝同一边滑"（0.13 的真机 bug，0.14 修）。一级 Tab 不叠栈（切走即 clear），所以不走 pop 转场，只覆盖 `transitionSpec` 就够。
- 默认落在哪页未拍板，先默认「记录」，做成常量。
- 大屏（600dp 以上）可选 NavigationRail + Calo 常驻侧栏（对应网页 PC 三栏），非首期。
- 全局提示用 SnackbarHost（2.6 秒，错误用错误色）。
- **Inset 与 IME 约定（2026-10-03 拍板；2026-12-25 补 IME 护栏）**：① MainScaffold 的 Scaffold 已把状态栏 inset 消化进 innerPadding，页面内嵌的 TopAppBar 必须显式 `windowInsets = WindowInsets(0, 0, 0, 0)`，否则状态栏高度被垫两次、标题与列表之间出现大段空白；全屏 Dialog（如选择照片）不经 Scaffold padding，其 TopAppBar 保留默认 inset。② `AndroidManifest.xml` 中 `android:windowSoftInputMode="adjustResize"` 必须写在 `<activity>`（`MainActivity` 与 `MealDetailActivity`）上，写在 `<application>` 上无效；漏写会导致系统默认 `adjustPan` 与 Compose `imePadding()` 叠加，把顶栏顶进状态栏并在输入框下方留出整块键盘高度黑洞。
- 全局刷新信号：一个 SharedFlow 或计数器 bump，任何写操作成功后触发，各页监听后重拉已加载范围；§8.6 的后台轮询也触发它。

### 8.1 记录页：日视图（默认子视图）

> **状态：✅ 已实现**（0.2 日视图与餐卡；0.3 补下拉刷新 + 冷启动磁盘缓存；0.7 补日/周/月切换与月视图跳转；0.13 删顶栏标题）
- **没有标题栏（0.13 拍板）**：原先 TopAppBar 显示「当前可见日期 + 星期」，与吸顶 `DateSeparator` **恒等**——两者都取"首个可见项所属的日期组"，而 `stickyHeader` 保证只要该日期组还有卡片可见、那行日期就钉在顶部，所以顶栏是纯冗余（分隔线还多带 kcal / PCF / 缺口 chip）。删掉后列表直接顶到状态栏下方，多出一段竖向空间；空态有自己的引导文案，页面身份由底部 Tab 承担。**不要再把日期标题加回来**。动作（视图切换、「选择照片」）都在下面那一行，不依赖顶栏。
- 视图切换用 SingleChoiceSegmentedButtonRow：日 / 周 / 月，右侧是「选择照片」的 ＋ 按钮。
- 日视图是无限向下滚动的时间轴，LazyColumn，最新日期在顶。
  - 初始加载 end=今天、start=end 减 6 天，调 GET /api/records?start&end；触底再加载更早 7 天。
  - 用 /api/dates 的最早日期作 minDate，end 小于 minDate 即到底。
  - 客户端按 photo_time 前 10 位分日；日内按 photo_time 倒序，相同则按 asset_id 倒序；日期组按日期倒序。
  - 每日一个 stickyHeader：左「8月27日 周三」；右当天总摄入 kcal（对主记录求和）、P/C/F 克数（有宏量才显示）、缺口 chip（绿「缺口 N」/ 红「超 N」，N 取整）。今天的 kcal 与缺口前加 ~ 并弱化显示（表示截至目前，已拍板照显不隐藏）。
  - 没有记录的日期不渲染；整体无记录时显示引导空态。
  - （不再有"顶栏标题随滚动变化"这条，顶栏已删；日期完全由吸顶分隔线承担）
  - 支持 jumpTo(date)：必要时循环加载更早分片直到覆盖该日期（上限 60 片）再 scrollToItem。月视图点日期走它。
- 重载策略：收到 bump 后重拉已加载的整个范围并整体替换，保留滚动位置；失败保留旧数据不清空。
  - **「保留滚动位置」的准确含义（0.16 修正）**：用户**翻到别处**时不动他的位置；用户**还贴着顶部**时，刷新后必须把视口留在顶部，把新记录带出来。
  - 为什么需要显式处理：Compose 的 `LazyColumn` 在 item 集合变化时会按 key 把「原来第一个可见项」钉在视口顶部。新记录插到它前面时，保持不动的是**那一项**，视觉上等于列表整体下移，新卡片被顶到视口上方——打开 app 看到的是昨天那条，得把列表往下拖才看得到今天新入库的。
  - 实现（`RecordsScreen`）：只在「顶部日期头变了」且「用户自己没滚离过顶部」时 `scrollToItem(0)`。「用户有没有滚离」必须用 `snapshotFlow { isScrollInProgress to firstVisibleItemIndex }` 只认 `isScrollInProgress` 期间的位移——上面那次重排是 LazyColumn 干的，也会把 `firstVisibleItemIndex` 改掉，直接读它会把「用户翻到了别处」误判出来，于是永远不修。

**Android 侧的缓存与刷新（0.3 起，0.31 优化冷启动窗口）**：
- 冷启动是 **stale-while-revalidate**：先画 `filesDir/records-cache.json` 里的上次结果，再立刻在顶部显示刷新指示并拉取**最近 7 天**覆盖（~15 KB），`/api/dates` 并行拉取不阻塞首屏。**不做**「缓存没过期就不请求」——服务端 cron 随时写新记录，缓存永远不算可信。
- **落盘缓存只保留最近 7 天窗口**（`StartupPolicy.trimForDiskCache`，近 7 天为空时兜底保留最新 ≤20 条）：0.30 之前曾把用户翻过的整段历史（如 73 天 / 147 KB）永久落盘并在每次冷启动全量重拉，导致走 FRP 慢到 4–5 秒且无转圈反馈，看起来像没自动刷新。
- **会话内**下拉刷新与写后重载仍重拉已加载的整个范围（上限 365 天），不把用户刚翻过的历史抖掉；`dataSignal.bump()` 走 `refresh(force = true)` 防止被进行中的刷新吞掉。
- **反代死连接池透明重试（0.31）**：`AppRepository.httpClient` 挂 `ProxyRetryInterceptor`，仅对幂等 `GET` 请求在命中反代/FRP 半开死连接池吐出的 HTML `404`（Flask `/api/*` 绝不返回 HTML）或 `502/503/504` 时短退避自动重试最多 6 次；`probe()` 另对瞬时 `IOException` 重试最多 3 次。已保存地址却连接失败时，`SetupScreen` 默认给「暂时无法连接服务器 + 重试」，不再把用户踢回首次启动填地址表单。
- 缓存 payload 带 `baseUrl`，换服务器即失效（`saveBaseUrl` / `logout` 也会主动清）；写入先落临时文件再改名，避免写一半被杀留下坏 JSON；解码失败一律当「没有缓存」，不崩。
- 三个 loading 状态要分开：`initialLoading`（首次且无缓存，整屏转圈）、`loadingMore`（触底，底部条）、`refreshing`（冷启动同步与下拉刷新，顶部指示器）。
- 请求序号防抖：每次加载带递增 id，只采纳最新响应（对应网页 _loadSeq）。

### 8.2 周视图

> **状态：✅ 已实现（0.7；0.13 起可左右滑动切周）**
- 顶栏「本周」或「MM.DD – MM.DD」，左右箭头切周，不能进入未来周，提供「回到本周」。
- **左右滑动切周（2026-10-04）**：内容区是 `HorizontalPager`，一页一周，页面下标 `page - WEEK_CENTER` 换算成周偏移（`WEEK_CENTER = 1000`，`pageCount = WEEK_CENTER + 1`，所以最右页就是本周、滑不进未来）。箭头与「今天」只是 pager 的遥控器：箭头 `animateScrollToPage(±1)`，「今天」用 `scrollToPage`（不 animate，跨几百页的动画没有意义）。当前页下标存 `rememberSaveable`，旋转后回原周。
- **pager 带来的数据层要求（2026-10-04）**：相邻两页会同时出现在屏幕上，`RangeViewModel` 若只有一份区间状态，两页会显示同一份数据。因此它改为**按区间分槽缓存**：`chunks: Map<"start..end", RangeChunk>`，各页各拉各的，区间 key 去重（失败的区间移出去重表以便重试），`invalidate()` 重拉所有已加载区间。周/月视图都只读自己那一槽。
- **实现注记（2026-10-02）**：原本写的是 `GET /api/week?start=周一`，实际改用 `GET /api/records?start&end`——周接口的 `by_day`/`summary` 都能由区间数据在客户端算出来，而月视图又必须走任意区间，两条路合成一条少一半代码。没有用到的 `/api/week` 也不要再接回来。
- 上半部分 7 根柱的双层柱状图（唯一需要自绘，Canvas 约 100 行）：底层灰柱高度=当日 TDEE，上层较窄柱（约 55% 宽）=当日摄入，摄入大于 TDEE 时上层变红；无摄入不画上层。归一化：max = max(各日 kcal 与 tdee 的最大值, 1)；摄入柱高度 max(kcal/max*100, 2)%（有摄入时），TDEE 柱同理。柱下标签 一到日，点击弹出「摄入 X / 消耗 Y」。
- 汇总行：「本周已记录 N 天 · 日均 X kcal · 累计缺口 Z kcal」。累计缺口只统计有记录的天（漏记不计，避免 0 摄入虚增缺口）；日均=总摄入/有记录天数；不换算体重（已拍板）。
- 下半部分按日分组的餐卡时间轴（新日期在前，日内倒序，规则同 §8.1）。点卡片进详情。

### 8.3 月视图

> **状态：✅ 已实现（0.7；0.13 起可左右滑动切月）**
- GET /api/records?start=月初&end=月末；按日累加 records 的 calories 得每日 kcal，burns 字典给 TDEE。
- 顶栏「2026年9月」，左右切月，不看未来月。**左右滑动切月（2026-10-04）**：与周视图同一套 pager 方案，`MONTH_CENTER = 1200`，`pageCount = MONTH_CENTER + 1`（最右页 = 本月）。数据同样按区间分槽（见 §8.2 注记）。
- 周一起始的 7 列网格（格子 aspectRatio 1）。**实现注记**：用普通 Column/Row 铺 42 个格子而不是 LazyVerticalGrid——外面已经有一层滚动，套 Lazy 反而会嵌套冲突。每格：日期数字 + 环形进度。直接用 Material 的 CircularProgressIndicator，progress = min(kcal/tdee, 1)，不要自绘圆环。
- 二值语义（已拍板）：kcal/tdee 大于 1 → 红环（超消耗），否则绿环（有缺口）。kcal 为 0 不画环。数字保持中性色；有记录的日期加粗；今天加强调描边。图例两项：有缺口 / 超消耗。
- 点某天 → 切到日视图并 jumpTo(date)。

### 8.4 餐卡与详情

> **状态：✅ 已实现**（0.2 餐卡；0.4 详情页；0.5 补卡片 🤖 角标；0.13 补长按菜单与 P/C/F 配色）

卡片（Material Card）：
- 左侧 96dp 方形缩略图；右侧：meal（粗体，允许折行，不截断）、meal_detail（小号灰字，最多 2 行省略，空则不渲染）、HH:mm、来源标签（手动/Immich/PhotoPrism）、置信度（高/中/低，低置信度要有可见提示）、宏量 P / C / F（用字母，三者全 0 则隐藏）、kcal。
- **P/C/F 配色（2026-10-04，与网页端一致）**：P `#51CF66`、C `#FFD43B`、F `#FF922B`，定义在 `theme/Color.kt`（MacroProtein / MacroCarbs / MacroFat）。三处都上色且**字母与数字同色**：餐卡宏量行、吸顶日期分隔线的汇总（网页 `.sep-macros` 也是整段上色）、详情页的主行与「照片明细」分行。今天的弱化 alpha 照样叠加。
- **长按菜单（2026-10-04）**：整卡点击进详情，长按弹出 `DropdownMenu`（`MealCardWithMenu`，卡片改用 `Modifier.combinedClickable`）：查看详情 / 重新分析… / 删除整餐…。
  - 「重新分析…」仅当组内至少一张照片有 thumbnail_url 或 replacement_image 才出现（纯文本补录隐藏，后端恒 502，规则同详情页）。点开是一个 `AlertDialog` + 多行输入（同一句占位文案），notes 必填、空则「确定」禁用，提交走与详情页相同的 `RecordsViewModel.reanalyze`（成功后重拉已加载范围）。
  - 「删除整餐…」是 `AlertDialog` 二次确认（文案点明照片之后不会再被同步），确认后走 `delete(photoOnly = false)`。删除与重分析进行中（`busy`）按钮禁用，两个弹窗都不共用状态。
  - 菜单只转达意图，确认表单与两步确认由 `RecordsTab` 统一持有（日/周两个视图不各写一份）。聊天产物里的卡片不带长按（`onLongClick` 默认 null）。
- photos 数量大于 1 → 角标 ×N（BadgedBox）。
- 有覆盖该记录的 Decision → 显示 🤖 角标，无障碍描述「Luna 决策：新增 · 新餐」。决策按日期预取并缓存；匹配规则：decision.asset_ids 含该记录 asset_id，或 decision.target_asset_id 等于该记录 asset_id。
- 无图（thumbnail_url 与 replacement_image 都空，典型是纯文本补录）：居中显示 emoji，按字符数（codePoint 计数）自适应字号：1→38sp、2→30sp、3→24sp、更多→20sp；emoji 也空则 🍽️。
- 整卡可点，点击打开详情。聊天产物里的卡片同样可点打开详情。

图片地址规则（写成单元测试）：
```
replacement_image 非空 → {base}/api/local-image?path={urlencode(replacement_image)}
否则 thumbnail_url 非空：
  卡片缩略图：把 thumbnail_url 中的 /original 替换为 /thumbnail?size=thumbnail，再 {base}/api/image?url={urlencode(结果)}
  详情大图：{base}/api/image?url={urlencode(thumbnail_url)}（不替换）
否则：无图
```
卡片缩略图必须用 size=thumbnail（约 7KB），不要换成 preview（约 157KB，慢网下很痛）。Coil 配磁盘缓存；图片请求走同一个带 cookie 的 OkHttpClient。

详情页（推荐全屏 Dialog 或新页面，便于大图缩放）：
- 大图区：4:3 预览图支持多图 HorizontalPager 左右滑动、显示 i / N，下方 LazyRow 缩略图条选中高亮；**点击预览图弹出全屏看图器**（纯黑底、支持双指缩放 1x–5x / 边界钳制平移 / 双击 1x↔2.5x / 多图左右翻页并与详情页同步 / 未放大时单击或返回关闭），不在 4:3 预览框内直接缩放。照片按 photo_time 升序排列（后端只保证主行在前，不是全序，客户端必须自己排）。
- 信息区：meal、meal_detail（全文不截断）、kcal 与 P/C/F、副行「详细时间 · 来源 · 置信度 高/中/低」。
- 多照片组才显示「照片明细」：每张一行（缩略图、HH:mm）；形态 A 从行显示「已并入整餐估算」；形态 B 显示该张的 meal、meal_detail（2 行省略）、kcal 与 PCF。点行切换大图。
- AI 决策折叠块（有决策才显示）：标题「🤖 AI 决策」，展开后每条：动作 · 关系、prompt_for_gemini（标签「给 Gemini 的提示词」；2026-12-25 用户确认不展示 `reasoning`）。匹配范围=组内全部 asset_id（含 target_asset_id），按 rec 的日期取。
- 重新分析：仅当组内至少一张照片有 thumbnail_url 或 replacement_image 才显示入口（纯文本补录隐藏，后端恒 502）。
  - 点「重新分析」展开内联表单：多行输入（占位「修正说明，例：米饭只吃了一半 / 其实是玉米猪肉馅」），notes 必填，空则提交按钮禁用。
  - 提交 POST /api/reanalyze（asset_id 用主行的），进行中文案「分析中…（约半分钟）」，期间禁用表单。
  - **成功后关闭表单并清空 notes**（0.15 起）：表单的提交回调带 `onSuccess`，只有真正更新完成后才调，失败时表单原样保留 notes 方便改完重试。之前提交完表单不关、不清空，像没提交成功（0.14 的 bug）。
  - **提示统一走 Snackbar**（0.24 起）：详情现在是同一窗口里的覆盖层，`SnackbarHost` 挂在 `RecordsTab` 最外层、压在详情之上，不再需要 0.15 那套「详情期间改走 `android.widget.Toast`」的绕行方案——那段分支已删除，别加回来。
  - 成功后必须重拉当天分组并原地替换（组级联合重估会把形态 B 从行清零，photos 显示必须重拉，不能只用响应里的 record 覆盖）。提示文案「已更新：{calories} kcal」。失败「重新分析失败: {error}」。
  - 打开表单时解除删除的武装态。
- 删除有两个互不干扰的入口，都是两步确认：
  - 删除整餐：第一次点击变为「确认删除整餐？」（3 秒后自动还原），再点才发 DELETE /api/record（主行 asset_id，mode=meal）。成功：关闭详情、触发全局刷新、Snackbar「已删除整餐，照片不会再被同步」。
  - 单张移除（仅多照片组，行内的删除图标按钮）：独立武装态，第一次点变「确认?」（3 秒还原），再点发 mode=photo。**0.17 起按钮是 `IconButton` + `Icons.Filled.Close`（内容描述「删除这张照片」），不再用文字 `✕`**——文字符号没有无障碍语义，字重与基线也跟图标不是一套（Web 端 lightbox 踩过同一个坑，见 AGENTS §4）。响应的 promoted 非空表示删的是主行、最早的从行晋升为新主行，客户端以 promoted 为锚点重拉当天分组并更新详情；重拉后若按锚点找不到就按已知 asset_id 集合有交集再找，仍找不到则关闭详情并提示「已移除，该餐没有剩余照片」。形态 A 删主行后晋升行是 0 值，提示「已移除主照片，这餐数值需要重新估算（可点下方「重新分析」）」；否则提示「已移除照片，记录已更新」。
  - 原生实现可用 AlertDialog 做确认，但必须保留两步，且整餐与单张不能共用同一个确认状态。
  - 删除后服务端会把资产写入忽略列表，客户端无需处理。
- 原地刷新 refreshGroup：请求 GET /api/records?date={该记录日期}，按 promoted 或当前主行 asset_id 找，找不到按已知 asset_id 交集找，都找不到视为组已消失。刷新失败不要关闭详情，提示「操作已完成，但刷新失败——关闭后页面会自动更新」。
- **系统返回键 / 预测性返回关闭详情**（0.30 起，真·系统原生跨 Activity）：
  - 详情页是独立 `MealDetailActivity`（`AndroidManifest.xml` 声明，`android:exported="false"`，深色 `Theme.Inkcal` 防切换闪白），记录页与 Calo 聊天页统一通过 `MealDetailActivity.newIntent(context, record, decisions)` 启动。
  - **绝不在 `MealDetailActivity` 中注册任何 `BackHandler` / `PredictiveBackHandler`**：一旦拦截返回，Android 系统就会停用跨 Activity 预测性返回。放手不拦截，系统 WindowManager Shell 会自动接管边缘返回手势，匹配真机物理屏幕圆角、系统/ROM 原生惯性曲线、底页视差与遮罩。左上角返回箭头直接调用 `finish()` 走系统原生关闭转场。
  - 写操作（重新分析 / 删整餐 / 单张移除）由 `MealDetailViewModel` 在 `AppContainer.appScope` 上发起（离开页面不取消，§3.3），成功后 `dataSignal.bump()` 通知首页刷新；留在页内的反馈走本页 `SnackbarHost`，删整餐/移除最后一张关闭页面时通过 `AppContainer.postGlobalMessage()` 由首页 `SnackbarHost` 展示。原地刷新分组匹配纯逻辑抽在 `domain/DetailRefresh.kt`。

### 8.5 选择照片（补漏入口）

> **状态：✅ 已实现（0.8）**——相册多选与本地上传两条路径都在。
两条来源都必须保留。

(a) 相册照片（GET /api/album-photos）：
- 独立模态页 **`PhotoPickerActivity`**（0.34 起，取代旧版零动画的 Compose `Dialog`），配自下而上滑入 / 向下滑出动画（`res/anim/modal_{enter,exit,stay}.xml`），慢提交/上传跑在 `AppContainer.appScope` 并通过 `dataSignal.bump()` 刷新首页。按日期分组的缩略图网格（LazyColumn + 日期 stickyHeader），滚动到底自动加载更早 7 天：cursor 从今天开始，下一页用响应的 next_cursor；某页 dates 为空视为没有更多。
  - **首屏到达时必须把视口钉回顶部（0.16）**：加载中列表里只有「页脚」这一个 item，7 天的照片是**插到页脚前面**的，LazyColumn 会按 key 把页脚钉在视口顶部——打开选择照片就直接停在列表最底部，最新拍的照片反而在视口上方。故空 → 有内容时 `scrollToItem(0)`，与记录页同一个根因（§8.1 有完整机制说明）。
  - 实现用的是 `LazyColumn` + 每行 3 个 `chunked` 的固定列（不是 `LazyVerticalGrid`），效果等价；显式持有 `rememberLazyListState()` 就是为了上面这次钉回顶部。
- 多选，最多 10 张；超出 Snackbar「一次最多选择 10 张」（错误态）。选中项保存 asset_id、source、date、thumbnail_url、photo_time。**`processed: true`（已入库）的格子盖灰色遮罩 + 居中「已入库」，不可点、不参与选择**；其余照片一律正常可选，**不给任何角标**（`classified_non_food` 只在数据里保留，不在 UI 体现）——见下方约束。
- 底部操作条：已选 N 张、清除、「分析」。提交 POST /api/analyze-album-photo，体为 items 数组，每项含 asset_id、source、date、thumbnail_url、photo_time。进行中文案「正在分析 N 张照片（同一餐会合并为一条记录）…」，禁用重复提交，超时 300 s。
- 响应：ok、results（asset_id、status、record、date）、summary（total、added、already_processed、not_food、failed）。Snackbar 拼接：「已添加 {added} 条记录」+「，{already_processed} 张已在记录中」+「，{not_food} 张非食物已跳过」+「，{failed} 张分析失败」；failed 大于 0 用错误态。完成后触发全局刷新；failed 小于选中数时清空选择并关闭页面。
- 错误：too many items (max 10) → 「一次最多选择 10 张」；其他 → 「批量分析失败: {error}」。整批先校验，任一项缺 asset_id、source 或合法 date，整批 400。500 表示服务端缺 GEMINI_API_KEY。
- 缩略图 thumbnail_url 是上游 URL，同样经 /api/image 代理显示。
- **相册显示全量照片（2026-11-05 拍板，别再退回「只显示未处理」）**：以前 `/api/album-photos` 把已入库和被 SigLIP2 判非食物的都过滤掉了，用户看到的是一个残缺的相册——分不清「这天只拍了三张」和「另外两张被系统吃掉了」，也就无从判断一张照片到底有没有被处理过。现在服务端返回该日全部照片，只用 `processed` 告诉客户端哪张已入库（遮罩 + 「已入库」，不可点）；`classified_non_food` 仍随响应返回但**不呈现**。
- **非食物照片绝不能再被拦（2026-11-04 事故）**：SigLIP2 会误杀真餐——麦当劳海陆双全堡套餐照打 **0.286**，判定线 0.35，直接进 `classified_non_food`。此时「用户主动从相册选图」是全系统**唯一**允许绕过本地过滤的补救通道（AGENTS.md 绝对边界：用户明确选择可绕过食物过滤）；一旦置灰或加标记暗示「这不是食物」，就等于把补救通道关掉，用户只能去网页版救。所以这类照片在 UI 上与普通照片完全一致，是否真是食物交给 Luna/Gemini 二次判定（真非食物返回 not_food，Snackbar「N 张非食物已跳过」）。
- 单项 shape（不带 items）仍被后端支持，App 只用批量 shape。
- **选择态语义与返回键（0.17 复核结论，别再改回去）**：本页**点击缩略图就是选中**、没有独立的浏览态，所以 M3「选择模式」那套规则（长按进入、返回键先退出选择态、顶栏标题变成计数）**不适用**——返回键直接关闭页面是合理的，不要给返回键再加「先清空选择」这一层。真正缺的是两件事（已列入 §16 的无障碍待办）：① `PhotoCell` 只用 `Modifier.clickable`，TalkBack 会读成「按钮」而不是「可选项 + 是否选中」；② 选中态只有一圈 3dp 主色边框，属于单通道表达（M3 Selection 允许「对勾、复选框、surface 变色或组合」）。
- 分析进行中禁止关闭页面（网页版 close 有 analyzing 保护）。

(b) 本地上传（对应网页的拖拽/粘贴/选文件）：
- 用系统 Photo Picker 选一张图，POST /api/manual-upload（multipart，字段名 image；**不传 date 参数**，网页版不传）。
- 日期判定在服务端：服务端读 EXIF，有 EXIF 按拍摄时间入库；无 EXIF 用当天兜底。`_date_source` 是三态：`"exif"`（读到 EXIF）、`"user"`（调用方传了 date 参数，App 不传，不会出现）、`"fallback"`（都没，用当天）。**客户端只需要判 `== "fallback"`，不需要读 EXIF，不需要预先弹日期选择**。
- 响应：成功 ok、record、matched、date、_date_source；409 already processed（提示「此照片已在记录中」）；422 not food（提示「此图片不是真实食物，无法记录」）；400 unsupported mime 或 invalid image；500 缺 Gemini key（提示「上传失败: …」）。成功且 _date_source 不是 fallback → Snackbar「已添加记录」并关闭。
- **无 EXIF 的日期修正（_date_source 为 fallback 时）**：上传已入库，此时显示日期修正区：文案「未能读取拍摄日期：{record.meal 或 上传记录}」+ 日期输入（原生用 DatePicker，默认值 = 响应的 date）+ 两个动作：
  - 保存：POST /api/move-record {asset_id, date}，成功 → Snackbar「已添加记录」并关闭；失败 → 「调整日期失败: {error}」。
  - 保持当前日期：不发请求，直接 Snackbar「已添加记录」并关闭。
- 允许的 MIME（服务端 ALLOWED_IMAGE_MIME）：image/jpeg、image/png、image/heic、image/heif、image/webp。
- 上传进行中禁止重复选择文件。

### 8.6 后台数据同步（data-version 轮询）

> **状态：✅ 已实现（0.12）**——`AppRoot` 里的 `DataVersionWatcher` 在连上服务器后按 `LifecycleStartEffect`（= `repeatOnLifecycle(STARTED)`）每 30 秒轮询。
>
> 实现注记：
> - 基线（上次见到的版本号）存在 `AppViewModel` 里，**不是**存在轮询协程里。协程进后台会被取消，基线跟着丢的话，回前台第一次轮询只会把「后台期间 cron 写的新版本」记成新基线，那些记录就再也触发不了刷新——正是这个功能要解决的问题。
> - 版本变化 → `dataSignal.bump()`；记录页收到后重取已加载日期的决策（`refreshDecisions`，只清不取的话 🤖 角标要等滚动才回来）、让区间视图原地重拉、再刷日视图。
> - 失败静默，不弹任何提示。

行为：cron 在后台写记录，App 在前台每 30 秒 GET `/api/data-version`，首次只记基线，版本变化时刷新记录与决策；进后台停止，回前台立即轮询一次。用 `repeatOnLifecycle(STARTED)` 实现，不引前台服务或 WorkManager。

### 8.7 设置页

> **状态：✅ 已实现（0.5）**
- 表单：身高（cm，50 到 260）、体重（kg，20 到 300）、出生日期（DatePicker）、性别（SingleChoiceSegmentedButtonRow，男/女）、Calo 上下文窗口（Slider 5 到 50，步进 1，默认 20）。
- 「保存」发 PUT /api/settings（只发已填的键），成功后显示服务端返回的 bmr（kcal/天取整，未填齐显示「—」），刷新全局 BMR 缓存并触发全局刷新，Snackbar「设置已保存」。客户端校验范围与服务端一致。
- 另设「服务器」分组：**数据概况**、Base URL、登出、（可选）清除图片缓存。
  - 数据概况由 `/api/data-version` 的指纹解析而来（`domain/DataVersion`）：`数据概况：1245 条记录 · 最后写入 10-03 12:10（HKT）`。**指纹里的时间戳是 UTC**（SQLite `datetime('now')`），必须转 HKT 再显示。注意**不能按 `:` 切分指纹**——时间戳自带冒号、空字段又会让段数不定，条数取前缀正则、时间戳用正则全量抓取。解析不出来就显示「—」。
  - 概况的刷新点：连接探测（`probe`/`login`/`logout` 后由 `AppViewModel.applyProbe` 顺手解析）与 §8.6 每 30 秒的轮询，不用额外请求。
- 末尾「关于」分组只放一行 **App 版本**（只显示 `BuildConfig.VERSION_NAME`，不带版本代码——已拍板，版本代码是给 Android 比大小的，给人看没有意义）。为此 `buildFeatures.buildConfig = true`，取的就是 `app/build.gradle.kts` 里发布的那个版本号。**别把它和「数据概况」混在一起**——一个是「装的哪个包」，一个是「服务端有多少数据」，此前并列显示过、被用户指出看不懂。
- Calo 页顶部不放设置入口（已拍板）。
- **出生日期行的样式（0.17 起）**：这一页是**表单**，用 `OutlinedTextField` 是对的——`ListItem` 是给「一行一个值 + 尾部控件」的**列表**用的，不要照搬到这里（审计初期提过、已复核撤回）。本批只把尾部控件从文字按钮「选择」换成 `IconButton` + `Icons.Filled.DateRange`（内容描述「选择出生日期」），因为 M3 的 `trailingIcon` 槽位规定放图标。

### 8.8 系统集成（首期后做）

> **状态：未做**（首期范围外）
- 分享入口：ACTION_SEND 的 image/* Intent Filter，把照片送进 §8.5(b) 的上传流程。
- 桌面小组件（Glance）：今日摄入 / TDEE / 缺口，数据来自 GET /api/today 与 GET /api/settings。
- 不做：推送通知、后台同步热量消耗、Health Connect（需要另行设计，burn 目前由 NUC 上 cron 写入）。

## 9. 写入通用约定

asset_id 是幂等键。重复提交会得到 409，客户端把 409 当作「已在记录中」而不是错误。提交进行中禁用按钮。

## 10. Calo 聊天页

> **状态：✅ 已实现（0.10）**——消息流、会话管理、过程层折叠、产物分流、删除确认卡都在。
>
> **实现注记**：
> - **Markdown 是子集实现，不是 Markwon**。`domain/MarkdownText` 把文本解析成纯 Kotlin 的块/行内结构（段落、粗体、斜体、行内代码、围栏代码块、列表、引用、链接），Compose 再渲染成 `AnnotatedString`。不引 Markwon 是因为它属 Android View 体系、在 Compose 里要额外包一层，而这里要覆盖的语法用几十行就够。表格、嵌套列表、脚注不支持（后端也不会输出）。换行按**硬换行**（每行自成一段），与网页版一致。
> - **跨 Tab 刷新**用 `AppContainer.dataSignal`：Calo 写成功后 `bump()`，记录页订阅后重拉。两个 Tab 的 ViewModel 互相看不见（各自 `viewModel()`），共享计数器比把记录页 VM 提到 Activity 级再往 Calo 传回调轻。
> - 删除确认卡的状态**只存本地**（`ChatViewModel.deleteStates`），历史消息重开即恢复待确认——不要试图持久化，那是网页版的行为且是刻意的。

- 消息流用 LazyColumn，新消息追加后滚到底。输入区：OutlinedTextField + 发送 IconButton；发送中禁用并显示「Calo 正在思考…」占位气泡。
- 空会话引导：标题「我是 Calo」、简介、4 个快捷提示 SuggestionChip：「今天摄入了多少热量？」「记一下昨天下午吃了包薯片」「帮我查查昨天的午餐」「最近吃过什么高蛋白食物？」，点击即发送。
- 会话管理：
  - 进入时优先读 DataStore 里保存的 session_id 调 GET /api/chat/messages?session_id=…，回退到不带参数（服务端给最新会话）。
  - 顶栏：历史会话（ModalBottomSheet 列表，标题缺省显示「新会话」，时间取 last_active 或 created_at 的前 16 位并把 T 换成空格）、新建会话。
  - 新建是惰性的：点「＋」只清空本地状态与保存的 session_id，不调用 POST /api/chat/sessions；首条消息发送时 session_id 为 null，由服务端创建（避免空会话占位）。
  - 发送成功后用响应里的 session_id 覆盖并持久化，再刷新会话列表（标题更新）。
- 发送流程（乐观更新）：先本地追加用户消息（临时 id），再 POST /api/chat/send。失败（非 2xx、ok 不为 true 或网络异常）→ 移除乐观消息，把文本放回输入框，Snackbar 报错（「发送失败，请重试」/「网络异常，发送失败」）。成功 → 追加 assistant 消息（content=reply，带 tool_log）。
- 写操作联动：本轮 tool_log 里只要有 add_record、edit_record、reanalyze_record 且 result.ok 为 true，触发全局刷新。
- Markdown：用户消息为纯文本气泡；assistant 气泡用 Markwon 渲染（段落、粗体、列表、行内代码、代码块、引用、链接，换行按硬换行）。
- 工具过程折叠 + 产物分流（已拍板，务必照做，不要把每次工具调用都渲染成大卡片）：
  - 过程层：一条 assistant 消息若有 tool_log，顶部放默认折叠的「已执行 N 步操作 ▾」。展开后每步一行：✓ + 步骤标题，右侧可选徽标；点某步再展开「参数」与「结果摘要」。
  - 步骤标题：优先 args.intent（去空白后非空）；否则工具名标签 + 参数兜底：

    | 工具 | 标签 | 兜底附加 |
    |---|---|---|
    | get_records_in_range | 查询餐食记录 | (MM-DD) 或 (MM-DD~MM-DD)，取 start、end 的 slice(5) |
    | get_intake_stats | 统计摄入情况 | 无 |
    | search_meals | 搜索餐食记录 | 「{keyword}」 |
    | get_decisions | 查看 AI 识别决策 | (MM-DD)，取 date |
    | edit_record | 修改餐食记录 | 无 |
    | add_record | 补记餐食记录 | 无 |
    | reanalyze_record | 重新分析餐食记录 | 无 |
    | request_delete_record | 请求删除餐食记录 | 无 |

  - 步骤徽标：records/search → 「{n} 条」（result.records 数量，为 0 不显示）；stats → 「{round(total.calories)} kcal」；get_decisions → 「{count 或 decisions 数量} 条」。
  - 参数展示：把 args 去掉 intent 键后转 JSON 字符串（等宽小字）。
  - 结果摘要：records/search → 「匹配 N 条记录」；stats → 「{kcal} kcal」（无 total 显示 error）；get_decisions → 「审计决策 N 条」；add_record → 「新增「meal」kcal kcal」；edit/reanalyze → 「「after.meal」after.calories kcal」；request_delete_record → 「已生成待确认删除卡」；失败时显示 result.error。
  - 产物层（在过程层下方、正文上方，按 tool_log 顺序逐个渲染）：

    | 工具 | 是否渲染 | 内容 |
    |---|---|---|
    | add_record | 始终（有 result.record） | 标题「📝 已添加餐食记录：」+ 餐卡 |
    | edit_record / reanalyze_record | 始终（有 result.after） | 标题「✏️ 已更新餐食记录：」或「🔄 已重新分析餐食记录：」+ 餐卡 |
    | request_delete_record | 始终（有 result.confirm_card） | 删除确认卡（见下） |
    | get_intake_stats | 始终（有 result.total） | 统计卡：「{start} 至 {end} 摄入汇总」，格子：总热量 kcal、餐数、蛋白质 g、碳水 g、脂肪 g |
    | get_records_in_range / search_meals | 仅当本轮 tool_log 没有任何写工具（add/edit/reanalyze/request_delete）且 result.records 非空 | 标题「找到 N 餐：」（search 为「搜索「{keyword}」找到 N 餐：」）+ 餐卡列表 |

    统计卡的键：后端同时给两套别名（meals 与 count、protein 与 protein_g 等），已拍板保留；客户端读任一套并兜底 0。
    反例：用户说「记一根玉米，分量和昨天差不多」，Calo 会先查今天（查重）、昨天（份量参考）再 add；此时两次查询只留在折叠步骤里，只展示新增卡一张。
    get_decisions 没有产物卡，只在步骤里。
  - 聊天里的餐卡点击要能打开 §8.4 详情。工具返回的 record 缺字段，需要 normalizeRecord：补 date（photo_time 前 10 位）、confidence 缺省为 low、若无 photos 则用自身字段合成单元素 photos（含 asset_id、photo_time、meal、meal_detail、calories、thumbnail_url、replacement_image、emoji）。
- 删除确认卡（安全契约，AGENTS §4：严禁绕过确认删除）：
  - 文案：「确认删除 {meal 或 该餐}（{HH:mm}，{calories} kcal）吗？」，按钮「确认删除」（危险色）与「取消」。
  - 只有用户点「确认删除」才调 DELETE /api/record（confirm_card.asset_id，mode=meal）；成功 → 卡片变「已删除该餐记录」、触发全局刷新、Snackbar「已删除记录」；失败 → Snackbar 错误，卡片保持可重试；请求中按钮文案「删除中…」并禁用两个按钮。「取消」只把卡片置为「已取消删除」，不发请求。
  - 已确认/已取消状态只存本地，历史消息重开时重新显示为待确认，与网页版一致，不要试图持久化。
  - 绝不能让模型结果（tool_log）直接触发删除。
- 不做：聊天传图、流式输出、工具调用中途进度（后端非流式，tool_log 只在结束时一次性返回）。

## 11. 工程结构（实际）

下面是**已经落地的**结构，不是建议稿——接手时按这个改，别再另起一套。

```
android/
  app/src/main/java/com/jerrylf/inkcal/
    MainActivity.kt
    data/      Api.kt  Dto.kt  AppRepository.kt  AppContainer.kt
               SettingsStore.kt  CookieStore.kt  RecordsCache.kt  BmrCache.kt
               DataChangeSignal.kt
    domain/    TimeFmt.kt  Tdee.kt  ImageUrl.kt  MealGrouping.kt  Decisions.kt
               BodyMetrics.kt  Periods.kt  WeekStats.kt  MonthGrid.kt  ServerUrl.kt
               ChatTools.kt  MarkdownText.kt  DataVersion.kt
    theme/     Color.kt  Theme.kt  Type.kt
    ui/
      app/     AppRoot.kt  AppViewModel.kt  MainScaffold.kt  ImageLoader.kt
      setup/   SetupScreen.kt
      records/ RecordsTab.kt  RecordsScreen.kt  RecordsViewModel.kt  RangeViewModel.kt
               MealCard.kt  MealDetailDialog.kt  DateSeparator.kt  Labels.kt
               WeekView.kt  WeekChart.kt  MonthView.kt
      picker/  PhotoPickerScreen.kt  PickerViewModel.kt
      settings/SettingsScreen.kt  SettingsViewModel.kt
      calo/    CaloScreen.kt  ChatViewModel.kt  ChatArtifacts.kt
  app/src/test/java/com/jerrylf/inkcal/   15 个测试类，100 个用例
```

几点约定：
- `domain/` 全是纯 Kotlin（无 Android 依赖），是单测重点，也是唯一能在这台机器上验证的部分。
- **详情弹窗、Snackbar、写操作都在 `RecordsTab` 那一层**，不在各子视图里——三个视图的卡片都要能进详情，写完还要让当前视图重拉。子视图只负责渲染。
- `RangeViewModel` 是周/月共用的区间数据源；`RecordsViewModel` 管日视图 + 详情锚点 + 写操作。
- 单例（store / cookie / repository / 两个 cache）走 `AppContainer`，别在各 ViewModel 里各建一份——CookieStore 有内存缓存，两份会互相看不见对方的 cookie。

## 12. 测试与验收

**已落地的做法（0.10 起，2026-10-03 补到 15 类 100 例）**：15 个 JVM 测试类、100 个用例，全部集中在 `domain/` 与 `data/` 的纯逻辑上，`./gradlew :app:testDebugUnitTest` 一条命令跑完。

覆盖：data-version 指纹解析（DataVersion）、三级降级（Tdee）、时间字符串切片（含 `+08:00`/无时区/空串/凌晨 00:30 仍归当天）、DatePicker 的 UTC 毫秒换算、图片地址规则（含「库里存的其实是 `size=preview`」）、形态 A 判据、日内与周的排序、周期算术（周一起点/闰月/跨年/月首空格）、周汇总（只算有记录的天）、月格二值语义、决策匹配（含 `target_asset_id`）、体征校验范围、按接口分超时、缓存往返与损坏兜底、单张/多张两种分析响应的归一化、聊天工具的步骤标题/徽标/摘要与**产物分流**、以及 Markdown 子集解析。

已证明有效：Markdown 的列表解析就是被测试抓出来的（`Regex.matches` 是全串匹配，导致列表项永远判不出、全被当成段落）。**新逻辑优先写测试**，别指望在 UI 层用眼睛验。

**为什么重点在这**：这台机器上没有模拟器也没有真机自动化，`domain/` 与 `data/` 是唯一能在这里验证的部分；UI 只能靠用户手动过。所以凡是能抽成纯函数的判断（日期归属、缺口公式、分页边界、形态 A/B）都抽出来了，**新逻辑优先补测试**，别指望在 UI 层用眼睛验。

其余要求仍然有效：
1. DTO fixtures 放在 `android/app/src/test/resources/`——**目前没有用**（真实响应是直接用 curl 对着 NUC 核对字段的，见 AGENTS.md）。不要提交账号、密钥、照片 URL 中的密钥。
2. 集成验证：可配置 Base URL，对着 NUC 真实服务；或用 `INKCAL_DB` 指向隔离库起本地 Flask（写法见 `scripts/test_lightbox_smoke.py` 开头，注意它预置 `INKCAL_USER` 为空以防 `.env` 注入鉴权）。
3. 每个里程碑交付可安装 APK，附「请用户手动验证」清单；**不要声称验证了自己无法验证的交互**——真机上的手势、系统照片选择器、返回键都只能由用户确认。
4. 提交前 `git diff --check`；不要 `git add .`；不要提交 `local.properties`、keystore、`.env`。

## 13. 已知后端注意事项

- 区间查询的记录带 date，单日查询不带（§5.1）。
- records 相关响应有 burns（区间/周）与 burn（单日）两种键，别混。
- 聊天工具统计同时含别名两套，已拍板保留。
- 可选后端改动（仅在用户同意后，且需更新 AGENTS.md）：给 API 加 token 认证代替 cookie；单日响应补 date 字段；聊天流式 SSE（当前刻意未做，见 AGENTS.md）。都不是首期必需。
- 不要动：web/static、src、AGENT_ENABLED 逻辑。

## 14. 功能对照清单（验收用）

「进度」列记录到 0.4 为止的实现情况；标了版本号的即已完成并在真机验证过。

| # | Vue 版功能 | App 对应 | 首期 | 进度 |
|---|---|---|---|---|
| 1 | 日视图无限滚动、日期吸顶汇总、缺口 chip | §8.1 | 是 | ✅ 0.2；日/周/月切换 0.7 补上 |
| 2 | 周视图双层柱状图、汇总、时间轴 | §8.2 | 是 | ✅ 0.7 |
| 3 | 月视图圆环日历 | §8.3 | 是 | ✅ 0.7（点日期跳回日视图） |
| 4 | 餐卡（标题、明细、PCF、置信度、来源、×N、🤖、emoji 占位） | §8.4 | 是 | ✅ 0.5（🤖 角标 0.5 补上） |
| 5 | 详情：大图、多图切换、照片明细、形态 A/B | §8.4 | 是 | ✅ 0.4 |
| 6 | AI 决策区块 | §8.4 | 是 | ✅ 0.4 |
| 7 | 重新分析（组级联合） | §8.4 | 是 | ✅ 0.4 |
| 8 | 删除整餐 / 单张移除（两步确认、晋升处理） | §8.4 | 是 | ✅ 0.4 |
| 9 | 选择照片：相册多选不超过 10 张、分页 | §8.5(a) | 是 | ✅ 0.8 |
| 10 | 本地上传、无 EXIF 日期修正（_date_source=fallback 流程） | §8.5(b) | 是 | ✅ 0.8 |
| 11 | data-version 轮询刷新 | §8.6 | 是 | ✅ 0.12 |
| 12 | 设置：体征、BMR、Calo 窗口 | §8.7 | 是 | ✅ 0.5 |
| 13 | 热量缺口（三级降级） | §7 | 是 | ✅ 0.2 |
| 14 | Calo：会话恢复、历史、惰性新建 | §10 | 是 | ✅ 0.10 |
| 15 | Calo：Markdown、步骤折叠、产物分流、统计卡 | §10 | 是 | ✅ 0.10（Markdown 为子集实现，见 §10 注记） |
| 16 | Calo：删除确认卡 | §10 | 是 | ✅ 0.10 |
| 17 | 登录/登出/401 重登 | §3 | 是 | ✅ 0.5（使用中会话失效也会回登录页，0.1 时只有启动时会） |
| 18 | 桌面三栏 | 大屏 NavigationRail | 否（后续） | 未做 |
| 19 | 分享入口、小组件 | §8.8 | 否（后续） | 未做 |
| 20 | burn 手动录入 | PUT /api/burn | 网页版无 UI，暂不做 | — |

清单之外额外做的（不在 Vue 版功能对照范围内，但已实现）：

| # | 功能 | 说明 | 进度 |
|---|---|---|---|
| 21 | 下拉刷新 + 冷启动磁盘缓存 | 先画缓存再后台重拉（stale-while-revalidate），重拉已加载的整个范围 | ✅ 0.3 |
| 22 | 内嵌 TopAppBar inset 清零 | 修复 Scaffold 与 TopAppBar 重复垫状态栏 inset 导致的标题下空白（§8 约定） | ✅ 0.11 |
| 23 | 聊天乐观消息唯一 id + 周/月写后原地重拉 | 修复两条崩溃/过期：固定乐观 id 导致第二轮对话 LazyColumn 撞 key 崩溃（删除确认卡状态也串）；RangeViewModel.invalidate 只清标记不重拉，写后周/月视图显示旧数据 | ✅ 0.12 |
| 24 | §8.6 轮询配套修正 | 轮询基线存 VM（存协程里会漏掉后台期间的写入）；决策缓存改为「按已加载日期重取」而不是清空；BMR 拉取失败可重试；相册超 10 张给提示、批量结果分类展示（有失败走错误态）；Markdown 链接可点；聊天详情删单张走 promoted 重拉；废弃图标换 AutoMirrored；删未用 DTO | ✅ 0.12 |
| 25 | 设置页分组：服务器 / 关于 | 「服务器」组显示可读的数据概况（`domain/DataVersion` 解析 `/api/data-version` 指纹：记录条数 + 最后写入，UTC 转 HKT），末尾「关于」组显示 App 版本（BuildConfig）。原先是两行并列的「App 版本 / 数据版本（原始指纹）」，用户反馈看不懂 | ✅ 0.12 |
| 26 | 交互体验优化（一批） | ① 一级 Tab 切换改为方向性滑动转场（覆盖 NavDisplay 默认淡入淡出，方向在点击处比较 Tab 下标得出；0.13 曾用 Nav3 的 contentKey 反推而退化成单方向，0.14 修正）；② 周/月视图改 HorizontalPager 左右滑动切周/月，箭头与「今天」变成遥控器，`pageCount` 右端封在本周/本月；③ 餐卡长按菜单（查看详情 / 重新分析… / 删除整餐…，后两者带确认弹窗）；④ P/C/F 按网页端配色（餐卡、日期分隔线、详情页）。配套：`RangeViewModel` 改为按区间分槽缓存（相邻两页同屏必需） | ✅ 0.13；转场方向 0.14 修正 |
| 27 | 删掉日视图顶栏 | 日视图 TopAppBar 的日期与吸顶 `DateSeparator` 内容恒等（都取自首个可见日期组），用户反馈「有点多余」→ 已删除，日期只由吸顶分隔线承担（§8.1） | ✅ 0.13 |
| 28 | 详情重分析的反馈修复 | ① 提交成功后关闭表单并清空 notes（`onReanalyze` 回调带 `onSuccess`，失败时表单原样保留）；② 详情打开期间操作提示改走系统 Toast——SnackbarHost 在页面层，被全屏 Dialog 挡住看不见。**② 已于 0.24 撤销**：详情不再是 Dialog 窗口，Snackbar 压得住，Toast 分支删除 | ✅ 0.15；②0.24 改回 Snackbar |
| 29 | 刷新后视口不在顶部（记录页 + 选择照片页） | 两页同一根因：LazyColumn 按 key 把「原来第一个可见项」钉在视口顶部，插到它前面的新内容被顶到视口上方。记录页锚点是旧日期头（冷启动缓存 → 网络数据整体替换时新记录插到了前面），选择页锚点是页脚（首屏加载时列表里只有页脚）。修法见 §8.1 / §8.5 | ✅ 0.16 |
| 30 | M3 规范对齐（进行中）第一批：图标修正 | §8.4 / §8.7 / §16 | 否（后续） | ✅ 0.17（详情页单张移除、设置页日期行改图标按钮；另撤回两项不适用建议，见 §8.5 / §8.7） |
| 31 | M3 对齐：一级 Tab 切换转场 | §16.1 第 1 项 | 否（后续） | ✅ 0.17（横向滑动 → Top level fade through） |
| 32 | 详情页预测性返回（真·系统原生跨 Activity） | §8.4 / §16.1 第 4 项 | 否（后续） | ✅ 0.30（拆为独立 `MealDetailActivity` 且不拦截返回，由 Android WM Shell 原生接管跨 Activity 预测性返回：自动匹配物理屏幕圆角与系统/ROM 原生曲线；记录页与 Calo 统一入口，`AppContainer.appScope` 保活慢写请求。0.18～0.29 单 Activity 模拟方案复盘见 §16.4） |
| 33 | 选择照片：非食物照片可选 | §8.5(a) | 是 | ✅ 0.25（原先置灰 + `toggle()` 早退，堵死了 SigLIP2 误杀的唯一补救通道） |
| 34 | 选择照片：显示全量照片 | §8.5(a) | 是 | ✅ 0.26（已入库的遮罩标「已入库」，其余正常可选；不再显示非食物角标） |
| 35 | 冷启动 7 天快刷 + 启动 404/反代死连接透明重试 | §3.2 / §8.1 | 是 | ✅ 0.31（冷启动固定拉最近 7 天 + 并行 `/api/dates` + 顶部刷新指示 + 缓存 7 天裁剪 + 同日置顶锚点；`ProxyRetryInterceptor` 透明排空 `frps` HTML 404 死连接池；已配地址连不上时改显重试页不再踢回填地址表单） |
| 36 | 应用图标（可颂墨拓） | §2 | 是 | ✅ 0.32（自适应图标：拓印前景 + 纸底 `#F4EFE6` + 安卓 13 单色主题剪影；旧密度位图同步替换；模板 drawable 已删除。网页端同批换 favicon / apple-touch-icon / PWA manifest） |
| 37 | 26 项交互/布局集中修复（含用户确认：删选择照片副标题、详情不显示 `reasoning`） | §3 / §8 / §10 / §16 | 是 | ✅ 0.33（18 类 110 单测全过，`v0.33` 已发版） |
| 38 | 真机交互修复：IME `adjustResize` + 详情页全屏看图 + `PhotoPickerActivity` 模态滑入/滑出 | §8 / §8.4 / §8.5 | 是 | ✅ 0.34（18 类 110 单测全过，`v0.34` 已发版） |
## 15. 建议实施顺序

1. ✅ 0.1 搭环境与空壳（三 Tab、主题、Base URL、登录、OkHttp + cookie）。里程碑 A：能登录并拉到 /api/data-version。
2. ✅ 0.2 `domain/` 纯函数 + 单元测试 + DTO。
3. ✅ 0.2 日视图 + 餐卡 + 图片加载。里程碑 B：能看今天的记录。
4. ✅ 0.4 详情（删除、重新分析、决策）。
5. ✅ 0.5 设置页（体征 / BMR / Calo 窗口）+ 缺口展示（缺口在 0.2 就落到日视图了）。
6. ✅ 0.7 周、月视图（含日/周/月切换与月视图点日期跳转）。
7. ✅ 0.8 选择照片（相册多选 ≤10、按天分页、非食物照片仍可选并加角标）+ 本地上传（系统照片选择器，无 EXIF 时提示改期）。
8. ✅ 0.10 Calo（会话管理、步骤折叠、产物分流、统计卡、删除确认卡、聊天里的餐卡可进详情）。
9. ✅ 0.12 轮询刷新（§8.6）；剩收尾。（§8.8 的分享入口与小组件不在首期，别在这里排进去）
10. ✅ 0.13 交互体验优化：Tab 滑动转场、周/月左右滑动切页、餐卡长按菜单、P/C/F 配色、删日视图顶栏（§14 第 26–27 行）；✅ 0.14 修正转场方向；✅ 0.15 修详情重分析反馈（关表单 + 系统 Toast，§14 第 28 行）；✅ 0.16 修刷新后视口停在旧位置（记录页 + 选择照片页，§14 第 29 行）；✅ 0.25 选择照片页非食物照片恢复可选（§14 第 33 行）；✅ 0.26 相册改为显示全量照片（§14 第 34 行）；✅ 0.33 集中修复 26 项交互/布局问题（§14 第 37 行）；✅ 0.34 修 IME `adjustResize`、详情全屏看图与 `PhotoPickerActivity` 模态动效（§14 第 38 行）。首期之外还剩 §8.8（分享入口、桌面小组件）。

> 实际执行顺序与上面略有出入：0.3 先补了「下拉刷新 + 磁盘缓存」（用户反馈冷启动每次都重新加载才加的），排在第 3 步之后、第 4 步之前；
> 0.5 又回头补了 0.4 遗留的三处半成品（卡片 🤖 角标、设置页体征、使用中 401 回登录页）；
> 0.9 是补漏：§3.3 的**按接口分超时**之前一直没做（全用 20 s），重分析和批量加照片会在客户端超时、而服务端其实已经成功。
>
> **剩下的两步（8 轮询、9 收尾）可以在 Calo 之后再回头做**，它们是增强不是阻塞。
>
> **2026-10-16 起另开一项 M3 规范对齐工程**（不是重写）：审计结论、阶段划分、待办与已撤回的建议见 §16。

## 16. M3 规范对齐（进行中）

> 目标：按 Material Design 3 规范对齐客户端的**交互与动效**。**不是重写**——组件层本来就是 material3 组件（`NavigationBar` / `TopAppBar` / `Card` / `AlertDialog` / `ModalBottomSheet` / `SegmentedButton` / `PullToRefreshBox` / `DatePickerDialog`），动态取色已开，字体基本走 `Typography` 令牌（全项目只有 1 处硬编码字号）。差距集中在动效、导航层级语义、反馈层、令牌化与少数交互细节。

### 16.1 审计结论（按严重度）

| # | 面 | M3 要求 | 现状 | 位置 |
|---|---|---|---|---|
| 1 | 一级 Tab 切换转场 | 点底部导航项必须用 Top level（fade through） | ✅ **0.17 已修**：原先横向滑动（Lateral 的语汇），现为 fade through（旧页 90ms 淡出 → 新页延后 90ms 再 210ms 淡入）；`tabSlide` 与那个方向布尔已删除，别再往回改 | `MainScaffold.kt` 的 `topLevelFadeThrough()` |
| 2 | 导航栏图标 | 选中 filled、未选中 outlined，对比度 ≥3:1 | ✅ **2026-12-25 已修**：Filled/Outlined 双态（Calo 内联聊天气泡） | `MainScaffold.kt` 的 `Tab` 枚举 |
| 3 | 重复点当前 Tab | 应回到页面顶部 | ✅ **2026-12-25 已修**：`reselectTick` 触发回顶/回本周本月/回底 | 同上 |
| 4 | 详情页层级 | 卡片→详情属 Cross-activity / Forward-and-backward | ✅ **0.30 已改独立 `MealDetailActivity`**：彻底移除手写动画，交由 Android 系统 WM Shell 原生接管跨 Activity 预测性返回，自动匹配真机屏幕圆角与系统曲线（§8.4 / §16.4） | `MealDetailActivity.kt` / `MealDetailViewModel.kt` |
| 5 | 反馈层 | 瞬时反馈用 Snackbar | ✅ **0.24 已修**：详情变同窗口覆盖层后 `SnackbarHost` 压得住，Toast 分支删除并统一走 Snackbar | `RecordsTab.kt` |
| 6 | 语义色 | 颜色来自 color scheme / 令牌 | ✅ **2026-12-25 已修**：收敛到 `theme/Color.kt` 令牌（`DeficitGreen`/`OverRed`/`ChartBase`/`ChartIntake`/`LinkBlue`/`ConfidenceLow`），`ui/` 零硬编码 `Color(0x` | `theme/Color.kt` |
| 7 | 形状 | 圆角走 shape scale（4/8/12/16/28） | ✅ **2026-12-25 已修**：`InkcalShapes` 挂进 `MaterialTheme`，`ui/` 零硬编码 `RoundedCornerShape` | `theme/Theme.kt` |
| 8 | 动效 | 用官方动效令牌 | 待做（当前 `AnimatedContent` 走 M3 90+210ms fade through） | `MainScaffold.kt` |
| 9 | 自适应 | expanded 断点用 NavigationRail，底部导航栏只用于 compact/medium | 任何窗口尺寸都是底部导航栏 | 同上 |

**已拍板前提**：**只做深色界面，不做浅色**。`InkcalTheme` 已于 2026-12-25 锁定深色方案，双 Activity 的 `enableEdgeToEdge` 固定暗色系统栏。

### 16.2 阶段（每阶段独立验收）

每阶段完成后必须跑 `cd android && ./gradlew :app:testDebugUnitTest :app:assembleRelease`，真机由用户安装验证（agent 无法点真机），并同步本文 §14 / §15 与头部进度摘要。

1. 基建：锁定深色主题 + 接入 `MaterialTheme.motionScheme` 官方动效令牌 + 圆角收敛到 shapes 令牌 + 语义色令牌化
2. 导航层级与转场：一级 Tab 切换已改 Top level 过渡（0.17）；详情页预测性返回已做（0.24，同窗口覆盖层 + `PredictiveBackHandler`，**不走 Nav3 路由**，理由见 §16.4）。剩共享元素 / container transform
3. 导航栏细节：选中/未选中图标变体、重复点当前项回到顶部、明确并记录「切走是否保留各页状态」
4. 反馈层：`Toast` → Snackbar 载体；核对各处关闭/确认动作是否符合 M3
5. 组件结构：设置页组织方式、选择照片页语义
6. 触控与可用性：48dp 最小触控目标、`contentDescription` 覆盖
7. 自适应：窗口尺寸分级（compact / medium / expanded）+ NavigationRail
8. 收尾：文档 + 全量验收清单

### 16.3 待办：无障碍（留最后统一做）

- `PhotoCell` 等可选中元素改用 `selectable` / `toggleable` + `role`，让 TalkBack 读出「可选项 + 是否选中」。
- 选中态改**双通道**表达（颜色 + 图标/对勾）：M3 Selection 原文允许「对勾、复选框、surface 变色或组合」，我们现在只有一圈主色边框。
- 逐个核对交互元素的 48dp 最小触控目标。**0.17 已核**：详情页那个 40dp 是照片缩略图、不是按钮，它所在的行高 52dp、达标；其余待逐项核。

### 16.4 已复核并撤回的建议（别再提）

- **设置页改 `ListItem`**：该页是表单，`OutlinedTextField` 才是对的（理由见 §8.7）。
- **选择照片页「返回键先退出选择态」**：该页点击即选中、没有独立浏览态，M3 选择模式规则不适用（理由见 §8.5）。
- **加 `android:enableOnBackInvokedCallback="true"`**：**targetSdk ≥ 35 不需要**这个 flag（我们是 36），加了也没用。
- **在单 Activity 内用 Nav3 `predictivePopTransitionSpec` 或手写 `PredictiveBackHandler` 模拟跨页预测性返回**：0.18～0.29 整整 12 个版本先后试过 Nav3 单时间轴（0.18～0.23）与页面内覆盖层模拟（0.24、0.28～0.29），最终全部否决，改为 **0.30 独立 `MealDetailActivity` 交由系统 WM Shell 原生渲染**。教训：
  1. **Nav3 单条时间轴硬伤（0.18～0.23）**：`NavDisplay`（1.0.1）内部把跟手与提交绑在同一条 `SeekableTransitionState` 上，传参 `Int` 是 `swipeEdge`（不是 `progress`）；加 `fadeOut` 导致未松手先变透明，不加则退化成整屏硬推，且拿不到 `touchY` 与动态圆角。
  2. **单 Activity 手写覆盖层硬伤（0.24、0.28～0.29）**：0.24 踩过 `AnimatedVisibility` + `nullable?.let` 松手闪没、组成阶段读 `progress` 掉帧、`ComposePredictiveBackHandler.onBackCancelled()` 取消 `activeJob` 导致弹回失效；0.28～0.29 修完所有代码 bug 后依然逃不开「应用层硬编码圆角（28dp）匹配不上各机型大 R 角物理屏幕」和「手写淡出曲线比系统/ROM 原生惯性物理僵硬」两个本质落差。
  3. **真正的原生解法（0.30）**：把二级详情页做成独立 `MealDetailActivity`，**绝不注册任何 `BackHandler` / `PredictiveBackHandler`**，直接让 Android 系统 WM Shell 接管跨 Activity 预测性返回——物理圆角、曲线、视差、遮罩天然与当前设备系统完全一致，还省掉 400+ 行手写动画状态机。

### 16.5 平台事实（免得再查一遍）

- **预测性返回**：target 36 在 Android 16+ 默认开启，系统不再调用 `onBackPressed`、也不再派发 `KEYCODE_BACK`；项目里没有任何遗留返回 API。`NavDisplay` 原生支持——公开 API `defaultPredictivePopTransitionSpec()` 收手势进度，内部走 `androidx.navigationevent`。
- **共享元素**：`SharedTransitionLayout` 包住 `NavDisplay`，屏幕里用 `LocalNavAnimatedContentScope` 取 `AnimatedVisibilityScope`；Nav3 各版本都支持预测性返回（官方文档：Navigation with shared elements）。
- **过渡分槽**：`transitionSpec`（推进）、`popTransitionSpec`（后退）、`predictivePopTransitionSpec`（手势进度）。判据**不要**去认路由对象（0.13 的 `contentKey` 坑），用「栈深有没有变」区分 Tab 切换与推进层级。
- **动效令牌**：`material3 1.4.0` 的 `MaterialTheme(colorScheme, motionScheme, …)` 提供六种 spec——空间类 `defaultSpatialSpec` / `fastSpatialSpec` / `slowSpatialSpec`（Expressive 档是弹簧），效果类 `defaultEffectsSpec` / `fastEffectsSpec` / `slowEffectsSpec`；需要 opt-in。
