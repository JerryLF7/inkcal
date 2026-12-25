# inkcal · Agent 项目交接

> **接手原则**：先读本文，再读即将修改的模块；当本文与代码冲突时，以当前 git HEAD 和代码为准，并在同一工作单元内更新 `AGENTS.md`。不得沿用过期设计，也不得把交接文档维护留给下一位 agent。
>
> **写入判据**：只写**会改变下一位 agent 行为**的信息——约束与铁律（连同它为什么存在）、已拍板的决策（连同为什么这么定）、落点与验证方式。**不写变更日志**：哪一版改了什么、按什么顺序改的，属于 commit message 与各模块自己的版本记录（Android 见 `docs/android-app-spec.md` 头部与 §14）。落笔前自问一句：读者看完会不会做出不一样的事？不会就别写。**事故护栏必须连原因一起留**——不知道原因的人会把护栏当冗余优化掉。
>
> **用途**：本文是本仓库唯一的 Agent 规则与交接入口：当前真实状态、已拍板约束、运行方式、验证方式与下一步。它是常驻文档（多数 agent 整份读入，部分环境每轮注入），加长就是给每一次协作加税。
>
> **版本定位**：本文描述提交前的当前状态，**不是变更历史**；接手时先执行 `git log -1 --oneline` 和 `git status --short`，再以当前 HEAD 与代码为准。
>
> **工作区注意**：`web/ui/node_modules/` 是本地依赖目录、未跟踪，绝不能提交。不要 `git add .` / `git add -A`。`.env` 绝不能提交。

---

## 1. 项目是什么

inkcal 是本地优先的自动饮食热量记录器：用户只需拍食物照片，照片备份到 Immich/PhotoPrism 后，由定时任务处理并写入本地 SQLite。

```text
Immich / PhotoPrism
  -> SigLIP2（本机 CPU 食物过滤，非食物照片不出内网）
  -> Luna（视觉编排：同餐 / 新餐 / 跳过判断，只写照片关系说明）
  -> Gemini（数值专家：热量与 P/C/F，自带全摄入基准任务框架）
  -> data/inkcal.db（SQLite，WAL）
  -> Flask JSON API
       -> Web UI（web/，Vue）
       -> 原生 Android 客户端（android/，Kotlin + Compose）
```

**本仓库同时维护两个客户端**：Vue 网页版（`web/`）和原生 Android 客户端（`android/`，见 §3 与 `docs/android-app-spec.md`）。Android 侧**只调 Flask API，不共享 Python 或 Vue 代码**；改客户端前先读那份 spec。

核心价值是“零摩擦”：手机自动备份照片；cron 自动写记录；用户打开页面即可浏览和纠错。

### 绝对边界

- **日期与时区归属原则**：餐食记录的日历归属一律采用**照片拍摄地的当地日历日（Local Wall-clock Date）**，即 Exif 钟表时间与时区决定的当地日期（对应 `photo_time` 的前 10 位 `YYYY-MM-DD` / `substr(photo_time, 1, 10)`）。**禁止在 SQL 中使用 SQLite 内置的 `date(photo_time)`**，因其会隐式将带时区字符串转为 UTC 导致当地凌晨（00:00~08:00 HKT）照片日期倒退一天、从而引发 cron 无限重复处理（2026-09-14 凌晨事故：同一照片被重复处理 23 次）。无 Exif 时区或手动上传未带时区时回退至 HKT（并在 Web 端提供弹窗手动选择日期调整）；同餐时间间隔计算按绝对时刻对比。
- 写数据库必须经 `inkcal` CLI、`src/db.py` 的既有业务路径或已有 Flask API；不要用 SQLite shell 直接改数据。
- `asset_id` 是幂等键。删除 Immich 资产对应记录时要进入 `ignored_assets`，避免 cron 重新入库。
- 同餐组用 `records.merged_into` 表达：`NULL` = 主记录（一餐一卡），非 `NULL` = 附属照片行（指向主记录 asset_id）。两种形态：**状态延续**（同一食物吃前/吃后，Luna 一条 add 覆盖多张照片）从行数值清零，总值只在主行；**独立条目**（同餐不同食物分开拍，Luna 每张照片一条 add + `group_with` 关联）从行携带自己的数值。汇总永远对所有行直接求和（两种形态都正确），餐数只数主行。每张照片必有一行——update 决策覆盖的新照片也要落 0 值从行，否则 `already_processed` 查不到会导致 cron 无限重复处理（2026-08-29 事故：同一照片 6 小时被 update 35 次）。
- **跨批次状态延续（吃前/吃后 update，2026-09-16 规范）**：新照片为已有记录同一食物的新状态（如吃后残局）触发 `update` 时，必须同时将已有记录照片与新照片传入 `analyze_with_gemini`（`asset_ids=[<已有记录 asset_id>, <新照片 asset_id>]`），并在 `prompt_for_gemini` 中说明拍摄顺序与吃前/吃后关系，由 Gemini 联合对比评估实际摄入量；`image_getter` 遇到非当前批次 asset_id 自动从 DB 和照片源回溯原图。禁止单送吃后照片覆盖原记录（防 2026-09-15 事故：单送残局导致 1150 kcal 盒饭被错误覆盖成 450 kcal 残留量）。
- **视野重叠禁走独立条目（2026-09-24 规范，防意面双算事故）**：新照片画面**包含已有记录中出现过的食物**（局部特写 vs 上齐后的整桌合照、加菜全景拍到先前的菜）时，**严禁**判为形态 B 独立条目（`add + group_with` 单图送评会把重叠食物双算——2026-09-21 午餐意面被算两遍，1980 vs 实际 ~1400 kcal）。必须走 `update`：一条决策覆盖全部新照片，`asset_ids` 含已有记录 + 本批全部同餐照片联合送 Gemini，`prompt_for_gemini` 说明先后/包含关系并要求重复食物只算一次；本批同餐新照片全部落 0 值从行。形态 B 只允许画面互无重叠的照片各自成条。规则落在 `agent_contract.py::SYSTEM_PROMPT` 第 4 条，Gemini 侧去重纪律在 `agent_tools.py::_gemini_multi_image` task_frame 第 4 条。
- **组级重分析（2026-09-24 规范）**：`pipeline_ops.reanalyze_record` 一律先 `resolve_group_root` 再取 `get_group_rows`，把**组内全部照片**一起送 `CalorieAnalyzer.reanalyze`（接受单图或图列表）联合评估；联合结果写主行后，**组内从行的残留数值清零**（否则形态 B 旧值与新主行总值相加再度双算）。`reanalyze.md` 提示词注明多图为同一餐。回归：`scripts/test_group_reanalyze.py`（8 checks，隔离库 + mock Gemini，覆盖从行入参解析到组根、全组图联合、清零防双算）。
- SigLIP2 是隐私门槛；用户从相册明确选择照片或手动上传时，才可绕过食物过滤。`AGENT_ENABLED=1` 时绕过 SigLIP2 的照片仍进入 Luna（skip 契约保留），失败降级直送 Gemini；`AGENT_ENABLED=0` 时直送 Gemini。
- Gemini 只负责估算，不负责同餐关系；Luna 只负责视觉判断/编排，不应自己编造热量。
- Luna 写给 Gemini 的 `prompt_for_gemini` 只准描述照片关系（同餐/顺序/以哪张为准），禁止餐次结论、食物内容预判、纳入/排除决定（2026-08-31 晚餐案例：Luna 排除啤酒导致漏算）。食物内容与纳入范围由 Gemini 依照片自行判断。
- `analyze_with_gemini` 单张照片时不经 Luna 提示词：Gemini 收到 固定 task_frame（全摄入基准等）+ `analyze.md` + JSON 锚点，Luna 传入的任何文本被忽略。多张照片时 Luna 才必填 `prompt_for_gemini`（只写照片关系）。
- `analyze_with_gemini` 的份量估算规则由系统固定注入（`agent_tools.py::_gemini_multi_image` 的 task_frame）：全摄入基准（饮品一律计入）、拿不准时计入并降 confidence（宁可多算可纠错，不可漏算无感知）、非真实食物全零。该框架在 Luna 文本之前发送；不要把它合并回 prompt 或删除。
- **Gemini 输出标题化（2026-09-13 起）**：`meal` = 短标题（≤10 字餐型概括，如「中式外卖盒饭」，不堆菜品清单），`meal_detail` = 菜品明细与份量说明。两条 Gemini 路径（`prompts/analyze.md`、`agent_tools` 的 task_frame/format_anchor）与 `reanalyze.md` 都输出这两个字段；落库为 `records.meal_detail` 列，FTS 同时索引两列。**旧记录不回填**（meal 保持整句话、detail 为空，已拍板）。

---

## 2. 运行环境与常用命令

项目根目录：`/home/jerry/Coding/inkcal`

