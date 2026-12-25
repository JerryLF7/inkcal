package com.jerrylf.inkcal.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.jerrylf.inkcal.data.DecisionDto
import com.jerrylf.inkcal.data.PhotoDto
import com.jerrylf.inkcal.data.RecordDto
import com.jerrylf.inkcal.domain.Decisions
import com.jerrylf.inkcal.domain.ImageUrl
import com.jerrylf.inkcal.domain.MealGrouping
import com.jerrylf.inkcal.domain.TimeFmt
import com.jerrylf.inkcal.theme.ConfidenceLow
import com.jerrylf.inkcal.theme.MacroCarbs
import com.jerrylf.inkcal.theme.MacroFat
import com.jerrylf.inkcal.theme.MacroProtein
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 两步确认的自动还原时间。 */
private const val ARM_TIMEOUT_MS = 3_000L

/** 重新分析的修正说明占位文案，详情页与长按菜单的表单共用。 */
internal const val REANALYZE_PLACEHOLDER = "修正说明，例：米饭只吃了一半 / 其实是玉米猪肉馅"

/** P/C/F 行，配色与网页端一致。详情页主行与照片分行共用。 */
@Composable
private fun MacroText(p: Double, c: Double, f: Double, style: TextStyle) {
  Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    Text(text = "P${p.roundToInt()}", style = style, color = MacroProtein)
    Text(text = "C${c.roundToInt()}", style = style, color = MacroCarbs)
    Text(text = "F${f.roundToInt()}", style = style, color = MacroFat)
  }
}

