package com.jerrylf.inkcal.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jerrylf.inkcal.data.AppContainer
import com.jerrylf.inkcal.ui.calo.CaloScreen
import com.jerrylf.inkcal.ui.records.RecordsTab
import com.jerrylf.inkcal.ui.settings.SettingsScreen

/** Calo 对话气泡图标（实心），避免为单一图标引入 material-icons-extended。 */
private val ChatBubbleFilled: ImageVector =
  ImageVector.Builder(
      name = "ChatBubbleFilled",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f,
    )
    .apply {
      path(fill = SolidColor(Color.Black)) {
        moveTo(20f, 2f)
        horizontalLineTo(4f)
        curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
        verticalLineTo(22f)
        lineTo(6f, 18f)
        horizontalLineTo(20f)
        curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f)
        verticalLineTo(4f)
        curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
        close()
      }
    }
    .build()

/** Calo 对话气泡图标（描边）。 */
private val ChatBubbleOutlined: ImageVector =
  ImageVector.Builder(
      name = "ChatBubbleOutlined",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f,
    )
    .apply {
      path(fill = SolidColor(Color.Black)) {
        moveTo(20f, 2f)
        horizontalLineTo(4f)
        curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
        verticalLineTo(22f)
        lineTo(6f, 18f)
        horizontalLineTo(20f)
        curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f)
        verticalLineTo(4f)
        curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
        close()
        moveTo(20f, 16f)
        horizontalLineTo(5.17f)
        lineTo(4f, 17.17f)
        verticalLineTo(4f)
        horizontalLineTo(20f)
        verticalLineTo(16f)
        close()
      }
    }
    .build()

/** 三个一级 Tab：选中 filled、未选中 outlined（M3 Navigation bar 规范）。 */
private enum class Tab(
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  Records("记录", Icons.Filled.DateRange, Icons.Outlined.DateRange),
  Calo("Calo", ChatBubbleFilled, ChatBubbleOutlined),
  Settings("设置", Icons.Filled.Settings, Icons.Outlined.Settings),
}

/** fade through 的时序：旧页 90ms 快速淡出，新页延后 90ms 再花 210ms 淡入（合计 300ms）。 */
private const val FadeOutMillis = 90
private const val FadeInMillis = 210

/**
 * 一级 Tab 之间的转场：M3 的 **Top level** 过渡（fade through）——
 * "The exiting screen quickly fades out and then the entering screen fades in."
 *
 * **不要换回方向性滑动**：横向平移是 **Lateral** 的语汇，属于同级可横滑的内容；
 * 点底部导航栏切换目的地必须用 Top level 过渡（M3 Navigation bar 规范原文）。
 */
private fun topLevelFadeThrough(): ContentTransform =
  ContentTransform(
    targetContentEnter = fadeIn(tween(durationMillis = FadeInMillis, delayMillis = FadeOutMillis)),
    initialContentExit = fadeOut(tween(durationMillis = FadeOutMillis)),
  )

/**
 * 一级导航骨架：底部 Tab + `SaveableStateHolder`（切换保留各 Tab 滚动与表单状态）。
 *
 * 二级餐卡详情页已拆为独立 `MealDetailActivity`，由 Android 系统 WindowManager Shell
 * 原生接管跨 Activity 预测性返回；从详情页删除整餐返回时，通过 `AppContainer.globalMessages`
 * 在这里的 `SnackbarHost` 展示反馈。
 */
@Composable
fun MainScaffold(viewModel: AppViewModel) {
  var currentTab by rememberSaveable { mutableStateOf(Tab.Records) }
  var recordsReselectTick by rememberSaveable { mutableIntStateOf(0) }
  var caloReselectTick by rememberSaveable { mutableIntStateOf(0) }

  val saveableStateHolder = rememberSaveableStateHolder()
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current
  val container = remember(context) { AppContainer.of(context) }
  val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

  LaunchedEffect(container) {
    container.globalMessages.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  Scaffold(
    snackbarHost = {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier =
          Modifier.windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars)),
      )
    },
    bottomBar = {
      if (!imeVisible) {
        NavigationBar {
          Tab.entries.forEach { tab ->
            val selected = currentTab == tab
            NavigationBarItem(
              selected = selected,
              onClick = {
                if (!selected) {
                  currentTab = tab
                } else {
                  when (tab) {
                    Tab.Records -> recordsReselectTick += 1
                    Tab.Calo -> caloReselectTick += 1
                    Tab.Settings -> Unit
                  }
                }
              },
              icon = {
                Icon(
                  imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                  contentDescription = null,
                )
              },
              label = { Text(tab.label) },
            )
          }
        }
      }
    },
  ) { inner ->
    AnimatedContent(
      targetState = currentTab,
      transitionSpec = { topLevelFadeThrough() },
      // consumeWindowInsets 避免子页 imePadding() 重复叠加 NavigationBar 高度
      modifier = Modifier.padding(inner).consumeWindowInsets(inner),
      label = "tab_fade_through",
    ) { tab ->
      saveableStateHolder.SaveableStateProvider(key = tab.name) {
        when (tab) {
          Tab.Records ->
            RecordsTab(
              snackbarHostState = snackbarHostState,
              reselectTick = recordsReselectTick,
            )
          Tab.Calo ->
            CaloScreen(
              snackbarHostState = snackbarHostState,
              reselectTick = caloReselectTick,
            )
          Tab.Settings ->
            SettingsScreen(
              appViewModel = viewModel,
              snackbarHostState = snackbarHostState,
            )
        }
      }
    }
  }
}