```bash
# 所有 Python 运行都用 venv，系统 Python 缺 pillow-heif/imagehash 等依赖
venv/bin/python main.py --help

# Web 服务**只**由用户级 systemd 单元管理 —— 不要手动 `python web/server.py`
# （理由与排查见 §8「运行时已知坑」第 2 条）
systemctl --user restart inkcal-web.service
systemctl --user status  inkcal-web.service

# 构建 Vue 前端；产物会写入 web/static/
npm --prefix web/ui run build

# Android 客户端（android/ 是独立 Gradle 根，与 web/ 平级）
cd android && ./gradlew :app:assembleRelease   # 产物 app/build/outputs/apk/release/app-release.apk
cd android && ./gradlew :app:testDebugUnitTest

# 现有回归与语法检查
PYTHONPATH=. venv/bin/python scripts/test_reasoning_effort.py
PYTHONPATH=. venv/bin/python scripts/test_model_fallback.py
PYTHONPATH=. venv/bin/python scripts/test_food_threshold.py
PYTHONPATH=. venv/bin/python scripts/test_contract_parse.py
PYTHONPATH=. venv/bin/python scripts/test_merge_groups.py
PYTHONPATH=. venv/bin/python scripts/test_lightbox_smoke.py
PYTHONPATH=. venv/bin/python scripts/test_legacy_path.py
PYTHONPATH=. venv/bin/python scripts/test_chat_smoke.py
venv/bin/python -m compileall -q main.py src web/server.py
git diff --check
```

- Web UI：根路由 `/` 直接提供 Vue 前端；`/app/` 重定向到 `/`。原旧版原生 JS UI 已彻底停用并移除。
- Flask 默认仅监听本机；通过 FRP/反向代理访问时，必须保留既有鉴权与可信代理逻辑。
- 若 5800 被占用，用 `fuser -k 5800/tcp`，不要依赖 `pkill -f web/server.py`。

### Vercel 说明

GitHub 推送后，Vercel 可能因发现 `web/ui/package.json` 与 Vite 自动发“可导入项目”通知。这**不代表已部署**，也不应在当前阶段导入：Vue UI 使用相对 `/api/*`，真实 API、SQLite、Immich/PhotoPrism 和模型凭据均在 NUC 的 Flask 服务上；单独部署静态页会失效并破坏 local-first 边界。

---

## 3. 代码地图

### Python 业务层

| 路径 | 职责 |
|---|---|
| `main.py` | CLI 入口：run/view/add/edit/search/stats/delete/label/replace/analyze/reanalyze/explain/events/merge 等；`_run_agent_batch` 负责 cron 侧 Luna 决策落地（含同餐分组与 update 幂等） |
| `src/db.py` | SQLite schema 与全部数据访问；WAL、FTS、records、审计、chat 表 |
| `src/immich_client.py` / `src/photoprism_client.py` | 照片源客户端与时间解析 |
| `src/food_detector.py` | SigLIP2 本地过滤（仅基础模型）；判定线由 `food_threshold()` / `grey_zone()` **每次调用现取**（读 `.env` 的 `FOOD_THRESHOLD`，默认 0.35），不是模块常量——改配置不用重启 |
| `src/env_file.py` | 仓库根 `.env` 的直读解析（`raw_env`）。长驻进程靠它做到「改配置不重启」（`load_dotenv()` 只在启动时快照一次）；`food_detector.food_threshold()` 与 `calorie_analyzer.get_reasoning_effort()` 共用，测试用 `DOTENV_PATH` 隔离生产 `.env` |
| `src/calorie_analyzer.py` | Gemini/OpenAI-compatible 视觉估算；推理强度由 `get_reasoning_effort()` 每次调用现取（读 `.env` 的 `GEMINI_REASONING_EFFORT`，默认 high），主模型失败可切 `GEMINI_FALLBACK_MODEL`，见 §7。单次请求超时 `REQUEST_TIMEOUT=180s`（SDK 默认 600s × 6 次尝试会把 run 锁一小时，期间 cron 全被单实例锁挡掉）；超时按可重试处理——`APITimeoutError` 的文案是 `Request timed out.`，只做 `"timeout" in msg` 匹配抓不到，等于静默丢结果 |
| `src/prompts/` | 提示词模板 `analyze.md` / `reanalyze.md` / `analyze_text.md`，`loader.py` 只做 `read_text`（2026-09-30 起无用户覆盖层、无内联兜底，文件缺失直接报错；改提示词就改仓库里的 `.md`） |
| `src/pipeline_ops.py` | CLI 和 Web 共用的强制分析/重新分析业务路径；`analyze_asset` 也是 cron 降级路径（`main._legacy_analyze_single`）的唯一实现，记录行组装统一走 `_build_record`（`main.append_log` 亦委托它），`analyzer=` 参数可复用 cron 的共享 Gemini 客户端 |
| `src/resolver.py` | CLI 记录指代解析：`--ref` / `--id` / `--last` / `--meal + --date` |

### Luna 批处理层

| 路径 | 职责 |
|---|---|
| `src/agent_contract.py` | 批处理 Decision 契约、工具 schema、系统提示；同文件还含聊天工具 schema 与提示 |
| `src/agent_tools.py` | MCP-ready 纯函数工具；批处理工具和聊天读/写工具 |
| `src/agent_harness.py` | 批处理的 OpenAI Responses API loop；唯一预期会随未来 fx/MCP 迁移替换的层 |

批处理 `session` 的意思只是**一次 `harness.run()` 的短命工作上下文**，不是用户聊天会话。它通过 `agent_decisions` 留审计，并在失败时降级旧的单图 Gemini 路径。

### 聊天后端

| 路径 / API | 状态与用途 |
|---|---|
| `src/chat_agent.py` | 已实现：Luna 长对话 loop、每轮从 SQLite 重建窗口并累积工具往返（**不发送 `previous_response_id`**）、重试、删除确认卡 |
| `chat_sessions` / `chat_messages` / `app_settings` | 已在 `src/db.py` 的幂等迁移中创建 |
| `GET/POST /api/chat/sessions` | 历史会话列表 / 创建会话 |
| `GET /api/chat/messages?session_id=` | 取某会话消息；不传则最新会话 |
| `POST /api/chat/send` | 同步发消息并得到 `reply`、`tool_log`、`session_id` |
| `GET/PUT /api/settings` | 当前仅 `chat_window`，范围 5–50，默认 20 |

聊天工具已具备：范围查记录、统计、全文搜索、读取 agent 决策、纯文本补录（`add_record`，经 Gemini 文本分析）、编辑记录、重新分析、请求删除确认。

**写权限规则**：`add_record`、`edit_record` 和 `reanalyze_record` 可直接执行，沿已有历史审计；删除工具只返回 `confirm_card`，真正删除必须由 UI 用户确认后调用既有 `DELETE /api/record`，以保留 ignored-assets 副作用。

### Web 与 Vue 前端

| 路径 | 职责 |
|---|---|
| `web/server.py` | Flask API、可选认证、图片代理、手动上传、相册选择、聊天 API；根路由 `/` 提供 Vue UI，`/app/` 重定向到 `/` |
| `web/ui/` | 新 Vue 3 + Vite 源码 |
| `web/ui/src/components/ChatPane.vue` | Calo 聊天主体：会话/消息状态、发送、输入框；三块子视图已拆出（2026-09-30）：`ToolSteps.vue`（过程层折叠步骤链，props: `tools`）、`ChatArtifact.vue`（产物层单个工具结果卡片，含分流规则 `recordsArtifactVisible` 与删除确认卡请求；props: `tool`/`msg`，emit `open`）、`SessionDrawer.vue`（历史会话抽屉，props: `sessions`/`currentId`，emit `close`/`create`/`select`）。会话状态仍全部由 ChatPane 持有 |
| `web/ui/public/` | Web 图标源：`favicon.ico` / `favicon-32.png` / `apple-touch-icon.png` / `icon-192.png` / `icon-512.png` / `site.webmanifest`（纸底 `#F4EFE6` 墨色可颂）。Vite 构建时原样复制到 `web/static/` 根目录，Flask 的 `static_url_path=""` 直接以 `/favicon.ico`、`/site.webmanifest` 提供；`web/ui/index.html` 的 `<link rel="icon|apple-touch-icon|manifest">` 与 `theme-color #171210` 必须与之对应。改图标只改 `web/ui/public/` 再构建，别只改 `web/static/` 里的副本 |
| `web/static/` | Vue 生产构建产物（`index.html` + `assets/` + `public/` 复制来的图标）；**需要与源码一同提交** |
| `docs/prototypes/two-tab-proto.html` | 已交付、已确认的 UI 原型；不要再重画 |

### Android 客户端（`android/`，2026-09-30 起）

| 路径 | 职责 |
|---|---|
| `android/` | 原生 Android 客户端，**独立 Gradle 根**（AGP 9.0.1 / Kotlin 2.3.20 / Compose BOM 2026.03.01 / Gradle 9.1.0 / Navigation 3），与 `web/` 平级；不共享 Python 或 Vue 代码，只调 Flask API |
| `docs/android-app-spec.md` | 客户端实现规格（API 契约、页面行为、验收清单）；改客户端前先读它，代码与文档冲突时以代码为准并回来改文档 |

当前状态（0.34，2026-12-25）：**首期功能已全部完成**，已完成深色主题锁定、语义色与圆角令牌化、底栏双态图标与 Tab 状态保留/重点击回顶、`PhotoPickerActivity` 独立模态页与无障碍选中语义、详情页点击全屏看图、`MainActivity` `adjustResize` IME 修复、记录/周/月/详情/Calo/设置交互修复与切服务器状态重置；后续仅剩大屏 `NavigationRail` 与 `motionScheme` 等收尾（详见 `docs/android-app-spec.md` §16）。已复核撤回的建议别再提：设置页改 `ListItem`、选择照片页「返回键先退选择态」、加 `enableOnBackInvokedCallback`、单 Activity 内手写/模拟跨页预测性返回。已拍板前提：**只做深色界面，不做浅色**（`InkcalTheme` 已锁定深色，`enableEdgeToEdge` 固定暗色系统栏）。