/**
 * 餐卡详情页内容本体，对应 docs/android-app-spec.md §8.4。
 *
 * 由独立 `MealDetailActivity` 承载，跨 Activity 预测性返回完全交由 Android 系统 WindowManager Shell
 * 原生渲染；外层 edge-to-edge 铺满窗口，这里自行处理状态栏、导航栏与输入法 inset。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealDetailContent(
  record: RecordDto,
  baseUrl: String,
  decisions: List<DecisionDto>,
  busy: Boolean,
  onClose: () -> Unit,
  onDeleteMeal: () -> Unit,
  onDeletePhoto: (String) -> Unit,
  /** 第二个参数是成功回调：外层在真正更新完成后才调，用于关表单；失败时不调，notes 留着好改。 */
  onReanalyze: (String, () -> Unit) -> Unit,
) {
  val photos = remember(record) { MealGrouping.sortedPhotos(record) }
  val pagerState = rememberPagerState(pageCount = { photos.size })
  val thumbListState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val goToPage: (Int) -> Unit = { index -> scope.launch { pagerState.animateScrollToPage(index) } }

  // 翻页时同步把缩略图条滚到当前页
  LaunchedEffect(pagerState.currentPage, photos.size) {
    if (photos.size > 1 && pagerState.currentPage in photos.indices) {
      thumbListState.animateScrollToItem(pagerState.currentPage)
    }
  }

  var showFullscreen by remember { mutableStateOf(false) }
  var showForm by remember { mutableStateOf(false) }
  var notes by remember { mutableStateOf("") }

  // 两个删除入口各自独立的武装态，互不干扰
  var mealArmed by remember { mutableStateOf(false) }
  var photoArmedId by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(mealArmed) {
    if (mealArmed) {
      delay(ARM_TIMEOUT_MS)
      mealArmed = false
    }
  }
  LaunchedEffect(photoArmedId) {
    if (photoArmedId != null) {
      delay(ARM_TIMEOUT_MS)
      photoArmedId = null
    }
  }

  // 纯文本补录没有图，后端恒 502，所以不给入口
  val canReanalyze =
    photos.any { it.thumbnailUrl.isNotBlank() } || record.replacementImage.isNotBlank()

  Surface(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      // 外层 Scaffold 已清零 contentWindowInsets，这里保留 TopAppBar 默认状态栏 inset
      TopAppBar(
        title = {
          Text(
            text = record.meal.ifBlank { "未命名" },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(onClick = onClose) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
          }
        },
      )

      Column(
        modifier =
          Modifier.fillMaxWidth()
            .weight(1f)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
      ) {
        // 预览图 + 多图翻页：点击进入全屏看图（双指缩放与双击放大在全屏内进行，避免在 4:3 小框内缩放）
        val hasAnyImage = photos.any { photoFullUrl(baseUrl, it, record) != null }
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .aspectRatio(4f / 3f)
              .clipToBounds()
              .background(MaterialTheme.colorScheme.surfaceVariant),
          contentAlignment = Alignment.Center,
        ) {
          if (!hasAnyImage) {
            Text(
              text = record.emoji.ifBlank { "🍽️" },
              style = MaterialTheme.typography.displaySmall,
            )
          } else {
            HorizontalPager(
              state = pagerState,
              modifier = Modifier.fillMaxSize(),
            ) { page ->
              val url = photoFullUrl(baseUrl, photos[page], record)
              AsyncImage(
                model = url,
                contentDescription = "点击全屏查看大图",
                contentScale = ContentScale.Fit,
                modifier =
                  Modifier.fillMaxSize().clickable(enabled = url != null) { showFullscreen = true },
              )
            }
          }

          if (photos.size > 1) {
            Surface(
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            ) {
              Text(
                text = "${pagerState.currentPage + 1} / ${photos.size}",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
          }
        }

        // 缩略图条
        if (photos.size > 1) {
          LazyRow(
            state = thumbListState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
          ) {
            itemsIndexed(photos, key = { _, photo -> photo.assetId }) { index, photo ->
              val selected = index == pagerState.currentPage
              AsyncImage(
                model = ImageUrl.thumbnail(baseUrl, photo.thumbnailUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                  Modifier.size(52.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .then(
                      if (selected) {
                        Modifier.border(
                          width = 2.dp,
                          color = MaterialTheme.colorScheme.primary,
                          shape = MaterialTheme.shapes.small,
                        )
                      } else {
                        Modifier
                      }
                    )
                    .clickable { goToPage(index) },
              )
            }
          }
        }

        Column(
          modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              text = "${record.calories.roundToInt()} kcal",
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.SemiBold,
            )
            if (record.proteinG > 0 || record.carbsG > 0 || record.fatG > 0) {
              Spacer(modifier = Modifier.width(12.dp))
              MacroText(
                p = record.proteinG,
                c = record.carbsG,
                f = record.fatG,
                style = MaterialTheme.typography.labelMedium,
              )
            }
          }
          if (record.mealDetail.isNotBlank()) {
            Text(text = record.mealDetail, style = MaterialTheme.typography.bodyMedium)
          }
          val metaPrefix =
            listOf(TimeFmt.detailTime(record.photoTime), sourceLabel(record))
              .filter { it.isNotBlank() }
              .joinToString(" · ")
          val confText = confidenceLabel(record.confidence)
          Text(
            text =
              buildAnnotatedString {
                if (metaPrefix.isNotBlank()) {
                  append(metaPrefix)
                  if (confText.isNotBlank()) append(" · ")
                }
                if (record.confidence == "low" && confText.isNotBlank()) {
                  withStyle(SpanStyle(color = ConfidenceLow, fontWeight = FontWeight.Medium)) {
                    append(confText)
                  }
                } else {
                  append(confText)
                }
              },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          // 多图组才展示逐张明细
          if (photos.size > 1) {
            HorizontalDivider()
            Text("照片明细", style = MaterialTheme.typography.titleSmall)
            photos.forEachIndexed { index, photo ->
              PhotoRow(
                photo = photo,
                primaryAssetId = record.assetId,
                baseUrl = baseUrl,
                armed = photoArmedId == photo.assetId,
                enabled = !busy,
                onSelect = { goToPage(index) },
                onArm = {
                  showForm = false
                  photoArmedId = if (photoArmedId == photo.assetId) null else photo.assetId
                },
                onConfirm = {
                  photoArmedId = null
                  onDeletePhoto(photo.assetId)
                },
              )
            }
          }

          if (decisions.isNotEmpty()) {
            HorizontalDivider()
            DecisionBlock(decisions)
          }

          HorizontalDivider()

          if (canReanalyze && showForm) {
            OutlinedTextField(
              value = notes,
              onValueChange = { notes = it },
              label = { Text("修正说明") },
              placeholder = { Text(REANALYZE_PLACEHOLDER) },
              minLines = 3,
              enabled = !busy,
              modifier = Modifier.fillMaxWidth(),
            )
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Button(
                onClick = {
                  onReanalyze(notes) {
                    // 成功后关表单并清空（失败时外层不调，notes 原样保留）
                    showForm = false
                    notes = ""
                  }
                },
                enabled = !busy && notes.isNotBlank(),
              ) {
                if (busy) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                  )
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("分析中…（约半分钟）")
                } else {
                  Text("提交")
                }
              }
              TextButton(onClick = { showForm = false }, enabled = !busy) { Text("取消") }
            }
            DeleteMealButton(
              armed = mealArmed,
              enabled = !busy,
              onArm = {
                showForm = false
                mealArmed = true
              },
              onConfirm = {
                mealArmed = false
                onDeleteMeal()
              },
            )
          } else {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              if (canReanalyze) {
                OutlinedButton(
                  onClick = {
                    // 打开表单就解除删除武装态，避免两个危险动作叠在一起
                    mealArmed = false
                    photoArmedId = null
                    showForm = true
                  },
                  enabled = !busy,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  Text("重新分析", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
              DeleteMealButton(
                armed = mealArmed,
                enabled = !busy,
                onArm = {
                  showForm = false
                  mealArmed = true
                },
                onConfirm = {
                  mealArmed = false
                  onDeleteMeal()
                },
                modifier = Modifier.weight(1f),
              )
            }
          }

          if (busy && !showForm) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Text(
                text = "处理中…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Text(
            text = "删除后照片会进忽略列表，cron 不会再同步回来",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
          )
        }
      }
    }
  }

  if (showFullscreen && photos.any { photoFullUrl(baseUrl, it, record) != null }) {
    FullscreenPhotoViewer(
      photos = photos,
      record = record,
      baseUrl = baseUrl,
      initialPage = pagerState.currentPage,
      onPageChanged = { page ->
        if (page != pagerState.currentPage) {
          scope.launch { pagerState.scrollToPage(page) }
        }
      },
      onDismiss = { showFullscreen = false },
    )
  }
}

