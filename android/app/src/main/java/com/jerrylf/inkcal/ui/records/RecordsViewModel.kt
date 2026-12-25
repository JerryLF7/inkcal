package com.jerrylf.inkcal.ui.records

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jerrylf.inkcal.data.ApiFactory
import com.jerrylf.inkcal.data.AppContainer
import com.jerrylf.inkcal.data.BurnDto
import com.jerrylf.inkcal.data.DecisionDto
import com.jerrylf.inkcal.data.ErrorDto
import com.jerrylf.inkcal.data.RecordDto
import com.jerrylf.inkcal.data.RecordsCache
import com.jerrylf.inkcal.data.RecordsCachePayload
import com.jerrylf.inkcal.domain.DayGroup
import com.jerrylf.inkcal.domain.MealGrouping
import com.jerrylf.inkcal.domain.StartupPolicy
import com.jerrylf.inkcal.domain.TimeFmt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import retrofit2.HttpException
import kotlin.math.roundToInt

/** 一次拉 7 天。 */
private const val CHUNK_DAYS = 7L

/** 区间接口上限 366 天，留一天余量。 */
private const val MAX_RANGE_DAYS = 365L

data class RecordsUiState(
  /** 一点内容都没有时的整屏 loading（首次启动且无缓存）。 */
  val initialLoading: Boolean = false,
  /** 往下翻更早的记录，底部进度条。 */
  val loadingMore: Boolean = false,
  /** 下拉刷新 / 写操作后的重载，顶部下拉指示器。 */
  val refreshing: Boolean = false,
  val groups: List<DayGroup> = emptyList(),
  /** 日期 -> 当日消耗，供缺口计算；缺哪天就是那天没同步。 */
  val burns: Map<String, BurnDto> = emptyMap(),
  val error: String? = null,
  /** 已经翻到最早一条记录，不用再往下拉。 */
  val atEnd: Boolean = false,
  /** 月视图跳日期且正在往前拉取旧分片时的目标日期，用于显示进度提示。 */
  val jumpingToDate: String? = null,
)

/**
 * 日视图数据，对应 docs/android-app-spec.md §8.1。
 *
 * 冷启动策略是 stale-while-revalidate：先把上次的缓存画出来，再在后台重拉覆盖。
 * 不做"缓存没到期就不请求"——服务端 cron 随时会写新记录，缓存永远不算可信。
 *
 * 详情页的写操作也挂在这里，因为它必须活过详情页的关闭（spec §3.3：不要在用户
 * 离开页面时取消已经在跑的请求），而且写完要重载列表让详情原地更新。
 */
class RecordsViewModel(app: Application) : AndroidViewModel(app) {

  private val container = AppContainer.of(app)
  private val repo = container.repository
  private val bmrCache = container.bmrCache
  private val cache: RecordsCache = container.recordsCache

  private val _state = MutableStateFlow(RecordsUiState())
  val state: StateFlow<RecordsUiState> = _state.asStateFlow()

  val bmr: StateFlow<Double?> = bmrCache.value

  val baseUrl: StateFlow<String> =
    container.settingsStore.baseUrl
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

  /**
   * 决策按日期缓存。卡片的 🤖 角标与详情的决策块共用这一份。
   *
   * 懒加载而不是一次性全取：跨年翻到底会有几百天，per-date 一个请求全取完不现实；
   * 只有真正滚到的那几天才请求（见 RecordsScreen 里 stickyHeader 的 LaunchedEffect）。
   */
  private val _decisionsByDate = MutableStateFlow<Map<String, List<DecisionDto>>>(emptyMap())
  val decisionsByDate: StateFlow<Map<String, List<DecisionDto>>> = _decisionsByDate.asStateFlow()

  private val decisionsRequested = mutableSetOf<String>()

  /** 详情页/长按菜单写操作进行中，用于禁用按钮防重复提交。 */
  private val _busy = MutableStateFlow(false)
  val busy: StateFlow<Boolean> = _busy.asStateFlow()

  /** 写操作进行中的文案提示（例如「正在重新分析…」）。 */
  private val _busyLabel = MutableStateFlow<String?>(null)
  val busyLabel: StateFlow<String?> = _busyLabel.asStateFlow()

  private val _toast = MutableStateFlow<String?>(null)
  val toast: StateFlow<String?> = _toast.asStateFlow()

  /** 月视图跳过来的目标日期；日视图滚动到位后清空。 */
  private val _scrollTarget = MutableStateFlow<String?>(null)
  val scrollTarget: StateFlow<String?> = _scrollTarget.asStateFlow()