包名 `com.jerrylf.inkcal`；`domain/` 与 `data/` 共 18 个测试类、110 个 JVM 单测，`cd android && ./gradlew :app:testDebugUnitTest`。首期之外只剩 §8.8（分享入口、桌面小组件）。页面行为与逐版历史见 `docs/android-app-spec.md`（头部进度摘要、§8.x、§14 的逐项「进度」列）——客户端的权威记录在那边，本文不重复。三条容易被「优化」掉的护栏：① 判断记录页「用户有没有滚离顶部」只能看 `isScrollInProgress` 期间的位移，直接读 `firstVisibleItemIndex` 会把 LazyColumn 的重排误判成用户翻页，置顶锚点需同时含日期与首条记录 `assetId`（§8.1）；② 冷启动只拉并只落盘最近 7 天窗口且并行拉 `/api/dates`——若把历史翻过的 `earliestLoaded` 永久写盘并每次冷启动全量重拉，会滚成百 KB / 5 秒慢请求（2026-11-23 实测 73 天 147 KB）；③ `AppRepository.httpClient` 的 `ProxyRetryInterceptor` 仅对幂等 `GET` 在命中反代/FRP 半开死连接池吐出的 HTML `404`（Flask `/api/*` 绝不返回 HTML）或 `502/503/504` 时自动短退避重试，勿当冗余删掉，且 `SetupScreen` 在已保存地址却连接失败时必须显示重试页而非首启填地址表单（2026-11-25 实测）。

详情页是独立 **`MealDetailActivity`**（`MealDetailActivity.kt` + `ui/records/MealDetailViewModel.kt`，由记录页与 Calo 聊天页统一通过 `MealDetailActivity.newIntent(...)` 启动），**刻意不注册任何 `BackHandler` / `PredictiveBackHandler`**——这样 Android 系统 WindowManager Shell 会原生接管跨 Activity 预测性返回，自动匹配真机物理屏幕圆角、系统/ROM 惯性曲线与底页视差（0.18～0.29 在单 Activity 内先后试过 Nav3 `predictivePopTransitionSpec` 与 Compose 手写两阶段覆盖层，前者受限于单时间轴、后者无法匹配真机屏幕圆角且手感僵硬，已全部移除，详见 `docs/android-app-spec.md` §16.4）。三条护栏：① 严禁在 `MealDetailActivity` 中加返回拦截，否则系统跨 Activity 预测性返回立即失效；② `themes.xml` 的 `Theme.Inkcal` 必须继承深色 `android:Theme.Material.NoActionBar`，否则跨 Activity 切换首帧会闪白；③ 详情内慢写操作（重新分析 / 删整餐 / 单张移除）跑在 `AppContainer.appScope` 上以防离开页面取消请求，完成后靠 `dataSignal.bump()` 刷新首页、关页提示经 `AppContainer.globalMessages` 投递回首页 `SnackbarHost`。

Inset 约定（2026-10-03 修复顶栏空白后拍板；2026-12-25 补 IME 护栏）：① MainScaffold 的 Scaffold 已把状态栏 inset 消化进 innerPadding，页面内嵌的 TopAppBar 必须显式 `windowInsets = WindowInsets(0, 0, 0, 0)`，否则状态栏高度被垫两次、标题与列表之间出现大段空白；独立 Activity（`MealDetailActivity`、`PhotoPickerActivity`）不经 MainScaffold padding，其 TopAppBar 保留默认 inset。② `android:windowSoftInputMode="adjustResize"` **必须声明在 `<activity>` 上**（`<application>` 上会被系统静默忽略）：`MainActivity` 漏写时会退回默认 `adjustPan`，再叠加 Compose `imePadding()` 就会把顶栏顶出屏幕、并在输入框与键盘之间出现一整块键盘高度的黑洞（2026-12-25 真机实测）。

应用图标（2026-12-05 起）：可颂墨拓图标，纸底 `#F4EFE6` / 墨色 `#3A2A1F`。自适应图标 = `mipmap-*/ic_launcher_foreground.webp`（带拓印纹理、透明底）+ `mipmap-*/ic_launcher_monochrome.webp`（安卓 13 主题图标用的填实剪影）+ `values/ic_launcher_background` 纯色；可颂外接圆按安卓标准圆（108dp 画布 / 72dp 可见区 / 52dp 直径 ≈ 可见宽度 72.2%）居中。**旧的模板 `drawable/ic_launcher_foreground.xml` 与 `drawable/ic_launcher_background.xml` 已删除，别从 Android Studio 模板重新引回**（会把图标覆盖成绿色 Android 机器人）；`android/play-store/ic_launcher-playstore-512.png` 是上架商店用图。

**选择照片页展示全量照片，只有「已入库」的置灰**（2026-11-05 拍板）：`/api/album-photos` 不再过滤已处理照片，改为带 `processed` 字段返回该日全部照片（`ignored_assets` 仍隐藏——那是用户主动删除的决定）；客户端给 `processed` 的格子盖遮罩标「已入库」且不可选，其余一律正常可选、**不加任何角标**（`classified_non_food` 只在数据里保留，不在 UI 呈现）。两条理由一起记：① 相册残缺会让用户分不清「这天只拍了三张」和「另外几张被系统吃掉」，也看不出某张到底处理过没有；② SigLIP2 会误杀真餐（2026-11-04 麦当劳套餐照 0.286 < 0.35），「用户主动从相册选图」是唯一允许绕过本地过滤的补救通道（§1 绝对边界），任何置灰或「非食物」标记都会把这条通道关死。真实非食物仍由 Luna/Gemini 二次判定返回 `not_food`。

依赖版本的硬约束：AGP 9.0.1 的 compileSdk 上限是 36，**任何新增依赖都必须 `minCompileSdk <= 36`**，否则编译直接失败。已因此钉住 `okhttp = 5.4.0`（5.5.0 要 37）、`coil = 3.5.0`（3.6.x 要 37）。升级这类依赖前先确认不再受 compileSdk 限制，或同时升 AGP + compileSdk 到 37。

本机（NUC）构建环境的三个坑，已修好，不要改回去：

1. `services.gradle.org` 会 307 跳 GitHub，国内必超时。`android/gradle/wrapper/gradle-wrapper.properties` 的 `distributionUrl` 指腾讯镜像，文件 sha256 与官方一致（`distributionSha256Sum` 保留有效）。
2. `maven.google.com` 直连超时；`google()`（Gradle 实际走 `dl.google.com/dl/android/maven2`）可用，`android/settings.gradle.kts` 另加阿里云镜像加速 Maven Central 与 Gradle 插件门户。
3. 机器只有 JDK 21，而模板要求 JDK 17 工具链、foojay 又去 GitHub 拉包会失败。已删掉 foojay 插件，改用 `android/app/build.gradle.kts` 里的 `compilerOptions.jvmTarget = JVM_17`（JDK 21 编译，产出 Java 17 字节码）。同理，新增需要工具链的插件前先确认它不会触发自动下载。

签名与发布：

- keystore 在仓库外 `~/.android-keystore/inkcal-release.jks`（RSA 4096），口令在 `android/keystore.properties`（已 gitignore，绝不提交）。
- 没有 `keystore.properties` 时 release 自动退回 debug 签名，保证 `assembleRelease` 永远出可安装包。
- 发布用 `android/release.sh`：tag 取 `app/build.gradle.kts` 的 `versionName`（`v0.1`），asset 名带版本号（`inkcal-0.1.apk`），**release 不标 pre-release**——标了 GitHub 就不算 Latest release，仓库首页侧栏会退化成只显示 tag 数量而不是最新版本。固定入口用 GitHub 自带重定向 `https://github.com/JerryLF7/inkcal/releases/latest`。
- 发布前升版本：`versionName` 与 `versionCode` 一起升（`0.1/1` → `0.2/2`），tag 会自动跟着 `versionName` 走。
- **发版流程（按顺序，别跳步）**：
  1. 升 `android/app/build.gradle.kts` 的 `versionName` 与 `versionCode`——**两个一起升**（如 `0.10`→`0.11`、`11`→`12`），tag 由 `versionName` 推出
  2. 同步文档：`docs/android-app-spec.md` 的头部进度摘要、§14 进度列、§15 勾选，以及本文的「当前状态」
  3. 按文件名 `git add`（**不要 `git add .`**）并 commit
  4. **先 `git push`**，再发 release（原因见下条）
  5. `cd android && ./release.sh`
  6. 验证：`gh release view v<版本>` 看 asset；再匿名拉一次 `curl -sIL https://github.com/JerryLF7/inkcal/releases/download/v<版本>/inkcal-<版本>.apk`，应为 302 → 200
