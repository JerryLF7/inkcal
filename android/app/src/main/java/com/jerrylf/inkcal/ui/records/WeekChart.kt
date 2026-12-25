package com.jerrylf.inkcal.ui.records

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jerrylf.inkcal.theme.ChartBase
import com.jerrylf.inkcal.theme.ChartIntake
import com.jerrylf.inkcal.theme.OverRed
import kotlin.math.roundToInt

/** 一天一根柱子：底层是当日 TDEE，上层是摄入。 */
data class WeekBar(
  val date: String,
  val label: String,
  val kcal: Double,
  val tdee: Double,
)

/**
 * 双层柱状图，对应 docs/android-app-spec.md §8.2。这是全 App 唯一需要自绘的控件。
 *
 * 归一化：`max = max(各日 kcal 与 tdee 的最大值, 1)`，柱高按比例，有值时最低 2%
 * 保证「有记录但很小」也看得见。标签用普通 Text 排在下面，省掉 Canvas 里测文本。
 */
@Composable
fun WeekChart(
  bars: List<WeekBar>,
  onBarClick: (WeekBar) -> Unit,
  modifier: Modifier = Modifier,
  selectedDate: String? = null,
) {
  val maxValue = bars.maxOfOrNull { maxOf(it.kcal, it.tdee) }?.coerceAtLeast(1.0) ?: 1.0
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  val selectedOutline = MaterialTheme.colorScheme.primary

  Column(modifier = modifier) {
    // 紧凑图例 + 纵轴最大值
    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ChartLegendItem(ChartBase, "TDEE")
      ChartLegendItem(ChartIntake, "摄入")
      ChartLegendItem(OverRed, "超消耗")
      Spacer(Modifier.weight(1f))
      Text(
        text = "${maxValue.roundToInt()} kcal",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Canvas(
      modifier =
        Modifier.fillMaxWidth()
          .height(170.dp)
          .pointerInput(bars) {
            detectTapGestures { offset ->
              if (bars.isEmpty()) return@detectTapGestures
              val slot = size.width.toFloat() / bars.size
              val index = (offset.x / slot).toInt().coerceIn(0, bars.size - 1)
              onBarClick(bars[index])
            }
          }
    ) {
      if (bars.isEmpty()) return@Canvas
      val lineWidth = 1.dp.toPx()
      val strokeWidth = 2.dp.toPx()

      // 顶部 / 中部 / 底部三条轻量参考线
      listOf(0f, 0.5f, 1f).forEach { fraction ->
        val y = (size.height * fraction).coerceIn(lineWidth / 2f, size.height - lineWidth / 2f)
        drawLine(
          color = gridColor,
          start = Offset(0f, y),
          end = Offset(size.width, y),
          strokeWidth = lineWidth,
        )
      }

      val slot = size.width / bars.size
      val minVisible = size.height * 0.02f
      val hasSelection = selectedDate != null

      bars.forEachIndexed { index, bar ->
        val centerX = slot * index + slot / 2
        val isSelected = bar.date == selectedDate
        val alpha = if (hasSelection && !isSelected) 0.45f else 1f

        val tdeeHeight = (bar.tdee / maxValue * size.height).toFloat()
        val tdeeTopLeft = Offset(centerX - slot * 0.35f, size.height - tdeeHeight)
        val tdeeSize = Size(slot * 0.7f, tdeeHeight)
        val tdeeRadius = CornerRadius(slot * 0.12f, slot * 0.12f)

        // 底层：当日 TDEE（灰）
        if (tdeeHeight > 0f) {
          drawRoundRect(
            color = ChartBase.copy(alpha = alpha),
            topLeft = tdeeTopLeft,
            size = tdeeSize,
            cornerRadius = tdeeRadius,
          )
        }

        // 上层：摄入（蓝，超标转红）；没吃就不画
        if (bar.kcal > 0.0) {
          val intakeHeight = (bar.kcal / maxValue * size.height).toFloat().coerceAtLeast(minVisible)
          val barColor = if (bar.kcal > bar.tdee) OverRed else ChartIntake
          drawRoundRect(
            color = barColor.copy(alpha = alpha),
            topLeft = Offset(centerX - slot * 0.275f, size.height - intakeHeight),
            size = Size(slot * 0.55f, intakeHeight),
            cornerRadius = CornerRadius(slot * 0.1f, slot * 0.1f),
          )
        }

        // 选中高亮描边
        if (isSelected) {
          val outlineHeight = maxOf(tdeeHeight, (bar.kcal / maxValue * size.height).toFloat()).coerceAtLeast(minVisible)
          drawRoundRect(
            color = selectedOutline,
            topLeft = Offset(centerX - slot * 0.35f, size.height - outlineHeight),
            size = Size(slot * 0.7f, outlineHeight),
            cornerRadius = tdeeRadius,
            style = Stroke(width = strokeWidth),
          )
        }
      }
    }

    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
      bars.forEach { bar ->
        val isSelected = bar.date == selectedDate
        Text(
          text = bar.label,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
          color =
            if (isSelected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun ChartLegendItem(color: Color, label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Box(
      modifier =
        Modifier.size(width = 10.dp, height = 8.dp)
          .clip(MaterialTheme.shapes.extraSmall)
          .background(color)
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
