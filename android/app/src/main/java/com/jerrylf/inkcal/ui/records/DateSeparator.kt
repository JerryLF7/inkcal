package com.jerrylf.inkcal.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jerrylf.inkcal.domain.Tdee
import com.jerrylf.inkcal.domain.TimeFmt
import com.jerrylf.inkcal.theme.DeficitGreen
import com.jerrylf.inkcal.theme.MacroCarbs
import com.jerrylf.inkcal.theme.MacroFat
import com.jerrylf.inkcal.theme.MacroProtein
import com.jerrylf.inkcal.theme.OverRed
import kotlin.math.roundToInt

@Composable
private fun SepMacro(text: String, color: Color, alpha: Float) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    color = color.copy(alpha = alpha),
    maxLines = 1,
  )
}

/**
 * 吸顶日期分隔线（两行紧凑布局）：
 * - 第一行：左日期/星期，右缺口/超消耗 chip；
 * - 第二行：当日总热量与 P/C/F 宏营养素，窄屏或大字号下也不再竖排换行。
 *
 * 摄入与缺口都基于主记录求和（服务端已把形态 B 的值累加到主行），不从 photos 重算。
 */
@Composable
fun DateSeparator(
  date: String,
  kcal: Double,
  protein: Double,
  carbs: Double,
  fat: Double,
  bmr: Double?,
  activeKcal: Double?,
  isToday: Boolean,
) {
  // 今天只有半天数据，加 ~ 并弱化显示（已拍板：照显不隐藏）
  val dim = if (isToday) 0.65f else 1f
  val deficit = Tdee.deficit(kcal, bmr, activeKcal)
  val over = deficit < 0
  val chipColor = if (over) OverRed else DeficitGreen

  Surface(color = MaterialTheme.colorScheme.surface) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "${TimeFmt.shortDate(date)} ${TimeFmt.weekday(date)}",
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
        )

        Surface(
          color = chipColor.copy(alpha = 0.18f),
          shape = MaterialTheme.shapes.small,
        ) {
          Text(
            text =
              if (over) "超 ${(-deficit).roundToInt()}" else "缺口 ${deficit.roundToInt()}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = chipColor.copy(alpha = dim),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = if (isToday) "~${kcal.roundToInt()} kcal" else "${kcal.roundToInt()} kcal",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim),
          maxLines = 1,
        )
        if (protein > 0 || carbs > 0 || fat > 0) {
          // P/C/F 配色与网页端 .sep-macros 一致
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SepMacro("P${protein.roundToInt()}", MacroProtein, dim)
            SepMacro("C${carbs.roundToInt()}", MacroCarbs, dim)
            SepMacro("F${fat.roundToInt()}", MacroFat, dim)
          }
        }
      }
    }
  }
}