- **顺序：先 `git push` 代码，再发 release**。`gh release create` 把 tag 建在**远程**默认分支的 HEAD 上，本地没推送就发版，tag 会指向上一个提交（release 页面点进去是一份不含本次代码的树）。`release.sh` 开头会 fetch 后比对 `origin/master` 与 `HEAD`，不一致直接报错——这条护栏不能用 `@{u}` 写，没配上游时它会静默失效。
- **仓库已转 public（2026-10-02，为了配合 Obtainium 自动更新）**，所以 release 资源匿名可下：`curl -sIL https://github.com/JerryLF7/inkcal/releases/download/<tag>/inkcal-<version>.apk` 应返回 302 → 200。Obtainium 走的是匿名 `api.github.com/repos/JerryLF7/inkcal/releases/latest`，因此 release **必须保持非 prerelease**，否则它拿不到。验证也用 `gh release download <tag> -p inkcal-<version>.apk`。用户自己装 APK 测试，agent 无法点真机。
- 转 public 的副作用：仓库里的内网地址（`android/app/src/main/res/xml/network_security_config.xml`、`scripts/burn_sources/heytap_ui.py`、`main.py` 与 `.env.example` 的 Immich 默认地址）对外可见。已确认**历史里没有任何真密钥或数据**（`.env`/keystore/`data/` 从未提交，全历史扫 `AIza`/`ghp_`/`PRIVATE KEY` 零命中）。注意把 IP 从仓库删掉并不等于隐藏——它已经编译进 APK，而 APK 现在是匿名可下载的。
- **2026-10-02 做过一次历史重写**：用 `git filter-repo --replace-text <map> --replace-message <map>` 把四个真实地址（两个内网、一个 Tailscale、一个公网入口）在所有提交的内容**和提交信息**里替换成占位符，然后 force-push。**所有 2026-10-02 之前的 SHA 都变了**，旧克隆需要 `git fetch && git reset --hard origin/master`。重写前的完整镜像备份在 `~/inkcal-backup-before-scrub.git`（确认无碍后可删）。
- 教训：`--replace-text` **只改文件内容，不改提交信息**。第一次重写漏掉了两处写在 commit message 里的地址，靠全历史 `git log --format=%B` 扫描才发现。**以后写提交信息也不要贴真实地址或主机名**，否则下次清理要重写两遍。另外 `filter-repo` 会在 `.git/filter-repo/already_ran` 留标记，旧于一天再跑会弹交互确认，在无 TTY 环境会 EOF 退出——删掉该目录即可按全新运行。

明文 HTTP：Android 从 targetSdk 28 起默认禁明文。**这里不放地址白名单**——白名单要求把真实域名/IP 写进仓库和 APK，而 APK 是公开下载的，等于把内网拓扑一起发出去；而且 `network-security-config` 不支持网段，每换一次地址都得改代码重新发版（早期版本就是这么做的，用户因此撞过一次 `CLEARTEXT communication ... not permitted`）。当前 `android/app/src/main/res/xml/network_security_config.xml` 是 `cleartextTrafficPermitted="true"`，为的是兼容只有 HTTP 的自建服务；**服务器上了 HTTPS 之后应该把它改成 `false` 收紧**（改完要重新构建发版）。

---

## 4. 已拍板的产品与 UI 约束

### 一级导航是三个 Tab（2026-09-23 起）

- 全局三个 Tab：**记录**、**Calo**、**设置**（设置为体征参数与 Calo 窗口配置的唯一入口）。
- 支持底部 Tab 点击；左右滑动仅在 **记录 ↔ Calo** 之间生效，设置页不参与滑动。
- 默认落在哪一页尚未最终拍板；不要擅自把任一页设为永久默认。

### PC 布局（≥1024px，已拍板）

- 桌面宽度下不用双 Tab 滑动：三栏结构——**左侧常驻导航栏（约 264px：品牌、「选择照片」、日/周切换、常驻月历、今日/本周快捷键）+ 记录浏览主区 + Luna 右侧栏**（约 400px，默认展开，可折叠，折叠后右缘留唤出把手）。底部 Tab bar 与滑动手势在桌面端禁用。
- **布局实现关键**：`.app` 基础样式是手机端的纵向 flex；桌面端靠 `.app.desktop { flex-direction: row }` 转为横向三栏。给 `.app` 加任何新的直接子元素时必须检查主轴方向，否则会像 nav-rail 初版那样横插在页面顶部、把主区挤到下半屏。
- **月视图在桌面端不作为主区页面**：月历常驻左栏（`MonthView` 的 `compact` 模式，格子保持正方形 `aspect-ratio: 1`，圆环与日期数字绝对对齐居中），点日期跳主区日视图；PC 端主区只有日/周两视图，双列卡片。手机端（<1024px）仍保留日/周/月三视图。
- 主区内容在超宽屏下限宽（约 1080px）居中。
- 手机布局（<1024px）行为完全不变；断点判断在 `web/ui/src/App.vue` 的 `matchMedia('(min-width: 1024px)')`。

### 记录 Tab

- 日视图：最新记录在顶部，向下无限加载更早记录；**每日内卡片也按 `photo_time` 倒序**（`DayView.groupRecords` / `WeekView.timeline` 内排序， tie-break 用 `asset_id`）；日期吸顶分隔线（`.date-sep`）左侧显示日期/星期，右侧显示当天**总摄入热量与 P/C/F 宏营养素**（超过每日目标变红；今天也显示作为当日汇总锚点）；顶栏显示当前浏览日期。
- 周视图：柱状图 + 餐食时间轴；可前后切换周，未来周禁用；暴露 `resetToCurrentWeek()` 供左栏「本周」快捷键回当前周。
- 月视图：日期格显示每日热量占目标的圆环（有记录的日期数字加粗提亮），点击跳回日时间轴；圆环与数字绝对居中对齐（`svg.ring` 中心对齐 + `.num` 行高修正），不使用额外色点标记（已验证冗余）。
- 顶栏/左栏的 **选择照片** 必须保留两条既有路径：Immich/PhotoPrism 相册未处理照片与本地上传（Vue 端为 `PhotoPicker.vue`）。
- 记录卡使用 `P / C / F` 字母，而非“蛋白/碳水/脂肪”的中文文字提示，以保持旧版表达。
- 卡片缩略图为 **96px**（Immich `size=thumbnail` 250px 足够清晰，不要换更大尺寸）；卡片 padding 12px。
- PC 端日/周时间轴卡片为**双列网格、固定列宽**；主标题（`meal`）超长时折行显示（`MealCard` 的 `meal-name` 为 `white-space: normal` + `word-break: break-word`），不做省略号截断。
- 卡片标题区为**主标题 + 副标题**两级：`meal-name`（15px 粗）+ `meal-detail`（12px 灰，**最多 2 行 `-webkit-line-clamp` 省略**，已拍板；完整明细在 lightbox 全文展示）。旧记录无副标题时不渲染该行。lightbox 主记录明细全文展示（`.lb-meal-detail`），形态 B 分行各带 2 行省略的 `.row-detail`。
- `MealCard` 与 `MealLightbox` 是可复用组件；卡片点击任意区域（含缩略图图片区域）均可唤出详情；lightbox 已可展示 AI 决策审计和执行两步删除确认；lightbox 右上角关闭按钮为 SVG 细线 X + 圆形幽灵按钮样式（与 `.chat-plus` 同一视觉语言），不要退回裸文本 `✕`。
- 已决定：**不在时间轴显示 SigLIP2/Luna 判为非食物的 skip 照片**。`/api/skipped` 可以为未来纠错留着，但不是一期 UI。

### Calo Tab

前端 Tab 与助手形象正式确定为 **Calo**（取自 inkcal / calor，后半截 Cal 的演化），后端系统提示对应更新为「你是 inkcal 的饮食助手 Calo」。
`web/ui/src/components/ChatPane.vue` 完整接通聊天后端：

- 默认恢复最新聊天 session（优先从 `localStorage` 读取用户停留的会话，回退到后端有实际消息的最新 session）；支持历史抽屉选择与惰性手动新建（点 `＋` 时仅清空前端状态，首条消息发送时才真正落库，避免空 session 占位与刷新空白）。
- 渲染普通消息（支持完整 Markdown 解析与排版）、摄入汇总统计卡（`get_intake_stats`）、餐记录 artifact（`MealCard` 结构化展示，可点击直接唤出 `MealLightbox`）、工具执行状态、安全删除确认卡。
- **工具过程折叠 + 产物分流（2026-09-19 已拍板，参考 LobeHub/Pi 的成熟 Harness 展示契约）**：一轮回复必须把「过程」与「产物」分层，不允许把每一次工具调用都平铺成大卡片。
  - **过程层**：所有工具调用聚拢进一个默认折叠的步骤条（`已执行 N 步操作 ▾`）；展开后每步显示 `✓` + **步骤标题**，标题优先取模型写入的 `args.intent`，历史消息缺 `intent` 时按工具名 + 关键参数兜底（如`查询餐食记录 (09-17)`）；单步可再展开查看**参数**与**结果摘要**（展示时剔除 `intent` 键，避免重复）。
  - **产物层**：只有最终产物单独渲染卡片——`add_record` / `edit_record` / `reanalyze_record` / `request_delete_record` **始终**展示；`get_intake_stats` 本身就是答案，**始终**展示；`get_records_in_range` / `search_meals` 的结果卡片**仅在本轮没有写操作时**展示，否则视为内部消歧/份量参考步骤，只留在折叠链里。
  - 反例（本规范要解决的问题）：用户说「记一根玉米，分量和昨天差不多」时 Calo 会查今天（查重）和昨天（取份量参考），此前这两次查询各自抛出全部历史卡片，加上新增卡片一次弹三张；现在只剩一张新增产物卡。
- **工具意图契约（intent 参数）**：`CHAT_TOOL_SCHEMAS` 的 8 个工具都必须声明可选 `intent` 参数（中文 5–15 字，写明"为什么调用这次工具"），`CHAT_SYSTEM_PROMPT` 强制要求模型填写。**必须是可选而非必填**——模型偶尔省略时前端走兜底标题，不能让调用直接失败。工具实现按需取参，多余键天然被忽略。回归由 `scripts/test_chat_smoke.py` 第 10/11 项覆盖。
  - **实测结论（2026-09-19，隔离库跑真实 Luna 网关，5 类场景 8 次调用）**：intent 填写率 **8/8 = 100%**，且书写质量达成设计目标——写的是"为什么"而非函数名转译，例如`查询今晚餐食确认是否重复`、`查询昨日玉米作为份量参考`、`补记今晚水煮玉米`、`按剩饭情况重估午餐`。
  - 实测注意：模型在"找某食物历史记录"时会**随机**选 `search_meals`（按关键词）或 `get_records_in_range`（按日期），两者都合理，前端分流规则对二者一视同仁，不要假设只会走其中一个。