  /** 跨分片累积的原始记录，是 groups 的唯一来源，也是写缓存的内容。 */
  private var loadedRecords: List<RecordDto> = emptyList()
  private var burns: Map<String, BurnDto> = emptyMap()
  private var earliestLoaded: String? = null

  /** 最早有记录的日期，来自 /api/dates；null 表示还没有或没取到。 */
  private var minDate: String? = null

  /** 请求序号：只采纳最新一次请求的响应，防止旧响应覆盖新数据。 */
  private var seq = 0

  init {
    viewModelScope.launch {
      paintFromCache()
      // 冷启动固定只拉最近 7 天（~15KB）并展示顶部刷新指示：
      // 1) 避免之前翻过 73–365 天历史导致每次冷启动重拉百 KB 慢到 5 秒；
      // 2) refreshing = true 既让自动刷新肉眼可见，也防触底 loadMore 抢占 seq 取消刷新。
      reloadAll(coldStart = true, showSpinner = true)
    }
    // BMR 不挡内容，单独拉
    viewModelScope.launch { bmrCache.ensureLoaded() }
  }

  /**
   * 下拉刷新，以及写操作 / 数据版本变化后的重载入口。
   * - `force = false`（用户下拉）：若已有刷新在跑则忽略，防误杀进行中的冷启动拉取；
   * - `force = true`（写操作完成或 data-version 变化）：强制发新一轮重拉，不漏新数据。
   */
  fun refresh(force: Boolean = false) {
    if (!force && _state.value.refreshing) return
    viewModelScope.launch { reloadAll(coldStart = false, showSpinner = true) }
  }

  /** 触底加载更早的 7 天。 */
  fun loadMore() {
    val current = _state.value
    if (current.initialLoading || current.refreshing || current.loadingMore || current.atEnd) return
    val earliest = earliestLoaded ?: return
    viewModelScope.launch { loadMoreSync(earliest) }
  }

  /**
   * 月视图点了某天要跳到日视图：先把范围一格格往前拉，直到覆盖该日期。
   *
   * 上限 60 片（约一年多）兜底，避免日期非法或服务端异常时无限循环。
   */
  fun jumpTo(date: String) {
    viewModelScope.launch {
      val initialEarliest = earliestLoaded
      if (initialEarliest != null && initialEarliest > date && !_state.value.atEnd) {
        _state.update { it.copy(jumpingToDate = date) }
        try {
          var guard = 0
          while (true) {
            val earliest = earliestLoaded ?: break
            if (earliest <= date || _state.value.atEnd || guard++ >= 60) break
            loadMoreSync(earliest)
            // 拉取失败或被新请求抢占时 earliestLoaded 未推进，立刻退出防空转
            if (earliestLoaded == earliest) break
          }
        } finally {
          _state.update { it.copy(jumpingToDate = null) }
        }
      }
      _scrollTarget.value = date
    }
  }

  fun consumeScrollTarget() {
    _scrollTarget.value = null
  }

  private suspend fun loadMoreSync(earliest: String) {
    val mine = ++seq
    _state.update { it.copy(loadingMore = true) }
    val end = TimeFmt.minusDays(earliest, 1)
    val start = TimeFmt.minusDays(end, CHUNK_DAYS - 1)
    try {
      val resp = repo.recordsInRange(start, end)
      if (mine != seq) return
      loadedRecords = loadedRecords + resp.records
      burns = burns + resp.burns
      earliestLoaded = start
      publishResult()
    } catch (e: Exception) {
      if (mine != seq) return
      _state.update { it.copy(loadingMore = false, error = friendly(e)) }
    }
  }

  // ── 决策缓存与长按菜单写操作 ────────────────────────────────────

  /** 取某天的 Luna 决策，每个日期只请求一次；失败就允许下次重试。 */
  fun ensureDecisions(date: String) {
    if (date.isBlank() || !decisionsRequested.add(date)) return
    viewModelScope.launch {
      runCatching { repo.decisions(date) }
        .onSuccess { list -> _decisionsByDate.update { it + (date to list) } }
        .onFailure { decisionsRequested.remove(date) }
    }
  }

  /**
   * 数据版本变了（§8.6 轮询发现服务端有新写入）就重取决策：cron 可能刚写完一条带
   * Luna 决策的新记录，旧缓存会让 🤖 角标漏掉。
   *
   * **不能只清不取**：`ensureDecisions` 的触发点是列表项的 `LaunchedEffect(date)`，
   * 日期集合没变时不会重跑，清掉之后就再也没人请求了（角标要等滚动才回来）。
   * 所以这里对**已经加载过的日期**原地重取，请求数等于用户实际翻过的天数。
   */
  fun refreshDecisions() {
    val dates = _decisionsByDate.value.keys.toList()
    if (dates.isEmpty()) return
    decisionsRequested.clear()
    dates.forEach { ensureDecisions(it) }
  }

