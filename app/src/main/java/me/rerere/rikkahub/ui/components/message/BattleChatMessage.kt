package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MessageNode
import java.util.Locale

@Composable
fun BattleModelIndicator(
    currentPage: Int,
    modelAName: String,
    modelBName: String,
    onPageChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { onPageChange(0) },
            enabled = currentPage != 0,
        ) {
            Icon(
                imageVector = HugeIcons.ArrowLeft01,
                contentDescription = "Previous model",
                modifier = Modifier.size(18.dp),
            )
        }

        Text(
            text = if (currentPage == 0) modelAName else modelBName,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )

        IconButton(
            onClick = { onPageChange(1) },
            enabled = currentPage != 1,
        ) {
            Icon(
                imageVector = HugeIcons.ArrowRight01,
                contentDescription = "Next model",
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun BattleChatMessage(
    node: MessageNode,
    modelA: Model?,
    modelB: Model?,
    loading: Boolean = false,
    assistant: Assistant? = null,
    lastMessage: Boolean = false,
    onRegenerate: (String) -> Unit,
    onSwitchToDirect: (String) -> Unit,
    onUpdate: (MessageNode) -> Unit,
    onFork: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 2 })

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        BattleModelIndicator(
            currentPage = pagerState.currentPage,
            modelAName = modelA?.displayName ?: "Model A",
            modelBName = modelB?.displayName ?: "Model B",
            onPageChange = { page ->
                scope.launch { pagerState.animateScrollToPage(page) }
            },
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val slot = if (page == 0) "a" else "b"
            val slotMessages = node.battleSlots[slot] ?: emptyList()
            val selectIndex = node.battleSelectIndex[slot] ?: 0
            val model = if (page == 0) modelA else modelB

            if (slotMessages.isNotEmpty()) {
                val syntheticNode = MessageNode(
                    id = node.id,
                    messages = slotMessages,
                    selectIndex = selectIndex,
                    isFavorite = node.isFavorite,
                )

                Column {
                    ChatMessage(
                        node = syntheticNode,
                        loading = loading,
                        model = model,
                        assistant = assistant,
                        lastMessage = lastMessage,
                        onFork = onFork,
                        onRegenerate = { onRegenerate(slot) },
                        onEdit = onEdit,
                        onShare = onShare,
                        onDelete = onDelete,
                        onUpdate = onUpdate,
                        isFavorite = isFavorite,
                        onToggleFavorite = onToggleFavorite,
                        onTranslate = onTranslate,
                        onClearTranslation = onClearTranslation,
                    )

                    TextButton(
                        onClick = { onSwitchToDirect(slot) },
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = 8.dp),
                    ) {
                        Text("Use this model")
                    }
                }
            }
        }
    }
}