- 可通过自然语言查、改、重分析饮食记录；支持纯文本记账（`add_record`：没拍照时通过文字补录零食/加餐，由 Gemini 统一以 `src/prompts/analyze_text.md` 模板进行全摄入基准估算并落库为 `manual-` 记录，由模型自主决定生成 1~3 个匹配食物组合的 Emoji 如 ☕🥐 或 🍔🍟🥤 代替无图时的空餐盘展示，前端按字符数自适应字号居中排版）；写操作完成后自动触发 `touch()` 联动更新时间轴。
- **意图消歧原则（防重记误增）**：当用户表述指向某具体餐次或包含细节修正（如“今晚的...”、“一共15个”、“其实是玉米猪肉馅”、“没算米饭”）时，Calo 必须先调用 `get_records_in_range` 查询已有记录；若已存在对应记录，严禁调用 `add_record`（避免同一餐重复入库导致热量双倍计算），必须优先调用 `reanalyze_record` 让 Gemini 结合原图与修正说明更新原记录。
- PC 布局与盒模型：全局配置 `box-sizing: border-box`，彻底解决时间轴右侧 padding 撑大导致第二列卡片及吸顶日期汇总被 Calo 侧栏遮挡的问题。全局轻提示 Toast 补齐 `position: fixed; left: 50%; transform: translateX(-50%)` 及高层级圆角样式，脱离 `.app.desktop` 横向 flex 流，彻底解决桌面端轻提示被挤到屏幕最右上角贴边的问题。
- 删除安全契约：`request_delete_record` 的 `confirm_card` 真实渲染为二次确认卡；只有用户显式点击「确认删除」后才调用既有 `DELETE /api/record`，取消仅关闭卡片。**严禁让模型或前端直接绕过确认删除。**
- 聊天设置：上下文滑动窗口（5～50 轮）已迁移至**「设置」Tab**（`SettingsPane.vue`，经 `/api/settings` 读写）；Calo 顶部原设置齿轮按钮与弹窗已删除，勿加回。
- 操作栏视觉对齐：Calo 顶部操作栏（历史会话、新建会话、侧栏折叠）采用统一 16x16 细线矢量 SVG 图标（历史会话采用标准时钟回滚 History 图标，杜绝 Unicode 字符引起的类饼图歧义与 Emoji 混排导致的基线上下错位）。
- 工具层数据流：`_record_brief` 与 `_group_brief` 补充 `thumbnail_url` 与 `replacement_image`，使聊天 artifact 能够直接渲染缩略图。
- 回归测试：`scripts/test_chat_smoke.py`。
- 一期不做聊天传图（未来可从 `+` 入口扩展）。

---

## 5. 聊天 session 与缓存模型

聊天 session 和批处理 session 必须严格分离：

```text
批处理 run：短命；用于判断一批新照片；状态审计到 agent_decisions
聊天 session：跨天；用户可手动新建；消息持久化到 chat_sessions/chat_messages
```

- 每个目前的 `chat_sessions` 行是一条会话线程；未来真出现并行主题需求后再引入 `conversation_id`。
- **当前 endpoint 不支持 `previous_response_id`**：`LUNA_BASE_URL` 指向的网关接受该参数但**静默忽略**（返回 200、不回填字段、上下文完全不传递）。实测：带 `previous_response_id` 问上一轮内容，`input_tokens=21`（只有当轮那句），答不出；全量重发则正确。因此代码**已停止发送它**，改为每轮重发累积历史（`agent_harness.py` 与 `chat_agent.py`）。
- **工具往返必须回放 `function_call` 项本身，再接 `function_call_output`**。只发 output 会被上游 400 拒绝：`No tool call found for function call output with call_id ...`。没有 `previous_response_id` 时这是硬要求，不是优化（实测 r2 回放→200，r3 只发 output→400）。
- 前缀缓存仍然有效，**且包含图片**：稳定的 `[长 system + 内联图片]` 前缀从第二轮起约 99.9% 命中，历史增长时前缀命中数保持稳定，只按新增尾巴计费。实测 3728 token 中命中 3725（图片占 922 token，全部命中）。硬约束：**前缀须超过约 1024 token**，否则 `cached_tokens=0`（929 token 的前缀实测两遍均为 0）。
- 窗口采用无摘要滑动方式，默认 20 轮，`chat_window` 可调。业务事实必须通过工具查 SQLite，不依赖语言模型记忆。
- **换 endpoint 时必须先验证这两点**（`previous_response_id` 是否真的传递上下文、图片是否进缓存），否则表现为静默失忆或批处理静默降级回 Gemini，不会报错。

---

## 6. 模块级约定与后续任务

### 同餐组 UI（§4 之外的补充契约）

- 卡片 `×N` 角标 + lightbox 画廊 + **每张照片分行明细**（用户明确要求明细，不是只做组级信息）。
- **photos[] 契约**：条目含 `asset_id / thumbnail_url / photo_time / meal / meal_detail / calories / protein_g / carbs_g / fat_g`，**刻意不含 confidence**（组级置信度在主记录上，逐照片无可操作场景）。
- **形态 A 的从行在 UI 上显示「已并入整餐估算」**（判据：非主行且数值全零），**绝不显示 0 kcal**——防 8-29 式误读。形态 B 的从行带自己的 meal/数值，**行合计 = 组头**（`db.group_meals` 自动累加数值并拼接餐名，如「主食 + 饮品/甜点」）。
- **双删除入口互不干扰**：行内 ✕ 两步确认（`mode:"photo"`）与「删除整餐」两步确认（`mode:"meal"`）各有独立武装态。单张移除后**原地重拉**——`DELETE /api/record` 的 photo 分支响应带 `promoted` 字段，删主行时前端按新主行锚点重拉 `/api/records?date=`；形态 A 删主行、0 值从行晋升时 toast 提示需要重估。
- **Lightbox 重分析入口**：`notes` 必填（与 API 的 400 契约一致），走 `POST /api/reanalyze`（组级联合重估，后端自解析组根）；成功后必须 `refreshGroup(promoted, successMsg)` 原地重拉——形态 B 的从行会被清零，photos 显示不能只用响应体替换 rec。纯文本补录（全组无图）隐藏入口（`canReanalyze`，后端恒 502）。表单打开时解除删除武装态互斥。
- **桌面端（≥1024px）lightbox 为左图右栏**（图区自适应 + 右栏固定 400px 独立滚动），`@media` 内只翻转 `.lb-inner` 主轴方向，不给 `.lightbox` 加新直接子元素。手机端维持纵向布局 + 主图左右滑动切换（40px 阈值）+ ←/→/Esc 键盘导航。
- AI 决策区块的匹配范围是**组内全部 asset_id**（含 target_asset_id）。
- 回归 `scripts/test_lightbox_smoke.py`（隔离库，覆盖 photos 字段 / 形态 B 组头累加与餐名拼接 / 删从行 / 晋升 / 整餐删 / 404，另含重分析的 4 个参数校验）。注意它预置 `INKCAL_USER=""` 空串，防 `.env` 被 load_dotenv 注入鉴权变量。

### 每日消耗（Burn）与热量缺口

**公式：TDEE = BMR + active_kcal，缺口 = TDEE − 摄入。** 前端三级降级链集中在 `tdeeOf()` / `deficitOf()`（`web/ui/src/utils/format.js`）：