  fun consumeToast() {
    _toast.value = null
  }

  /** 切换服务器时清空内存态并重新按冷启动窗口拉取。 */
  fun resetForServerSwitch() {
    seq++
    loadedRecords = emptyList()
    burns = emptyMap()
    earliestLoaded = null
    minDate = null
    decisionsRequested.clear()
    _decisionsByDate.value = emptyMap()
    _scrollTarget.value = null
    _toast.value = null
    _state.value = RecordsUiState(initialLoading = true)
    viewModelScope.launch { reloadAll(coldStart = true, showSpinner = true) }
  }

  /**
   * 重新分析。成功后**必须重拉分组**：组级联合重估会把形态 B 的从行清零，
   * 只听响应里的 record 会让详情页显示过期数据（spec §8.4）。
   */
  fun reanalyze(assetId: String, notes: String, onSuccess: () -> Unit = {}) {
    if (_busy.value) {
      _toast.value = "上一个操作正在进行中，请稍候"
      return
    }
    viewModelScope.launch {
      _busy.value = true
      _busyLabel.value = "正在重新分析…"
      try {
        val resp = repo.reanalyze(assetId, notes)
        val kcal = resp.record?.calories?.roundToInt()
        _toast.value = if (kcal != null) "已更新：$kcal kcal" else "已更新"
        reloadAll(coldStart = false, showSpinner = false)
        onSuccess()
      } catch (e: Exception) {
        _toast.value = "重新分析失败: ${message(e)}"
      } finally {
        _busy.value = false
        _busyLabel.value = null
      }
    }
  }

  /** photoOnly=true 只移除一张照片，否则删整餐。 */
  fun delete(assetId: String, photoOnly: Boolean, onSuccess: () -> Unit = {}) {
    if (_busy.value) {
      _toast.value = "上一个操作正在进行中，请稍候"
      return
    }
    viewModelScope.launch {
      _busy.value = true
      _busyLabel.value = if (photoOnly) "正在移除照片…" else "正在删除整餐…"
      try {
        val resp = repo.deleteRecord(assetId, if (photoOnly) "photo" else "meal")
        if (photoOnly) {
          val promoted = resp.promoted
          _toast.value =
            if (promoted != null) "已移除主照片，这餐数值需要重新估算（可点「重新分析」）"
            else "已移除照片，记录已更新"
        } else {
          _toast.value = "已删除整餐，照片不会再被同步"
        }
        reloadAll(coldStart = false, showSpinner = false)
        onSuccess()
      } catch (e: Exception) {
        _toast.value = "删除失败: ${message(e)}"
      } finally {
        _busy.value = false
        _busyLabel.value = null
      }
    }
  }

  // ── 内部 ───────────────────────────────────────────────────────

