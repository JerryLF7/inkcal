package com.jerrylf.inkcal.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jerrylf.inkcal.data.DecisionDto
import com.jerrylf.inkcal.data.RecordDto
import com.jerrylf.inkcal.domain.Decisions
import com.jerrylf.inkcal.domain.Periods
import com.jerrylf.inkcal.domain.Tdee
import com.jerrylf.inkcal.domain.TimeFmt
import com.jerrylf.inkcal.domain.WeekStats
import kotlin.math.roundToInt

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 周视图，对应 docs/android-app-spec.md §8.2。
 *
 * 上半部分是双层柱状图，下半部分是本周的餐卡时间轴（新日期在前，与日视图同规则）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeekView(
  viewModel: RangeViewModel,
  monday: String,
  today: String,
  baseUrl: String,
  decisionsByDate: Map<String, List<DecisionDto>>,
  onEnsureDecisions: (String) -> Unit,
  onOpenDetail: (RecordDto) -> Unit,
  onReanalyze: (RecordDto) -> Unit,
  onDeleteMeal: (RecordDto) -> Unit,
  modifier: Modifier = Modifier,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val bmr by viewModel.bmr.collectAsStateWithLifecycle()
  var selectedDate by remember(monday) { mutableStateOf<String?>(null) }
  var pullRequested by remember(monday) { mutableStateOf(false) }
  val weekEnd = remember(monday) { Periods.weekEnd(monday) }

  LaunchedEffect(monday) { viewModel.load(monday, weekEnd) }

  // 只读自己这一周的槽位：pager 里相邻两周同时在屏，不能共享一份状态
  val chunk = state.chunk(monday, weekEnd)

  LaunchedEffect(chunk.loading) {
    if (!chunk.loading) pullRequested = false
  }

  val byDate = remember(chunk.groups) { chunk.groups.associateBy { it.date } }
  val bars =
    remember(monday, chunk.groups, chunk.burns, bmr) {
      (0..6).map { offset ->
        val date = TimeFmt.plusDays(monday, offset.toLong())
        WeekBar(
          date = date,
          label = WEEKDAY_LABELS[offset],
          kcal = byDate[date]?.kcal ?: 0.0,
          tdee = Tdee.tdee(bmr, chunk.burns[date]?.activeKcal),
        )
      }
    }
  val selectedBar = remember(bars, selectedDate) { bars.firstOrNull { it.date == selectedDate } }
  val stats = remember(chunk.groups, chunk.burns, bmr) {
    WeekStats.of(chunk.groups, chunk.burns, bmr)
  }

  PullToRefreshBox(
    isRefreshing = chunk.loading && (pullRequested || chunk.groups.isNotEmpty()),
    onRefresh = {
      pullRequested = true
      viewModel.reload(monday, weekEnd)
    },
    modifier = modifier.fillMaxSize(),
  ) {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(bottom = 16.dp),
    ) {
      item(key = "week-chart") {
        WeekChart(
          bars = bars,
          selectedDate = selectedDate,
          onBarClick = { clicked ->
            selectedDate = if (selectedDate == clicked.date) null else clicked.date
          },
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
      }

      // 预留固定高度的提示行，点击柱子切换详情时不引起布局跳动
      item(key = "week-selected-info") {
        Box(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(22.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          if (selectedBar != null) {
            val intake = selectedBar.kcal.roundToInt()
            val burn = selectedBar.tdee.roundToInt()
            Text(
              text = "${TimeFmt.shortDate(selectedBar.date)} · 摄入 $intake / 消耗 $burn kcal",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          } else {
            Text(
              text = "点击柱子查看当日摄入与消耗",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      if (stats.recordedDays > 0) {
        item(key = "week-stats") {
          Text(
            text =
              "本周已记录 ${stats.recordedDays} 天 · 日均 ${stats.avgKcal.roundToInt()} kcal · " +
                (if (stats.totalDeficit >= 0) {
                  "累计缺口 ${stats.totalDeficit.roundToInt()} kcal"
                } else {
                  "累计超 ${(-stats.totalDeficit).roundToInt()} kcal"
                }),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
          )
        }
      }

      if (chunk.loading && chunk.groups.isEmpty()) {
        item(key = "week-loading") {
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
          )
        }
      }

      chunk.error?.let { message ->
        item(key = "week-error") {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = message,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { viewModel.reload(monday, weekEnd) }) { Text("重试") }
          }
        }
      }

      item(key = "week-divider") {
        HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
      }

      if (chunk.groups.isEmpty() && !chunk.loading && chunk.error == null) {
        item(key = "week-empty") {
          Text(
            text = "本周还没有记录",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
          )
        }
      }

      // 与日视图同规则：日期倒序、日内倒序，日期分隔线吸顶
      chunk.groups.forEach { group ->
        val dayDecisions = decisionsByDate[group.date].orEmpty()
        stickyHeader(key = "week-header-${group.date}") {
          LaunchedEffect(group.date) { onEnsureDecisions(group.date) }
          DateSeparator(
            date = group.date,
            kcal = group.kcal,
            protein = group.protein,
            carbs = group.carbs,
            fat = group.fat,
            bmr = bmr,
            activeKcal = chunk.burns[group.date]?.activeKcal,
            isToday = group.date == today,
          )
        }
        items(group.records, key = { it.assetId }) { record ->
          MealCardWithMenu(
            record = record,
            baseUrl = baseUrl,
            hasDecision = Decisions.forRecord(record, dayDecisions).isNotEmpty(),
            onOpenDetail = { onOpenDetail(record) },
            onReanalyze = { onReanalyze(record) },
            onDeleteMeal = { onDeleteMeal(record) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
          )
        }
      }
    }
  }
}