- 有 BMR + 当天 burn 行 → BMR + active_kcal（正式口径）；有 BMR 但当天 burn 未同步 → 仅 BMR（偏保守，历史日期的常态）；未填体征 → 固定 2500（`DAILY_TARGET_KCAL` 已降级为纯兜底常量，不再是正式基准）。**日/周/月视图的「超标变红」阈值一律走 TDEE，不走 2500。**
- **数据面**：`daily_burn` 表（date 主键）；CLI `inkcal burn [--date --kcal --steps --source --json]`；`GET/PUT/POST /api/burn`，且 `/api/records`、`/api/today` 同级返回 `burn`、`/api/week` 返回 `burns`；`get_data_version` 指纹含消耗更新时间戳。回归 `scripts/test_daily_burn.py`。
- **BMR**：体征存 `app_settings`，`db.compute_bmr()` 用 Mifflin-St Jeor（男 +5 / 女 −161，年龄按 HKT 当日动态算）。`PUT /api/settings` 校验范围（身高 50–260、体重 20–300、gender ∈ male/female、日期走 `_valid_date`）且**只更新请求中出现的键**（部分更新不得 KeyError）；GET 返回体征 + `bmr`。客户端侧 `store.bmr` 全局缓存，`App.vue` onMounted 拉一次，设置页保存后直接写缓存并 `touch()` 联动全部视图。
- **各视图口径（已拍板）**：日视图吸顶分隔线带缺口 chip（绿「缺口 N」/ 红「超 N」，悬停 title 显示当日 TDEE），**今天**加 `~` 前缀 + 弱化 + title 注明「截至目前」半天数据（照显不隐藏）。周视图为**双层柱状图**（底层灰柱 = 当日 TDEE，上层窄柱 = 摄入，摄入超过 TDEE 变红），汇总写「本周已记录 N 天 · 日均 X kcal · 累计缺口/盈余 Z kcal」，**累计缺口只统计有记录的天**（未记录视为漏记，避免 0 摄入虚增缺口；不换算体重）。月视图圆环分母 = 当日 TDEE，**二值缺口语义**：绿 = 有缺口、红 = 超消耗，数字保持中性白（颜色只由圆环承载，避免双语义打架）。
- 已知口径：无 burn 数据的历史日期按**仅 BMR** 算，绿红判定偏严格属真实反映；手表历史数据回溯同步未做（需要时另议）。
- **Cron 同步**：`0 8-23 * * *` 抓今天每小时增量；`0 1 * * *` 跑 `scripts/burn_sources/heytap_ui.py --yesterday` 回溯昨日终值锁定收口；两者都直写 `inkcal burn`，日志 `~/heytap-pull.log`（保留 `~/heytap-pull.py` 软链接兼容旧调用）。**这条链路会静默失败**：adb server 卡成 `unauthorized` 时每小时都报 `ERR: 首页拉不起来` 而没有任何通知（2026-10 断更 4 天无人察觉）——怀疑断更先看日志尾部；脚本里的 `ensure_adb()`（检测 → `adb kill-server` → 重连）就是为此加的，不要当冗余删掉（注意它重启的是整机 adb server，会打断当时正在用 adb 的其他任务）。库内 `daily_burn.updated_at` 存的是 **UTC**（`datetime('now')`），核对时间别当成 HKT。
- **adb 串口不进仓库**：脚本从 `REDROID_SERIAL` 环境变量读（默认 `127.0.0.1:5555`），真实地址写在 crontab 行首的 `REDROID_SERIAL=host:port`。仓库是公开的，写死地址等于公开内网拓扑。注意 redroid 的 5555 只发布在 LAN 地址上（回环连不上），所以必须显式传值。
- **redroid 资产全部在 `~/Docker/redroid/`**（compose 与 `.env`、`data/` 登录态与 adb_keys（`~/rd` 软链兼容）、`apk/`、`apktool-work/`、`scripts/`、`build/`），镜像 `redroid:14.0.0_heytap` 已 `docker commit` 固化。日常：`~/.local/bin/docker-compose -f ~/Docker/redroid/docker-compose.yml up -d` 之后**必须跑 `scripts/post-start.sh`**（binder 权限 + bind-ro 运行时伪装；compose 没有 post-start 钩子，漏跑则欢太健康重新弹 root 框）。该步骤现已由 `redroid-post-start.service` 在开机时自动执行；手动 restart 容器后需 `sudo systemctl restart redroid-post-start` 补一次。详见该目录 `README.md`；宿主机侧 binder 配置与 2026-10 整机卡死故障的完整复盘见 [`docs/incidents/2026-10-26-redroid-host-freeze.md`](./docs/incidents/2026-10-26-redroid-host-freeze.md)。

### 后续任务

- 主动确认队列：`/api/data-version` 已有 `pending: 0` 占位；在设计确认前不要自造 schema。
- Lightbox 内部能力扩展：宏营养素手动编辑。
- SSE：后端当前刻意是非流式，因为 relay SSE 能力未验证。先完成可靠同步模式，再决定流式和降级策略。
- 跨零点组审计聚合；C 类历史数据（同分钟聚类）的处理方式仍没讨论过。
- 聊天传图、同餐分组缩略图可视化、时间轴 skip 卡均不在一期。

---

## 7. 数据、安全与常见坑

### 数据表

- `records`：餐记录；`merged_into` 列表达同餐组（NULL=主记录，非空=附属照片行，详见 §1 绝对边界）；`meal` 为短标题、`meal_detail` 为菜品明细（2026-09-13 起，旧记录 detail 为空、不回填）；`emoji` 为纯文本/手动补录的食物专属图标（由 Gemini 智能生成 1~3 个匹配食物组合的 Emoji，无图时展示代替默认空餐盘，前端自适应字号居中）。
- `daily_burn`：每日卡路里消耗与步数（date 主键、active_kcal、steps、source，2026-09-23 规范）；由 redroid 无头 Android 同步或 CLI/API 录入。
- `records_fts`：标题 + 明细两列全文检索（meal / meal_detail）。
- `reanalysis_history`：重分析和手动编辑前的旧值。
- `ignored_assets`：删除后永远跳过的照片。
- `classified_non_food`：SigLIP2/Gemini 非食物判定，含 `decided_by`。
- `agent_decisions`：Luna 批处理的 add/update/skip 决策审计，含 `group_with`（形态 B 入组目标）。
- `pipeline_events`：运行事件。
- `chat_sessions`、`chat_messages`、`app_settings`：聊天层。

### 选型与设计沿革

- **分类器**：最初用 moondream（~2s/张、误判多），换成 `prithivMLmods/Food-or-Not-SigLIP2`（CPU ~0.3s/张）。教训：特定分类任务用专门训练的模型，不用通用模型。
- **LLM 兜底拒绝列表**：SigLIP2 之后仍会漏进截图、菜单、海报、包装。`prompts/analyze.md` 直接列出要拒绝的场景（比抽象描述有效，也比调阈值有效），Gemini 返回 `not real food` 即跳过。但**真实餐食照片里同时出现包装袋、餐盘垫纸、收据或餐具不算非食物**——2026-11-20 gpt-6.2-sol 把麦当劳托盘照整张判成「包装照」，该边界已写进 `analyze.md` 与 `agent_tools` 的 task_frame；删掉会让备用模型静默漏记真餐。
- **替换图片的 pHash 匹配**（`ImmichClient`）：上传图一定来自 Immich，不落本地。取上传图 EXIF 时间 ±5 分钟窗口搜 Immich，`imagehash.phash` 汉明距离 ≤2 提前确认，阈值内取最优；PhotoPrism 无此 API，`web/server.py` 对其仍是 TODO。
- **多源相册**：`SOURCE=immich,photoprism`，`_resolve_sources()` 由 `main.py` 与 `server.py` 共用；每个 source 独立跑完整管线、错误互不影响；`asset_id` 同时容纳 Immich UUID 与 PhotoPrism UID，格式不同天然不冲突。`PhotoPrismClient` 的 `get_date_assets` / `download_thumbnail` / `download_original` / `close` 签名与 `ImmichClient` 对齐，两者可互换。
  PhotoPrism 与 Immich 差异：认证 `Authorization: Bearer` vs `x-api-key`；缩略图 key 为文件 SHA1 `hash`（token 取自搜索响应 `X-Preview-Token`）vs `asset_id`；`TakenAtLocal` 尾部 `Z` 只是格式占位，真实时区取 `TimeZone` 字段（IANA 名）。
- **选择照片弹窗的取舍**：用户主动选图 = 已确认是食物，故跳过 SigLIP2；`POST /api/analyze-album-photo` 在调 Gemini **之前**再查一次 `get_record_by_asset_id`，已存在返回 409（弹窗打开期间 cron 可能已处理同一张）。分页用 `cursor=YYYY-MM-DD&days=7`，每天对每个源单独查询，局域网延迟可接受。
- **Gemini 调用韧性**：`CalorieAnalyzer` `MAX_RETRIES=5`、`RETRY_BACKOFF=2`（2/4/8/16/32s 指数退避），`response_format=json_object` 强制结构化输出，解析失败返回零值而不阻塞管线（零值会被契约层映射为 skip）。
- **Gemini 推理强度（2026-10-15 实测；可用 `GEMINI_REASONING_EFFORT` 调档）**：由 `src/calorie_analyzer.py::get_reasoning_effort()` **每次调用现取**（与 `FOOD_THRESHOLD` 同一套机制：`.env` 文件 > 环境变量 > 默认值，改完不用重启；cron 每次 run 都是新进程），并统一由 `CalorieAnalyzer._complete()` 传入；`analyze` / `reanalyze` / `analyze_text` 与 `agent_tools` 多图路径都必须走它（直接调 `_client.chat.completions.create` 会同时绕过推理强度与备用模型）。可选档位 `none` / `minimal` / `low` / `medium` / `high`（大小写不敏感），默认 `high`，非法值回退 `high` 并告警。回归：`scripts/test_reasoning_effort.py`（25 checks，含源码级检查）。
- **Gemini 备用模型（2026-11-20 事故）**：`GEMINI_FALLBACK_MODEL` 配置后主模型 429/5xx 时自动切备用模型；`GEMINI_FALLBACK_API_KEY` / `GEMINI_FALLBACK_BASE_URL` 可选，默认复用主模型的 key/base_url。有备用模型时主模型只试 2 次（约 6s）就切走，备用模型仍按完整 `MAX_RETRIES` 重试；留空 = 不启用。切备用时超过 1.5MB 的图会先缩到 ≤2048px（4MB 原图在 gpt-6.2-sol 上会间歇 400「unsupported image」或声称没收到照片）。**图片 data URL 必须带 `data:` 前缀**：`_gemini_multi_image` 曾写成 `image/jpeg;base64,...`，Gemini 路由容忍、OpenAI 路由直接 400——这是备用模型「看不到图」的根因。事故原因：`GEMINI_MODEL=gemini-4-argon` 整组饱和一整天，主模型失败被 Luna 按契约写成 skip，照片进 `classified_non_food` 后 cron 永久忽略（`load_ignored()` 只认库里不再重试）。回归：`scripts/test_model_fallback.py`（48 checks，含默认复用 key/base_url、切模型时机、三条分析路径、大图压缩、data: 前缀、思考块剥离与「失败≠非食物」）。
  **探测结论（不要重复试验）**：网关只认 OpenAI 的 `reasoning_effort`；`extra_body` 里的 `reasoning.effort`、`reasoning.max_tokens`、`thinking_level`、`thinking_config.thinking_level`、`thinking_budget`、`thinking.budget_tokens`、`thinkingConfig.thinkingBudget`、`generationConfig.thinkingConfig` **全部被静默丢弃**。网关对未知字段（连乱填的 key）返回 200 不报错，`reasoning_effort` 传非法值也不 400（静默按高档跑），所以**只能靠 `usage.completion_tokens_details.reasoning_tokens` 做行为判别**——写错档位的代价是白烧一倍以上思考量且毫无报错，这正是代码要做白名单校验的原因。
  **档位实测**：`none`/`minimal`/`low` → 思考归零；`medium` ≈ 不传参数的网关默认；`high` ≈ 2.2 倍。真实餐照（四菜一饭盒饭，入库 1040 kcal）：默认档 17–28s / reasoning 780–810（confidence 多为 medium），`high` 30–36s / reasoning 1470–2240（出现过 confidence high）；三图同餐组 `high` 32s / reasoning 2781；纯文本 `high` 14.5s。**代价≈每次调用 +10s**，换的是入库数值的估算稳定性。