  /**
   * 重载记录列表：
   * - [coldStart] = true：固定只拉最近 7 天（约 15 KB），与 `/api/dates` 并发，拿到记录立刻上屏，
   *   不被历史翻页留下的旧 `earliestLoaded` 拖成百 KB 慢请求。若最近 7 天恰为空且库里还有更早记录，
   *   自动往回补拉至首屏有内容（最多 4 片）。
   * - [coldStart] = false（会话内下拉/写后重载）：重拉当前会话已加载的整个范围（上限 365 天），
   *   不把用户刚翻过的历史抖掉。
   */
  private suspend fun reloadAll(coldStart: Boolean, showSpinner: Boolean) {
    val mine = ++seq
    _state.update {
      it.copy(
        initialLoading = it.groups.isEmpty(),
        refreshing = showSpinner && it.groups.isNotEmpty(),
        error = null,
      )
    }
    try {
      val today = TimeFmt.hktToday()
      val windowStart = StartupPolicy.coldStartRangeStart(today, CHUNK_DAYS)
      val requested =
        if (coldStart) windowStart
        else earliestLoaded ?: windowStart
      val floor = TimeFmt.minusDays(today, MAX_RANGE_DAYS)
      val start = if (requested < floor) floor else requested

      coroutineScope {
        // 与 recordsInRange 并行拉取最早日期，绝不串行阻塞首屏渲染
        val datesDeferred =
          if (minDate == null) async { runCatching { repo.availableDates().lastOrNull() }.getOrNull() }
          else null

        val resp = repo.recordsInRange(start, today)
        if (mine != seq) {
          datesDeferred?.cancel()
          return@coroutineScope
        }

        loadedRecords = resp.records
        burns = resp.burns
        earliestLoaded = start

        // 最近 7 天恰无记录时等一下 minDate，确认还有更早历史就自动往前补几片，避免空屏
        if (loadedRecords.isEmpty() && datesDeferred != null) {
          minDate = datesDeferred.await()
          if (mine != seq) return@coroutineScope
          var cursor = start
          var guard = 0
          while (loadedRecords.isEmpty() && minDate != null && cursor > minDate!! && guard++ < 4) {
            val prevEnd = TimeFmt.minusDays(cursor, 1)
            val prevStart = TimeFmt.minusDays(prevEnd, CHUNK_DAYS - 1)
            val older = repo.recordsInRange(prevStart, prevEnd)
            if (mine != seq) return@coroutineScope
            loadedRecords = loadedRecords + older.records
            burns = burns + older.burns
            cursor = prevStart
            earliestLoaded = cursor
          }
          publishResult()
        } else {
          publishResult()
          if (datesDeferred != null) {
            val resolvedMin = datesDeferred.await()
            if (mine == seq && resolvedMin != null) {
              minDate = resolvedMin
              val atEnd = reachedEnd(earliestLoaded ?: start, loadedRecords.isEmpty())
              _state.update { it.copy(atEnd = atEnd) }
            }
          }
        }
      }
      // 顺路重试 BMR：冷启动时它可能因为网络抖动没拿到（见 BmrCache）
      bmrCache.ensureLoaded()
    } catch (e: Exception) {
      if (mine != seq) return
      _state.update {
        it.copy(initialLoading = false, refreshing = false, loadingMore = false, error = friendly(e))
      }
    }
  }

  /** 把当前累积状态发到 UI 并落盘。调用点都在一次请求成功之后。 */
  private suspend fun publishResult() {
    val start = earliestLoaded
    val atEnd = start == null || reachedEnd(start, loadedRecords.isEmpty())
    _state.update {
      it.copy(
        initialLoading = false,
        refreshing = false,
        loadingMore = false,
        groups = MealGrouping.groupByDate(loadedRecords),
        burns = burns,
        error = null,
        atEnd = atEnd,
      )
    }
    persistCache(atEnd)
  }

  private suspend fun paintFromCache() {
    val base = container.settingsStore.currentBaseUrl()
    val cached = cache.read(base) ?: return
    if (cached.records.isEmpty()) return
    loadedRecords = cached.records
    burns = cached.burns
    earliestLoaded = cached.earliest.ifBlank { null }
    _state.update {
      it.copy(
        groups = MealGrouping.groupByDate(cached.records),
        burns = cached.burns,
        atEnd = cached.atEnd,
      )
    }
  }

  private suspend fun persistCache(atEnd: Boolean) {
    val base = container.settingsStore.currentBaseUrl()
    if (base.isBlank() || loadedRecords.isEmpty()) return
    // 落盘只保留最近 7 天窗口，防止历史翻页让缓存与下次冷启动越滚越大
    val trimmed = StartupPolicy.trimForDiskCache(loadedRecords, burns, TimeFmt.hktToday(), CHUNK_DAYS)
    val trimmedAtEnd = atEnd && trimmed.earliest <= (earliestLoaded ?: trimmed.earliest)
    cache.write(
      RecordsCachePayload(
        baseUrl = base,
        records = trimmed.records,
        burns = trimmed.burns,
        earliest = trimmed.earliest,
        atEnd = trimmedAtEnd,
      )
    )
  }

  private fun reachedEnd(chunkStart: String, chunkEmpty: Boolean): Boolean {
    val min = minDate
    if (min != null) return chunkStart <= min
    // 拿不到 /api/dates 时：这一片空就当作到底，避免无限拉
    return chunkEmpty
  }

  /**
   * 优先用服务端给的 error 文案（比如「image unavailable」），拿不到才退回 HTTP 状态码。
   * errorBody 只能读一次，读完就没了。
   */
  private fun message(e: Exception): String =
    if (e is HttpException) {
      runCatching {
          val body = e.response()?.errorBody()?.string().orEmpty()
          ApiFactory.json.decodeFromString<ErrorDto>(body).error.ifBlank { "HTTP ${e.code()}" }
        }
        .getOrDefault("HTTP ${e.code()}")
    } else {
      friendly(e)
    }

  private fun friendly(e: Exception) = e.message ?: e.javaClass.simpleName
}
