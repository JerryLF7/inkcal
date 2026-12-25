package com.jerrylf.inkcal.ui.calo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jerrylf.inkcal.MealDetailActivity
import com.jerrylf.inkcal.data.ChatSessionDto
import kotlinx.coroutines.flow.first

private val SUGGESTIONS =
  listOf(
    "今天摄入了多少热量？",
    "记一下昨天下午吃了包薯片",
    "帮我查查昨天的午餐",
    "最近吃过什么高蛋白食物？",
  )

/**
 * Calo 聊天页，对应 docs/android-app-spec.md §10。
 *
 * 写操作成功后通过 `AppContainer.dataSignal` 广播，记录页订阅后自己重拉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaloScreen(
  snackbarHostState: SnackbarHostState,
  reselectTick: Int = 0,
  viewModel: ChatViewModel = viewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val baseUrl by viewModel.baseUrl.collectAsStateWithLifecycle()
  val context = LocalContext.current

  val listState = rememberLazyListState()

  LaunchedEffect(state.error) {
    state.error?.let {
      snackbarHostState.showSnackbar(it)
      viewModel.consumeError()
    }
  }

  LaunchedEffect(state.info) {
    state.info?.let {
      snackbarHostState.showSnackbar(it)
      viewModel.consumeInfo()
    }
  }

  // 新消息或开始思考时滚到底（等 LazyColumn 完成测量，避免切会话/首屏时 totalItemsCount 仍为 0）
  val expectedItemCount = state.messages.size + if (state.sending) 1 else 0
  LaunchedEffect(state.sessionId, expectedItemCount) {
    if (expectedItemCount > 0) {
      snapshotFlow { listState.layoutInfo.totalItemsCount }
        .first { it >= expectedItemCount }
      listState.animateScrollToItem((expectedItemCount - 1).coerceAtLeast(0))
    }
  }

  // 再次点按 Calo 底栏 Tab 时平滑滚到最新消息
  LaunchedEffect(reselectTick) {
    if (reselectTick > 0) {
      val total = listState.layoutInfo.totalItemsCount
      if (total > 0) listState.animateScrollToItem((total - 1).coerceAtLeast(0))
    }
  }

  // 键盘弹起时，如果原本停在底部附近，顺手把最新一条消息滚到输入框上方
  val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
  LaunchedEffect(imeVisible) {
    if (imeVisible) {
      val info = listState.layoutInfo
      val lastIndex = info.totalItemsCount - 1
      val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
      if (lastIndex >= 0 && lastVisible >= lastIndex - 1) {
        listState.animateScrollToItem(lastIndex)
      }
    }
  }

  Column(modifier = Modifier.fillMaxSize().imePadding()) {
    // 外层 MainScaffold 已消化状态栏 inset，这里必须清零，否则 TopAppBar 会再垫一次
    TopAppBar(
      windowInsets = WindowInsets(0, 0, 0, 0),
      title = { Text("Calo") },
      actions = {
        IconButton(onClick = viewModel::toggleSessions) {
          Icon(Icons.AutoMirrored.Filled.List, contentDescription = "历史会话")
        }
        IconButton(onClick = viewModel::newSession) {
          Icon(Icons.Filled.Add, contentDescription = "新建会话")
        }
      },
    )

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when {
        state.loading && state.messages.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
          }
        }
        state.messages.isEmpty() && !state.sending -> {
          EmptyState(onPick = { viewModel.send(it) }, enabled = !state.sending)
        }
        else -> {
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            items(state.messages, key = { it.id }) { message ->
              if (message.role == "user") {
                UserBubble(message.content)
              } else {
                AssistantMessage(
                  message = message,
                  baseUrl = baseUrl,
                  deleteStates = state.deleteStates,
                  deletingIds = state.deletingIds,
                  onOpenRecord = { record ->
                    context.startActivity(MealDetailActivity.newIntent(context, record))
                  },
                  onConfirmDelete = { assetId -> viewModel.confirmDelete(message.id, assetId) },
                  onCancelDelete = { assetId -> viewModel.cancelDelete(message.id, assetId) },
                )
              }
            }
            if (state.sending) {
              item(key = "thinking") { ThinkingBubble() }
            }
          }
          if (state.loading) {
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
            )
          }
        }
      }
    }

    HorizontalDivider()
    Row(
      modifier = Modifier.fillMaxWidth().padding(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedTextField(
        value = state.draft,
        onValueChange = viewModel::setDraft,
        placeholder = { Text("问 Calo 点什么…") },
        enabled = !state.sending,
        maxLines = 4,
        modifier = Modifier.weight(1f),
      )
      IconButton(
        onClick = { viewModel.send() },
        enabled = state.draft.isNotBlank() && !state.sending,
      ) {
        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
      }
    }
  }

  if (state.showSessions) {
    ModalBottomSheet(onDismissRequest = viewModel::toggleSessions) {
      SessionList(state.sessions, state.sessionId, viewModel::selectSession)
    }
  }
}

@Composable
private fun ThinkingBubble() {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Surface(
      color = MaterialTheme.colorScheme.surfaceVariant,
      shape = MaterialTheme.shapes.medium,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          strokeWidth = 2.dp,
        )
        Text(
          text = "Calo 正在思考…",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun UserBubble(text: String) {
  BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val maxBubbleWidth = maxWidth * 0.85f
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = maxBubbleWidth),
      ) {
        SelectionContainer {
          Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun EmptyState(onPick: (String) -> Unit, enabled: Boolean) {
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text("我是 Calo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text(
      text = "你的饮食助手。可以问我吃了多少、帮我补记一餐、改错的记录，或者查某天的摄入。",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    SUGGESTIONS.forEach { text ->
      AssistChip(onClick = { if (enabled) onPick(text) }, label = { Text(text) })
    }
  }
}

@Composable
private fun SessionList(
  sessions: List<ChatSessionDto>,
  currentId: Int?,
  onSelect: (Int) -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = "历史会话",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
    HorizontalDivider()
    if (sessions.isEmpty()) {
      Text(
        text = "还没有会话",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
      )
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
      ) {
        items(sessions, key = { it.id }) { session ->
          val selected = session.id == currentId
          val timestamp = (session.lastActive ?: session.createdAt).take(16).replace('T', ' ')
          val meta = buildString {
            if (timestamp.isNotBlank()) append(timestamp).append(" · ")
            append("${session.messageCount} 条消息")
          }
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .background(
                  if (selected) MaterialTheme.colorScheme.primaryContainer
                  else Color.Transparent
                )
                .clickable { onSelect(session.id) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = session.title.ifBlank { "新会话" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color =
                  if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                  else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color =
                  if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (selected) {
              Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "当前会话",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
        }
      }
    }
  }
}