- **Flask session 丢失（已踩过）**：`app.secret_key` 若每次重启随机生成，旧 cookie 全部失效、反复要求重新登录。必须固定 `INKCAL_SECRET`。
- **FRP / 慢网**：卡片缩略图用 Immich `size=thumbnail`（~7KB）而非 `preview`（~157KB），灯箱才用 preview；Vue 端保留请求序号防旧响应覆盖、图片失败重试一次的防御。
- **设计原则**：隐私优先（分类器本地、非食物照片不出内网）；幂等（`asset_id`）；渐进增强（CLI 为底、Web 为锦上添花）；存储走标准库 `sqlite3`、零额外依赖。

### 部署与环境变量

- 安装：`setup.sh` 创建 `~/.local/bin/inkcal` wrapper（调 venv Python）并幂等添加 cron `*/10 * * * * inkcal run`。burn 同步 cron 见 §6「每日消耗（Burn）与热量缺口」。
- 环境变量放仓库根 `.env`，以 `.env.example` 为唯一清单（含 `SOURCE`、`PHOTOPRISM_*`、`LUNA_*`、`AGENT_ENABLED`、`AGENT_BATCH_SIZE`、`INKCAL_DEBUG`、`INKCAL_DB`）；新增变量必须同步写入该文件。`INKCAL_DB` 供测试隔离数据库路径。

### Agent 批处理关键规则

- 同批照片可按内容分组；对**已有记录**判同餐时，时间/日期是硬约束。
- 手动路径与 cron 路径共用 `AgentHarness` 与契约层；`SYSTEM_PROMPT` 不再假设照片经过 SigLIP2 过滤（手动照片未经预筛，非真实食物由 Luna 判断）。改动 prompt 时保持这一点。
- 前一天记录只能为跨零点连续进食提供上下文；正常时段即使同款食物也必须是新餐，不能跨天 update 合并。
- Gemini **成功返回**全零、`not real food` 或 `unknown` 时，契约层强制映射为 skip。但**模型调用失败 ≠ 非食物**（2026-11-21 午餐事故）：`analyze_with_gemini` 无可用估算时必须返回 `ok:false`，`AgentHarness` 丢弃「因失败才写」的 skip 决策让照片保持 pending，`main._legacy_analyze_single` 的 `analysis_failed` 分支**不得**再写 `classified_non_food`（那等于永久忽略，cron 不会重试）。只有 `not_food` 才进自动非食物缓存。
- Gemini 输出可能夹 markdown；工具层已在 prompt 最末尾固定 JSON 格式锚点。不要删。**解析前必须剥思考块**：gpt-6.2-sol 即使 `response_format=json_object` 也会先吐 `<think>…</think>`，旧解析器直接失败→返回 `{}`→被契约当 skip→照片永久忽略。`calorie_analyzer.clean_model_json()` 负责剥 `<think>`/`<analysis>`/code fence/前后解释文字，`_parse_response` 还要容忍 JSON 之后的尾随文字（取第一个完整对象）。
- Luna 偶尔会输出完整 JSON 后多余 `]}`；`parse_decisions_json()` 已容忍纯括号尾巴，但仍应拒绝真实尾随垃圾。

---

## 8. 运行、服务与安全约定

- 幂等由 `asset_id` 保障；`already_processed()` 按日期检查。手动记录使用 `manual-<timestamp>` 作为 asset ID。
- 数据库是 `data/inkcal.db`，包含 records、重分析历史、忽略资产、非食物、Agent 审计、事件和聊天表；所有 schema 以 `src/db.py` 为准。
- 不直接用 SQLite shell 修改业务数据。优先走 CLI、`src/db.py` 既有业务函数或 Flask API；变更后用 `inkcal view`、`inkcal label --status` 或对应 API 验证。
- 项目曾从 `intake`（更早为 foodlens）改名为 `inkcal`。发现旧脚本或配置引用时，统一使用 `INKCAL_*`、`inkcal` 与 `data/inkcal.db`。

### Flask 服务与安全约定

- 默认端口 `5800`，可用 `INKCAL_PORT` 覆盖（改 `.env` 后重启 systemd 单元生效）。启动方式见 §2，**不要手动跑 `server.py`**。
- `INKCAL_USER` 与 `INKCAL_PASS` **必须同时设置或同时为空**（只设一个服务拒绝启动）；都设置时要求登录，登录 session 是 HTTP-only、SameSite=Lax、30 天；`INKCAL_HTTPS=1` 时 cookie 必须 Secure。`INKCAL_SECRET` 未固定会导致服务重启后丢登录。
- 登录限速为每 IP 5 次 / 300 秒。只有 `request.remote_addr` 是 `127.0.0.1` 或 `::1` 时才能信任 `X-Forwarded-For` / `X-Real-IP`；不要扩大可信代理范围。
- `/api/image` 只代理以 `IMMICH_URL` 或 `PHOTOPRISM_URL` 开头的 URL；Immich 使用 API key。`/api/local-image` 的 `Path.is_relative_to()` 路径穿越保护不可移除。
- Flask 自带 server 不应裸露公网；手机/外部访问应经反向代理与 HTTPS。FRP 场景保留真实 IP 逻辑。

### 图片来源、上传与展示约定

- 相册选择器查询所有启用源的**当日全部照片**（已入库的带 `processed: true` 供 UI 置灰，只有 `ignored_assets` 不返回），按日期分页（7 天/页）；用户明确选择图片后不再跑 SigLIP2。`GET /api/album-photos` 与 `POST /api/analyze-album-photo` 是正式补漏路径。选择器支持**多选（≤10 张）**：批量 shape `{items: [...]}` 在 `AGENT_ENABLED=1` 时整批进一次 Luna harness（同餐状态延续合并为一组），harness 失败逐张降级；单条 shape 保持旧响应契约不变。
- 记录读取 API（`/api/records`、`/api/today`、`/api/week`）返回**分组后**的数据：`records` 只含主记录，主记录带 `photos` 数组（组内全部照片，按拍摄时间排序，含 asset_id/thumbnail_url/photo_time/meal/calories）；`summary` 基于原始行求和（形态 A 从行 0 值、形态 B 从行自带数值，都正确）。聊天工具（get_records_in_range/search_meals）同样按组聚合。
- 删除：`DELETE /api/record` 默认 `mode="meal"`（整餐级联：组内所有行删除 + 全部 asset_id 进 ignored_assets）；`mode="photo"` 仅移除单张照片，删主行时最早从行自动晋升。CLI `inkcal delete` 同理（`--photo` 仅删单张）。`inkcal merge <主> <从>` 把已有记录并入同餐组（默认从行清零=状态延续，`--keep` 保留数值=独立条目）。
- 同餐组多图评估：同批多图或跨批次状态延续（吃前/吃后残局更新）时，均通过 `analyze_with_gemini`（回溯原图 + 联合对比）对全组照片进行综合摄入评估；形态 B（独立条目）由 `group_meals` 自动在组头累加各照片数值并拼接餐名与明细。
- `AGENT_ENABLED=1` 时手动路径（相册选择、本地上传、`inkcal analyze`）统一经 `src/pipeline_ops.py::analyze_assets_via_agent` 进 Luna harness：跳过 SigLIP2 但保留 Luna skip 契约（skip → `classified_non_food`，decided_by=agent），决策审计写入 `agent_decisions`；`update` 决策与 cron 保持一致（通过 `resolve_group_root` 更新主记录最新摄入数值并将新照片落 0 值从行，支持跨批次状态延续回溯原图对比），仅当目标不存在时降级为 `add`。harness 失败或决策未覆盖时逐张降级原直发路径。
- 手动上传先做 Immich pHash 匹配（幂等键先行，已处理返回 409），再走 Luna 或 Gemini；非食物返回 422。无 EXIF 时需允许后续日期修正，经 `/api/move-record` 重新尝试匹配。
- EXIF 时间必须用 Immich 的 `asset.exifInfo.dateTimeOriginal` 和 `timeZone`，不要下载缩略图再读 EXIF；缩略图可能没有 EXIF。`UTC+8` 与 IANA 时区均要兼容，未知时区回退 HKT。
- 卡片缩略图优先 Immich `size=thumbnail`，不要回退大 `preview`；慢网下保留超时、重试、请求取消/去重和缓存防御。旧原生 UI 的 localStorage 方案可作参考，新 Vue 实现不应无意倒退。

