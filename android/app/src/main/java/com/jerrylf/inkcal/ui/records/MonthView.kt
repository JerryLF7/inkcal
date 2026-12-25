package com.jerrylf.inkcal.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jerrylf.inkcal.domain.MonthCell
import com.jerrylf.inkcal.domain.MonthGrid
import com.jerrylf.inkcal.domain.MonthRing
import com.jerrylf.inkcal.domain.Periods
import com.jerrylf.inkcal.theme.DeficitGreen
import com.jerrylf.inkcal.theme.OverRed

/**
 * 月视图，对应 docs/android-app-spec.md §8.3。
 *
 * 二值语义：有记录且没超消耗 = 绿环，超消耗 = 红环，没记录不画环；数字保持中性色，
 * 颜色只由圆环承载。今天改用浅底填充 + 底部圆点标记，避免和外圈进度环打架。
 * 未来日期置灰且不可点击。点某天跳回日视图。
 *
 * 42 个格子用普通 Column/Row 铺就够了，不必上 LazyVerticalGrid——反而会和外层
 * 滚动嵌套。
 */
@Composable
fun MonthView(
  viewModel: RangeViewModel,
  monthAnchor: String,
  today: String,
  onPickDate: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val bmr by viewModel.bmr.collectAsStateWithLifecycle()
  val monthStart = remember(monthAnchor) { Periods.monthStart(monthAnchor) }
  val monthEnd = remember(monthAnchor) { Periods.monthEnd(monthAnchor) }

  LaunchedEffect(monthAnchor) {
    viewModel.load(monthStart, monthEnd)
  }

  // 只读自己这一月的槽位：pager 里相邻两月同时在屏，不能共享一份状态
  val chunk = state.chunk(monthStart, monthEnd)

  val cells = remember(monthAnchor, chunk.groups, chunk.burns, bmr) {
    MonthGrid.build(monthAnchor, chunk.groups, chunk.burns, bmr)
  }
  val blanks = remember(monthAnchor) { Periods.leadingBlanks(monthAnchor) }
  val slots: List<MonthCell?> = remember(cells, blanks) { List(blanks) { null } + cells }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    // 固定高度槽位：加载指示器显隐不引起日历网格跳动
    Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
      if (chunk.loading) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }
    }

    Row(modifier = Modifier.fillMaxWidth()) {
      listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f),
        )
      }
    }

    slots.chunked(7).forEach { week ->
      Row(modifier = Modifier.fillMaxWidth()) {
        week.forEach { cell ->
          Box(modifier = Modifier.weight(1f)) {
            if (cell != null) {
              MonthDayCell(
                cell = cell,
                isToday = cell.date == today,
                isFuture = cell.date > today,
                onPick = onPickDate,
              )
            }
          }
        }
        // 最后一周补齐，保持列宽一致
        repeat(7 - week.size) { Box(modifier = Modifier.weight(1f)) {} }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      LegendItem(DeficitGreen, "有缺口")
      LegendItem(OverRed, "超消耗")
    }

    chunk.error?.let { message ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = message,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { viewModel.reload(monthStart, monthEnd) }) { Text("重试") }
      }
    }
  }
}

@Composable
private fun MonthDayCell(
  cell: MonthCell,
  isToday: Boolean,
  isFuture: Boolean,
  onPick: (String) -> Unit,
) {
  val todayBg =
    if (isToday) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    else Color.Transparent
  val textColor =
    when {
      isFuture -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
      isToday -> MaterialTheme.colorScheme.primary
      else -> MaterialTheme.colorScheme.onSurface
    }

  Box(
    modifier =
      Modifier.aspectRatio(1f)
        .padding(3.dp)
        .clip(CircleShape)
        .background(todayBg)
        .clickable(enabled = !isFuture) { onPick(cell.date) },
    contentAlignment = Alignment.Center,
  ) {
    if (cell.ring != MonthRing.NONE) {
      CircularProgressIndicator(
        progress = { cell.progress },
        color = if (cell.ring == MonthRing.OVER) OverRed else DeficitGreen,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
        strokeWidth = 3.dp,
        modifier = Modifier.fillMaxSize().padding(3.dp),
      )
    }
    Text(
      text = "${cell.dayOfMonth}",
      style = MaterialTheme.typography.labelMedium,
      fontWeight = if (cell.hasRecords || isToday) FontWeight.Bold else FontWeight.Normal,
      color = textColor,
    )
    if (isToday) {
      Box(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 8.dp)
            .size(4.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
      )
    }
  }
}

@Composable
private fun LegendItem(color: Color, label: String) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Box(modifier = Modifier.size(10.dp).clip(CircleShape).border(2.dp, color, CircleShape))
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