/**
 * 全屏查看大图弹窗：纯黑底、多图左右翻页、双指缩放（1x–5x）与双击放大（1x ↔ 2.5x）、
 * 未放大时单击或系统返回关闭。仅在点击图片打开，关闭时 `MealDetailActivity` 仍零返回拦截。
 */
@Composable
private fun FullscreenPhotoViewer(
  photos: List<PhotoDto>,
  record: RecordDto,
  baseUrl: String,
  initialPage: Int,
  onPageChanged: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val fullPagerState =
    rememberPagerState(
      initialPage = initialPage.coerceIn(0, (photos.size - 1).coerceAtLeast(0)),
      pageCount = { photos.size },
    )
  var scale by remember { mutableFloatStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  var containerSize by remember { mutableStateOf(IntSize.Zero) }

  LaunchedEffect(fullPagerState.currentPage) {
    scale = 1f
    offset = Offset.Zero
    onPageChanged(fullPagerState.currentPage)
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
      ),
  ) {
    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(Color.Black)
          .onSizeChanged { containerSize = it }
    ) {
      HorizontalPager(
        state = fullPagerState,
        userScrollEnabled = scale <= 1.01f,
        modifier = Modifier.fillMaxSize(),
      ) { page ->
        AsyncImage(
          model = photoFullUrl(baseUrl, photos[page], record),
          contentDescription = null,
          contentScale = ContentScale.Fit,
          modifier =
            Modifier.fillMaxSize()
              .clipToBounds()
              .pointerInput(page) {
                detectTapGestures(
                  onTap = { if (scale <= 1.01f) onDismiss() },
                  onDoubleTap = {
                    if (scale > 1.01f) {
                      scale = 1f
                      offset = Offset.Zero
                    } else {
                      scale = 2.5f
                      offset = Offset.Zero
                    }
                  },
                )
              }
              .pointerInput(page) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                  var zoom = 1f
                  var pan = Offset.Zero
                  var pastTouchSlop = false

                  awaitFirstDown(requireUnconsumed = false)
                  do {
                    val event = awaitPointerEvent()
                    val canceled = event.changes.any { it.isConsumed }
                    if (!canceled) {
                      val pointerCount = event.changes.count { it.pressed }
                      val zoomChange = event.calculateZoom()
                      val panChange = event.calculatePan()

                      if (!pastTouchSlop) {
                        zoom *= zoomChange
                        pan += panChange

                        val centroidSize = event.calculateCentroidSize(useCurrent = false)
                        val zoomMotion = abs(1f - zoom) * centroidSize
                        val panMotion = pan.getDistance()

                        // 未放大时单指拖动不拦截，交给 HorizontalPager 左右翻页
                        val shouldZoom =
                          pointerCount >= 2 &&
                            (zoomMotion > touchSlop || abs(1f - zoom) > 0.01f)
                        val shouldPan = scale > 1.01f && panMotion > touchSlop

                        if (shouldZoom || shouldPan) {
                          pastTouchSlop = true
                        }
                      }

                      if (pastTouchSlop && (pointerCount >= 2 || scale > 1.01f)) {
                        if (zoomChange != 1f || panChange != Offset.Zero) {
                          val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                          val nextOffset =
                            if (nextScale > 1.01f) {
                              clampOffset(
                                offset = offset + panChange,
                                scale = nextScale,
                                containerSize = containerSize,
                              )
                            } else {
                              Offset.Zero
                            }
                          scale = nextScale
                          offset = nextOffset
                        }
                        event.changes.forEach {
                          if (it.positionChanged()) {
                            it.consume()
                          }
                        }
                      }
                    }
                  } while (!canceled && event.changes.any { it.pressed })
                }
              }
              .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y,
              ),
        )
      }

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
        ) {
          Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = "关闭全屏",
            tint = Color.White,
          )
        }
        if (photos.size > 1) {
          Surface(
            color = Color.Black.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.medium,
          ) {
            Text(
              text = "${fullPagerState.currentPage + 1} / ${photos.size}",
              style = MaterialTheme.typography.labelMedium,
              color = Color.White,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DeleteMealButton(
  armed: Boolean,
  enabled: Boolean,
  onArm: () -> Unit,
  onConfirm: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (armed) {
    Button(
      onClick = onConfirm,
      enabled = enabled,
      colors =
        ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.error,
          contentColor = MaterialTheme.colorScheme.onError,
        ),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      modifier = modifier,
    ) {
      Text("确认删除整餐？", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  } else {
    OutlinedButton(
      onClick = onArm,
      enabled = enabled,
      colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      modifier = modifier,
    ) {
      Text("删除整餐", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

private fun clampOffset(offset: Offset, scale: Float, containerSize: IntSize): Offset {
  if (scale <= 1f || containerSize.width == 0 || containerSize.height == 0) return Offset.Zero
  val maxX = (containerSize.width * (scale - 1f)) / 2f
  val maxY = (containerSize.height * (scale - 1f)) / 2f
  return Offset(
    x = offset.x.coerceIn(-maxX, maxX),
    y = offset.y.coerceIn(-maxY, maxY),
  )
}

/** 单张照片一行：缩略图、时间，以及形态 A/B 各自的明细。 */
@Composable
private fun PhotoRow(
  photo: PhotoDto,
  primaryAssetId: String,
  baseUrl: String,
  armed: Boolean,
  enabled: Boolean,
  onSelect: () -> Unit,
  onArm: () -> Unit,
  onConfirm: () -> Unit,
) {
  val mergedZeroRow = MealGrouping.isMergedZeroRow(photo, primaryAssetId)

  Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AsyncImage(
      model = ImageUrl.thumbnail(baseUrl, photo.thumbnailUrl),
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier =
        Modifier.size(40.dp)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.surfaceVariant),
    )

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "${TimeFmt.clock(photo.photoTime)}  ${photo.meal.ifBlank { "—" }}",
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (mergedZeroRow) {
        // 形态 A 从行：四项全 0 表示"已并入主行"，不是没吃（2026-08-29 事故的教训）
        Text(
          text = "已并入整餐估算",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        if (photo.mealDetail.isNotBlank()) {
          Text(
            text = photo.mealDetail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "${photo.calories.roundToInt()} kcal",
            style = MaterialTheme.typography.labelSmall,
          )
          Spacer(modifier = Modifier.width(12.dp))
          MacroText(
            p = photo.proteinG,
            c = photo.carbsG,
            f = photo.fatG,
            style = MaterialTheme.typography.labelSmall,
          )
        }
      }
    }

    if (armed) {
      TextButton(onClick = onConfirm, enabled = enabled) {
        Text("确认?", color = MaterialTheme.colorScheme.error)
      }
    } else {
      // 图标按钮而非文字 "✕"：文字符号没有无障碍语义（TalkBack 读不出"删除"），
      // 字重与基线也跟图标不是一套（Web 端 lightbox 踩过同一个坑，见 AGENTS.md §4）
      IconButton(onClick = onArm, enabled = enabled) {
        Icon(Icons.Filled.Close, contentDescription = "删除这张照片")
      }
    }
  }
}

/** 🤖 AI 决策折叠块（不展示 reasoning，仅保留动作结论与给 Gemini 的提示词）。 */
@Composable
private fun DecisionBlock(decisions: List<DecisionDto>) {
  var expanded by remember { mutableStateOf(false) }

  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .clip(MaterialTheme.shapes.small)
          .clickable { expanded = !expanded }
          .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "🤖 AI 决策（${decisions.size}）",
        style = MaterialTheme.typography.titleSmall,
      )
      Icon(
        imageVector =
          if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
        contentDescription = if (expanded) "收起" else "展开",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (expanded) {
      decisions.forEachIndexed { index, decision ->
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .padding(top = if (index == 0) 4.dp else 0.dp, bottom = 10.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = Decisions.headline(decision),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
          )
          decision.promptForGemini?.takeIf { it.isNotBlank() }?.let { prompt ->
            Text(
              text = "给 Gemini 的提示词",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = prompt, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
    }
  }
}

private fun photoFullUrl(baseUrl: String, photo: PhotoDto, record: RecordDto): String? =
  ImageUrl.full(
    base = baseUrl,
    thumbnailUrl = photo.thumbnailUrl,
    // 替换图只挂在主记录上，从行没有这个字段
    replacementImage = if (photo.assetId == record.assetId) record.replacementImage else "",
  )