### 运行时已知坑

1. 仅使用 venv Python；系统 Python 缺 `pillow-heif`、`imagehash`、Gemini 相关依赖，上传可能表面成功、实际失败。
2. **Web server 只由用户级 systemd 单元 `inkcal-web.service` 管理**（`systemctl --user restart inkcal-web.service`），**不要**手动 `python web/server.py`。2026-09-28 事故：9月23 手动起的一个实例占住 5800 端口，systemd 单元因此空转重启 82049 次；那个孤儿进程还持着 SQLite 写锁，此后**所有** cron run 都在写 `run_summary` 时 `database is locked` 静默失败（管线实际瘫痪近 20 小时）。排查：`fuser -v data/inkcal.db` 看谁持锁、`systemctl --user status inkcal-web.service` 看 restart 计数。
3. `inkcal run` 有 flock 互斥锁（`data/inkcal-run.lock`）：Luna harness 一轮可跑 ~11 分钟，超过 cron 10 分钟间隔时重叠 run 会直接退出，防止重复入库与孤儿审计决策。若锁残留（进程被 kill -9），手动删除 lockfile 即可。
4. SigLIP2 对透明杯饮料、咖啡、奶茶等有漏检；“选择照片”是预期补救，不要删。**判定线默认 0.35**：2026-09-27 由 0.5 下调（基础模型对中餐/米饭类漏检严重，当晚晚餐照仅 0.436 被误杀并永久进 `classified_non_food`），标定依据是当时近两周 175 张拒收样本的 Gemini 真值标注。
   **2026-10-02 改成环境变量 `FOOD_THRESHOLD`（默认 0.35），且每次分类时现取**：实现是直接回读 `.env` 文件（不是只读 `os.environ`——长驻进程启动时 `load_dotenv()` 只快照一次，只读环境变量会需要重启）。注意分类**只在管线里跑**（`inkcal run`，cron 每 10 分钟一个全新进程），Web 路径不跑 SigLIP2，所以实际**生效延迟 = 下一次 cron（≤10 分钟）**。非法值回退默认并告警，避免把 `45` 当成 45 而静默判掉全部照片。回归：`scripts/test_food_threshold.py`。
   **2026-10-02 复核结论：不要往上调**。对 130 张重新打分（50 张漏放的非食物 + 80 张真食物，同一缩略图同一模型）：非食物中位数 **0.782**、真食物 **0.791**，两组几乎完全重叠，漏放样本里低于 0.35 的有 0 张、低于 0.5 的仅 2 张。调到 0.55 只能拦住 9/50，却要误杀 12/80 真餐。漏放的都是截图、自拍、菜单、毛绒玩具这类「食物相关但不是真餐」的图，模型确实给高分——靠 Luna/Gemini 的 skip 契约兜底才是有效路径（那 50 张全部被正确拦掉，没有一条垃圾记录进库，代价只是白跑一次调用）。真想减少噪音，杠杆在上游按「截图」过滤，不在阈值。
   **误杀是双向的**：2026-11-04 一张正常的麦当劳套餐照（海陆双全堡 + 薯条 + 可乐，摆在绿色托盘上、垫纸印满食物插画）只打 **0.286**，被直接丢进 `classified_non_food`，同一张图重算缩略图与原图都是 0.28–0.29（不是取图问题）。这类误杀不可预测，也正是「选择照片必须真能绕过滤」的原因（见 §3 Android 那条约束）；灰区 `grey_zone()`（0.25–0.35）目前只记 `classifier_unsure` 事件，**不送 Gemini 复核**——若误杀频率上升，先考虑在灰区加下游复核，而不是动阈值。
5. Gemini 会把截图、菜单、海报、包装等判成 `not real food`；这必须跳过，不能建记录。
6. SQLite 使用 WAL、`check_same_thread=False`；服务运行时不得删除 `.db-wal` / `.db-shm`。
6b. **变更 FTS 虚拟表结构（重建 `records_fts`、改触发器）必须先停 Flask server 再迁移**。2026-09-13 在 server 运行中重建 FTS5 虚拟表，导致跨表写入触发器损坏（UPDATE 触发 FTS 写入报 `database disk image is malformed`，表本身 quick_check 却 OK，热修无效）。最终走「干净导出业务表 → 全新 init_db → 导入 → 重建 FTS」无损恢复。加列（`ALTER TABLE ADD COLUMN`）类迁移可在线做，重建虚拟表/触发器不行。
7. 旧 JSON→SQLite 迁移已完成，`inkcal migrate`、`db.migrate_from_json` 与 `scripts/migrate_to_sqlite.py` 于 2026-09-30 删除；项目也不再做 skill 适配（`SKILL.md`、`usage.md` 已删），文档入口仅 `AGENTS.md` 与 `README.md`；根目录 `scan.py` 与 4 个打真实 Luna 网关的事故复现脚本（`test_pipeline_reproduce_21` / `test_luna_lunch` / `test_luna_cron_two_photos` / `test_luna_cache`）同日删除，保留的回归以 §2 命令清单为准；`DEVELOPMENT.md` 已于同日删除，仍有效的选型与踩坑并入 §7「选型与设计沿革」。
8. **SigLIP2 微调路线已放弃**（2026-09-27）：检测器只加载 HuggingFace 基础模型，`data/finetuned-model/` 与 `~/Coding/food-classifier/` 的加载链路已从代码和文档中删除，不要再接回来；漏检靠“选择照片”兜底（阈值可调，但见第 4 条的复核结论：调高救不回漏检）。
9. **Luna 网关静默忽略 `previous_response_id`**（详见 §5）。症状是聊天"失忆"或批处理悄悄降级回 Gemini，**不报错**。换 endpoint 后必须实测：带 `previous_response_id` 问上一轮内容 + 确认图片进缓存，再看 `agent_decisions` 是否有新行。模型 id 也用连字符形式（`gpt-5-6-luna`），点号形式会被上游拒为 `unknown provider for model`。
10. **cron 的 stdout/stderr 不落盘**（无 `MAILTO`、无 mail spool），run 崩溃或写库失败只会表现为"照片不进来"，没有任何报错。排查入口：`pipeline_events` 里 `run_summary` 是否按 10 分钟断档、`data/inkcal-run.lock` 的 PID 是否已死、`journalctl --user -u inkcal-web.service`。无副作用复现：`inkcal run --date <一个没有照片的日期>`（会真的写 1 条 run_summary 事件与若干 `classified_non_food`）。

---

## 9. 提交规范与完成检查

- 只按文件名 `git add`；**绝不** `git add .` / `git add -A`。
- 不提交 `.env`、`data/`、`web/ui/node_modules/`。
- Vue 源码变更后必须运行构建并同时提交 `web/static/` 产物（`index.html` 与 `assets/`），否则生产页面不会更新。
- **每次完成代码、配置、产品决策或实施状态的修改后，都必须在同一工作单元内更新本 `AGENTS.md`。** 这里的「更新」指**修订现有内容**（改掉过期说法、把新约束写进对应小节），不是追加一段「本次改了什么」——那属于 commit message。接口或运行方式变了、约束被推翻或新增了才必须同步；若确认无需更新，也要在交付前复核它仍与当前 HEAD 一致。判据见开头的「写入判据」。不要把交接文档更新留给下一位 agent。**改 Android 客户端时还要同步 `docs/android-app-spec.md`**：头部的进度摘要、§14 的「进度」列、§15 的勾选，以及行为/接口有变化时对应章节——这是用户明确要求的约定，不能只在被问到的时候才补。
- 提交信息使用简短祈使句；追加：

```text
Co-Authored-By: Claude Opus 4.7 <noreply@anthropic.com>
```

最小检查集：

```bash
git diff --check
PYTHONPATH=. venv/bin/python scripts/test_contract_parse.py
npm --prefix web/ui run build
venv/bin/python -m compileall -q main.py src web/server.py
```

涉及 Web 路由时，使用 Flask `test_client()`（在已认证 session 中）确认 `/`、`/app/` 重定向、相关 `/api/*` 返回预期；不要把项目 API key 或登录密码打印进日志/聊天。

---

## 10. 深入资料索引

- [`docs/prototypes/two-tab-proto.html`](./docs/prototypes/two-tab-proto.html)：已确认 UI 原型。
- [`docs/references/photoprism-api.md`](./docs/references/photoprism-api.md)：PhotoPrism API 备忘（改 `photoprism_client.py` 时查）。
- [`docs/references/synology-photos-api.md`](./docs/references/synology-photos-api.md)：Synology Photos API 备忘（尚未接入，仅备查）。
- [`docs/android-app-spec.md`](./docs/android-app-spec.md)：原生 Android 客户端实现文档（API 契约、页面行为、验收清单）。**首期功能已全部落地（0.11）**，各小节开头有状态标记、§14 有逐项进度、§15 是实施顺序。改客户端前先读它。
- [`docs/incidents/2026-10-26-redroid-host-freeze.md`](./docs/incidents/2026-10-26-redroid-host-freeze.md)：redroid 拖死宿主机的故障复盘（binder 模块未加载 → Android init 触发 `reboot_on_failure` → 宿主卡死在 device_shutdown）。**动 redroid 相关配置或排查整机卡死前先读它**，里面有复发排查清单和「`--privileged` 下 cap-drop / seccomp 全部失效」的实测结论。
