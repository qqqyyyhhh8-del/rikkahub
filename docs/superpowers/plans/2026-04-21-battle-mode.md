# Battle Mode Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Battle mode that lets users compare two AI models side-by-side in a single conversation, with independent contexts, swipeable reply navigation, and seamless Direct/Battle mode switching.

**Architecture:** Extend `Conversation` and `MessageNode` data models with battle-specific fields (battleMode, battleModelA/B, battleSlots). The generation flow in `ChatService` is extended to launch two concurrent coroutine jobs in Battle mode. A new `BattleChatMessage` composable uses `HorizontalPager` for swipeable reply display. Entry points: long-press on new-chat button, and "Compare with Model" in message action menu.

**Tech Stack:** Kotlin, Jetpack Compose (HorizontalPager from Foundation), Kotlinx Serialization, Koin DI, Room (no migration needed — JSON blob storage)

---

## File Structure

### New Files
- `app/src/main/java/me/rerere/rikkahub/ui/components/message/BattleChatMessage.kt` — Battle reply view with HorizontalPager, model indicator, arrow navigation
- `app/src/main/java/me/rerere/rikkahub/ui/components/message/BattleModelIndicator.kt` — Top indicator bar showing model name + left/right arrows

### Modified Files
- `app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt` — Add `battleMode`, `battleModelA`, `battleModelB` to `Conversation`; add `battleSlots` to `MessageNode`; add battle-aware context helpers
- `app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt` — Add `battleGenerationJobs` map for concurrent generation
- `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt` — Add `sendBattleMessage()`, `handleBattleMessageComplete()`, `compareWithModel()`, `switchToDirectMode()`, `stopBattleGeneration()`
- `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatVM.kt` — Add VM methods for battle operations
- `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatPage.kt` — Long-press on new-chat button; pass battle state to ChatInput; add compare/switch callbacks
- `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt` — Dual ModelSelector in Battle mode
- `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatList.kt` — Render `BattleChatMessage` for nodes with non-empty `battleSlots`
- `app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessageActions.kt` — Add "Compare with Model" action; add "Use this model" action in Battle mode

---

## Task 1: Extend Data Models

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt`

- [ ] **Step 1: Add battle fields to Conversation**

In `Conversation.kt`, add three fields to the `Conversation` data class (after `newConversation`):

```kotlin
@Serializable
data class Conversation(
    val id: Uuid = Uuid.random(),
    val assistantId: Uuid,
    val title: String = "",
    val messageNodes: List<MessageNode>,
    val chatSuggestions: List<String> = emptyList(),
    val isPinned: Boolean = false,
    @Serializable(with = InstantSerializer::class)
    val createAt: Instant = Instant.now(),
    @Serializable(with = InstantSerializer::class)
    val updateAt: Instant = Instant.now(),
    @Transient
    val newConversation: Boolean = false,
    // Battle mode
    val battleMode: Boolean = false,
    val battleModelA: Uuid? = null,
    val battleModelB: Uuid? = null,
)
```

- [ ] **Step 2: Add battleSlots to MessageNode**

Add the `battleSlots` field and a `battleSelectIndex` field to `MessageNode`:

```kotlin
@Serializable
data class MessageNode(
    val id: Uuid = Uuid.random(),
    val messages: List<UIMessage>,
    val selectIndex: Int = 0,
    @Transient
    val isFavorite: Boolean = false,
    val battleSlots: Map<String, List<UIMessage>> = emptyMap(),
    val battleSelectIndex: Map<String, Int> = emptyMap(),
)
```

`battleSlots` maps `"a"` / `"b"` to a list of UIMessages (supports regeneration branching within a slot). `battleSelectIndex` maps `"a"` / `"b"` to the selected index within each slot's list.

- [ ] **Step 3: Add helper methods for battle context**

Add these helper methods/properties to `MessageNode`:

```kotlin
fun getBattleMessage(slot: String): UIMessage? {
    val messages = battleSlots[slot] ?: return null
    val index = battleSelectIndex[slot] ?: 0
    return messages.getOrNull(index)
}

val hasBattleSlots: Boolean get() = battleSlots.isNotEmpty()
```

Add a helper to `Conversation` to build context for a specific battle slot:

```kotlin
fun currentMessagesForSlot(slot: String): List<UIMessage> {
    return messageNodes.mapNotNull { node ->
        if (node.hasBattleSlots) {
            node.getBattleMessage(slot)
        } else {
            node.messages.getOrNull(node.selectIndex)
        }
    }
}
```

- [ ] **Step 4: Add updateBattleSlot helper to Conversation**

Add a method to update a battle slot's messages during streaming:

```kotlin
fun updateBattleSlot(slot: String, message: UIMessage): Conversation {
    val newNodes = this.messageNodes.toMutableList()
    val lastNode = newNodes.lastOrNull() ?: return this

    val slotMessages = lastNode.battleSlots[slot]?.toMutableList() ?: mutableListOf()
    val selectIndex = lastNode.battleSelectIndex[slot] ?: 0

    if (slotMessages.any { it.id == message.id }) {
        slotMessages[slotMessages.indexOfFirst { it.id == message.id }] = message
    } else {
        slotMessages.add(message)
    }

    val newBattleSlots = lastNode.battleSlots.toMutableMap()
    newBattleSlots[slot] = slotMessages

    val newBattleSelectIndex = lastNode.battleSelectIndex.toMutableMap()
    if (!newBattleSelectIndex.containsKey(slot)) {
        newBattleSelectIndex[slot] = slotMessages.lastIndex
    } else if (slotMessages.size > (lastNode.battleSlots[slot]?.size ?: 0)) {
        newBattleSelectIndex[slot] = slotMessages.lastIndex
    }

    newNodes[newNodes.lastIndex] = lastNode.copy(
        battleSlots = newBattleSlots,
        battleSelectIndex = newBattleSelectIndex,
    )

    return this.copy(messageNodes = newNodes)
}
```

- [ ] **Step 5: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL (or only pre-existing warnings)

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt
git commit -m "feat(battle): extend Conversation and MessageNode with battle mode fields"
```

---

## Task 2: Extend ConversationSession for Concurrent Jobs

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt`

- [ ] **Step 1: Add battle generation jobs map**

Add a map to track concurrent battle generation jobs:

```kotlin
class ConversationSession(
    val id: Uuid,
    initial: Conversation,
    private val scope: CoroutineScope,
    private val onIdle: (Uuid) -> Unit,
) {
    val state = MutableStateFlow(initial)
    private val refCount = AtomicInteger(0)

    private val _generationJob = MutableStateFlow<Job?>(null)
    val generationJob: StateFlow<Job?> = _generationJob.asStateFlow()

    // Battle mode: concurrent jobs per slot
    private val _battleJobs = ConcurrentHashMap<String, Job>()

    val isGenerating: Boolean get() = _generationJob.value?.isActive == true || _battleJobs.values.any { it.isActive }
    val isInUse: Boolean get() = refCount.get() > 0 || isGenerating

    // ... existing acquire/release/withRef methods unchanged ...

    fun setBattleJob(slot: String, job: Job) {
        _battleJobs[slot]?.cancel()
        _battleJobs[slot] = job
        job.invokeOnCompletion {
            _battleJobs.remove(slot)
            if (refCount.get() <= 0 && !isGenerating) {
                scheduleIdleCheck()
            }
        }
    }

    fun getBattleJob(slot: String): Job? = _battleJobs[slot]

    fun cancelBattleJobs() {
        _battleJobs.values.forEach { it.cancel() }
        _battleJobs.clear()
    }

    fun cancelBattleJob(slot: String) {
        _battleJobs[slot]?.cancel()
        _battleJobs.remove(slot)
    }
```

- [ ] **Step 2: Update cleanup to cancel battle jobs**

Update the `cleanup()` method:

```kotlin
fun cleanup() {
    _generationJob.value?.cancel()
    _generationJob.value = null
    cancelBattleJobs()
    idleCheckJob?.cancel()
    idleCheckJob = null
}
```

- [ ] **Step 3: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt
git commit -m "feat(battle): add concurrent battle job management to ConversationSession"
```

---

## Task 3: Extend ChatService with Battle Generation

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt`

- [ ] **Step 1: Add sendBattleMessage method**

Add a new method in `ChatService` that sends a message and triggers dual model generation:

```kotlin
fun sendBattleMessage(conversationId: Uuid, content: List<UIMessagePart>) {
    if (content.isEmptyInputMessage()) return

    val session = getOrCreateSession(conversationId)
    session.getJob()?.cancel()
    session.cancelBattleJobs()
    val processedContent = preprocessUserInputParts(content)

    val job = appScope.launch {
        try {
            val currentConversation = session.state.value

            // Add user message to messageNodes (shared by both models)
            val userMessage = UIMessage(
                role = MessageRole.USER,
                parts = processedContent,
            )
            val userNode = userMessage.toMessageNode()

            // Create a battle node with empty slots for assistant replies
            val assistantMessageA = UIMessage(
                role = MessageRole.ASSISTANT,
                parts = emptyList(),
                modelId = currentConversation.battleModelA,
            )
            val assistantMessageB = UIMessage(
                role = MessageRole.ASSISTANT,
                parts = emptyList(),
                modelId = currentConversation.battleModelB,
            )
            val battleNode = MessageNode(
                messages = emptyList(),
                battleSlots = mapOf(
                    "a" to listOf(assistantMessageA),
                    "b" to listOf(assistantMessageB),
                ),
                battleSelectIndex = mapOf("a" to 0, "b" to 0),
            )

            val newConversation = currentConversation.copy(
                messageNodes = currentConversation.messageNodes + userNode + battleNode,
            )
            saveConversation(conversationId, newConversation)

            // Launch two concurrent generation jobs
            launchBattleGeneration(conversationId, "a")
            launchBattleGeneration(conversationId, "b")

            _generationDoneFlow.emit(conversationId)
        } catch (e: Exception) {
            e.printStackTrace()
            addError(e, conversationId, title = context.getString(R.string.error_title_send_message))
        }
    }
    session.setJob(job)
}
```

- [ ] **Step 2: Add launchBattleGeneration helper**

Add a helper that launches generation for a single battle slot:

```kotlin
private fun launchBattleGeneration(conversationId: Uuid, slot: String) {
    val session = getOrCreateSession(conversationId)

    val job = appScope.launch {
        try {
            val settings = settingsStore.settingsFlow.first()
            val conversation = getConversationFlow(conversationId).value
            val modelId = if (slot == "a") conversation.battleModelA else conversation.battleModelB
            val model = settings.findModelById(modelId ?: return@launch) ?: return@launch
            val assistant = settings.getCurrentAssistant()

            val contextMessages = conversation.currentMessagesForSlot(slot).dropLast(1)

            generationHandler.generateText(
                settings = settings,
                model = model,
                messages = contextMessages,
                assistant = assistant,
                memories = if (assistant.useGlobalMemory) {
                    memoryRepository.getGlobalMemories()
                } else {
                    memoryRepository.getMemoriesOfAssistant(settings.assistantId.toString())
                },
                inputTransformers = buildList {
                    addAll(inputTransformers)
                    add(templateTransformer)
                },
                outputTransformers = outputTransformers,
                tools = emptyList(),
            ).collect { chunk ->
                when (chunk) {
                    is GenerationChunk.Messages -> {
                        val lastMessage = chunk.messages.lastOrNull() ?: return@collect
                        val updatedConversation = getConversationFlow(conversationId).value
                            .updateBattleSlot(slot, lastMessage)
                        updateConversation(conversationId, updatedConversation)
                    }
                }
            }
        } catch (e: Exception) {
            if (e !is CancellationException) {
                e.printStackTrace()
                addError(e, conversationId, title = "Battle generation error (Model ${slot.uppercase()})")
            }
        }
    }
    session.setBattleJob(slot, job)
}
```

- [ ] **Step 3: Add compareWithModel method**

This handles the "Compare with Model" action from Direct mode:

```kotlin
fun compareWithModel(conversationId: Uuid, messageId: Uuid, modelBId: Uuid) {
    val session = getOrCreateSession(conversationId)
    session.getJob()?.cancel()

    val job = appScope.launch {
        try {
            val conversation = session.state.value
            val settings = settingsStore.settingsFlow.first()

            // Find the node containing this message
            val nodeIndex = conversation.messageNodes.indexOfFirst { node ->
                node.messages.any { it.id == messageId }
            }
            if (nodeIndex == -1) return@launch

            val node = conversation.messageNodes[nodeIndex]
            val message = node.messages.first { it.id == messageId }
            val originalModelId = message.modelId ?: settings.getCurrentChatModel()?.id ?: return@launch

            // Move the existing reply into battleSlots["a"]
            val updatedNode = node.copy(
                messages = emptyList(),
                selectIndex = 0,
                battleSlots = mapOf(
                    "a" to listOf(message),
                    "b" to listOf(
                        UIMessage(
                            role = MessageRole.ASSISTANT,
                            parts = emptyList(),
                            modelId = modelBId,
                        )
                    ),
                ),
                battleSelectIndex = mapOf("a" to 0, "b" to 0),
            )

            val updatedNodes = conversation.messageNodes.toMutableList()
            updatedNodes[nodeIndex] = updatedNode

            val updatedConversation = conversation.copy(
                messageNodes = updatedNodes,
                battleMode = true,
                battleModelA = originalModelId,
                battleModelB = modelBId,
            )
            saveConversation(conversationId, updatedConversation)

            // Build context up to this node (excluding the battle node itself)
            // and generate for model B only
            launchBattleGeneration(conversationId, "b")

            _generationDoneFlow.emit(conversationId)
        } catch (e: Exception) {
            addError(e, conversationId, title = context.getString(R.string.error_title_generation))
        }
    }
    session.setJob(job)
}
```

- [ ] **Step 4: Add switchToDirectMode method**

```kotlin
fun switchToDirectMode(conversationId: Uuid, selectedSlot: String) {
    val session = getOrCreateSession(conversationId)
    session.cancelBattleJobs()

    appScope.launch {
        val conversation = session.state.value
        val selectedModelId = if (selectedSlot == "a") conversation.battleModelA else conversation.battleModelB

        val updatedConversation = conversation.copy(
            battleMode = false,
            battleModelA = null,
            battleModelB = null,
        )

        // Update the assistant's chatModelId to the selected model
        if (selectedModelId != null) {
            val settings = settingsStore.settingsFlow.first()
            val assistant = settings.getCurrentAssistant()
            settingsStore.update { s ->
                s.copy(
                    assistants = s.assistants.map {
                        if (it.id == assistant.id) it.copy(chatModelId = selectedModelId) else it
                    }
                )
            }
        }

        saveConversation(conversationId, updatedConversation)
    }
}
```

- [ ] **Step 5: Add regenerateBattleSlot method**

```kotlin
fun regenerateBattleSlot(conversationId: Uuid, slot: String) {
    val session = getOrCreateSession(conversationId)
    session.cancelBattleJob(slot)
    launchBattleGeneration(conversationId, slot)
}
```

- [ ] **Step 6: Add stopBattleGeneration method**

```kotlin
suspend fun stopBattleGeneration(conversationId: Uuid, slot: String? = null) {
    val session = sessions[conversationId] ?: return
    if (slot != null) {
        val job = session.getBattleJob(slot) ?: return
        job.cancel()
        runCatching { job.join() }
    } else {
        session.cancelBattleJobs()
    }
}
```

- [ ] **Step 7: Update sendMessage to detect battle mode**

At the beginning of `sendMessage()`, check if the conversation is in battle mode and delegate:

```kotlin
fun sendMessage(conversationId: Uuid, content: List<UIMessagePart>, answer: Boolean = true) {
    if (content.isEmptyInputMessage()) return

    val session = getOrCreateSession(conversationId)
    val conversation = session.state.value

    // Delegate to battle flow if in battle mode
    if (conversation.battleMode && answer) {
        sendBattleMessage(conversationId, content)
        return
    }

    // ... existing code unchanged ...
}
```

- [ ] **Step 8: Update stopGeneration to handle battle mode**

Update `stopGeneration()`:

```kotlin
suspend fun stopGeneration(conversationId: Uuid) {
    val session = sessions[conversationId] ?: return

    // Stop battle jobs if any
    session.cancelBattleJobs()

    val job = session.getJob() ?: return
    job.cancel()
    runCatching { job.join() }

    // ... rest of existing code unchanged (finishPendingTools etc.) ...
}
```

- [ ] **Step 9: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 10: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/service/ChatService.kt
git commit -m "feat(battle): add battle generation, compare, and mode switching to ChatService"
```

---

## Task 4: Extend ChatVM with Battle Operations

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatVM.kt`

- [ ] **Step 1: Add battle-related VM methods**

Add these methods to `ChatVM`:

```kotlin
fun compareWithModel(messageId: Uuid, modelBId: Uuid) {
    analytics.logEvent("ai_compare_with_model", null)
    chatService.compareWithModel(_conversationId, messageId, modelBId)
}

fun switchToDirectMode(selectedSlot: String) {
    analytics.logEvent("ai_switch_to_direct", null)
    chatService.switchToDirectMode(_conversationId, selectedSlot)
}

fun regenerateBattleSlot(slot: String) {
    analytics.logEvent("ai_regenerate_battle_slot", null)
    chatService.regenerateBattleSlot(_conversationId, slot)
}

fun setBattleModel(slot: String, model: Model) {
    viewModelScope.launch {
        val conversation = conversation.value
        val updatedConversation = if (slot == "a") {
            conversation.copy(battleModelA = model.id)
        } else {
            conversation.copy(battleModelB = model.id)
        }
        chatService.saveConversation(_conversationId, updatedConversation)
    }
}
```

- [ ] **Step 2: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatVM.kt
git commit -m "feat(battle): add battle mode VM methods"
```

---

## Task 5: Create BattleChatMessage UI Component

**Files:**
- Create: `app/src/main/java/me/rerere/rikkahub/ui/components/message/BattleChatMessage.kt`

- [ ] **Step 1: Create BattleModelIndicator composable**

Create the file `BattleChatMessage.kt` with the indicator bar that shows model name and arrows:

```kotlin
package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.data.model.MessageNode
import java.util.Locale

@Composable
fun BattleModelIndicator(
    currentPage: Int,
    modelAName: String,
    modelBName: String,
    onPageChange: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()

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
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
```

- [ ] **Step 2: Create BattleChatMessage composable**

Add the main `BattleChatMessage` composable in the same file:

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BattleChatMessage(
    node: MessageNode,
    modelA: Model?,
    modelB: Model?,
    loading: Boolean = false,
    assistant: me.rerere.rikkahub.data.model.Assistant? = null,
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
            val message = node.getBattleMessage(slot)
            val model = if (page == 0) modelA else modelB

            if (message != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                ) {
                    MessagePartsBlock(
                        message = message,
                        loading = loading,
                        model = model,
                        assistant = assistant,
                    )

                    ChatMessageActionButtons(
                        message = message,
                        node = node,
                        onUpdate = onUpdate,
                        onRegenerate = { onRegenerate(slot) },
                        onOpenActionSheet = {
                            // Will be handled by parent — for now use existing pattern
                        },
                        onTranslate = onTranslate,
                        onClearTranslation = onClearTranslation,
                    )

                    // "Use this model" button
                    TextButton(
                        onClick = { onSwitchToDirect(slot) },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text("Use this model")
                    }
                }
            }
        }
    }
}
```

- [ ] **Step 3: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/components/message/BattleChatMessage.kt
git commit -m "feat(battle): add BattleChatMessage with HorizontalPager"
```

---

## Task 6: Add "Compare with Model" to Message Actions

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessageActions.kt`

- [ ] **Step 1: Add onCompareWithModel callback to ChatMessageActionsSheet**

Add a new parameter and card to `ChatMessageActionsSheet`:

```kotlin
@Composable
fun ChatMessageActionsSheet(
    message: UIMessage,
    model: Model?,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onFork: () -> Unit,
    onSelectAndCopy: () -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onWebViewPreview: () -> Unit,
    onCompareWithModel: (() -> Unit)? = null,  // NEW
    onDismissRequest: () -> Unit
)
```

Add this card after the "Create Fork" card and before the "Favorite" card (around line 390):

```kotlin
// Compare with Model (only for assistant messages in direct mode)
if (onCompareWithModel != null) {
    Card(
        onClick = {
            onDismissRequest()
            onCompareWithModel()
        },
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth()
        ) {
            Icon(
                imageVector = HugeIcons.GitCompare,
                contentDescription = null,
                modifier = Modifier.padding(4.dp)
            )
            Text(
                text = "Compare with Model",
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
```

Note: Check available HugeIcons. If `GitCompare` is not available, use an appropriate icon like `SwitchHorizontal01` or `ArrowDataTransferHorizontal`. Search the icon set by running `grep -r "GitCompare\|SwitchHorizontal\|ArrowDataTransfer" ai/` or check the HugeIcons package. Use whichever icon best represents "compare".

- [ ] **Step 2: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessageActions.kt
git commit -m "feat(battle): add Compare with Model option to message actions"
```

---

## Task 7: Update ChatInput for Dual Model Selector

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt`

- [ ] **Step 1: Add battle mode parameters to ChatInput**

Add new parameters to the `ChatInput` composable signature:

```kotlin
@Composable
fun ChatInput(
    // ... existing params ...
    battleMode: Boolean = false,
    battleModelA: Uuid? = null,
    battleModelB: Uuid? = null,
    onUpdateBattleModelA: ((Model) -> Unit)? = null,
    onUpdateBattleModelB: ((Model) -> Unit)? = null,
)
```

- [ ] **Step 2: Add second ModelSelector when in battle mode**

Find where `ModelSelector` is rendered in the icons row of `ChatInput`. When `battleMode` is true, render two `ModelSelector` instances side-by-side instead of one:

```kotlin
if (battleMode) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ModelSelector(
            modelId = battleModelA,
            providers = settings.providers,
            type = ModelType.CHAT,
            onSelect = { onUpdateBattleModelA?.invoke(it) },
            modifier = Modifier.weight(1f),
        )
        ModelSelector(
            modelId = battleModelB,
            providers = settings.providers,
            type = ModelType.CHAT,
            onSelect = { onUpdateBattleModelB?.invoke(it) },
            modifier = Modifier.weight(1f),
        )
    }
} else {
    // existing single ModelSelector
}
```

- [ ] **Step 3: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt
git commit -m "feat(battle): add dual model selector in ChatInput for battle mode"
```

---

## Task 8: Update ChatList to Render Battle Nodes

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatList.kt`

- [ ] **Step 1: Add battle callbacks to ChatList parameters**

Add these new parameters to the `ChatList` composable:

```kotlin
@Composable
fun ChatList(
    // ... existing params ...
    onRegenerateBattleSlot: ((String) -> Unit)? = null,
    onSwitchToDirect: ((String) -> Unit)? = null,
    onCompareWithModel: ((UIMessage) -> Unit)? = null,
)
```

- [ ] **Step 2: Conditionally render BattleChatMessage**

In the `itemsIndexed` block where `ChatMessage` is rendered for each node, add a condition: if the node has non-empty `battleSlots`, render `BattleChatMessage` instead of `ChatMessage`:

```kotlin
itemsIndexed(conversation.messageNodes, key = { _, node -> node.id }) { index, node ->
    if (node.hasBattleSlots) {
        BattleChatMessage(
            node = node,
            modelA = settings.findModelById(conversation.battleModelA),
            modelB = settings.findModelById(conversation.battleModelB),
            loading = loading && index == conversation.messageNodes.lastIndex,
            assistant = assistant,
            onRegenerate = { slot -> onRegenerateBattleSlot?.invoke(slot) },
            onSwitchToDirect = { slot -> onSwitchToDirect?.invoke(slot) },
            onUpdate = { onUpdateMessage(it) },
            onFork = { /* handled by node's current message */ },
            onEdit = { /* not applicable for battle nodes */ },
            onShare = { /* not applicable for battle nodes */ },
            onDelete = { /* handled at node level */ },
            isFavorite = node.isFavorite,
            onToggleFavorite = { onToggleFavorite(node) },
            onTranslate = onTranslate,
            onClearTranslation = onClearTranslation,
        )
    } else {
        // existing ChatMessage rendering
        ChatMessage(
            node = node,
            // ... existing params ...
        )
    }
}
```

Note: The actual rendering code in `ChatList.kt` may be structured differently (with `ChatListNormal` inner composable, multi-select mode, etc.). Follow the existing pattern and insert the battle check at the appropriate level.

- [ ] **Step 3: Pass onCompareWithModel to ChatMessage**

For non-battle nodes with assistant messages in direct mode, pass `onCompareWithModel` through to `ChatMessageActionsSheet` so the "Compare with Model" option appears in the three-dot menu.

- [ ] **Step 4: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatList.kt
git commit -m "feat(battle): render BattleChatMessage for battle nodes in ChatList"
```

---

## Task 9: Update ChatPage with Battle Entry Point

**Files:**
- Modify: `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatPage.kt`

- [ ] **Step 1: Add long-press handler to new chat button**

In `TopBar`, replace the "New Chat" `IconButton` with a `combinedClickable` version:

```kotlin
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

// In TopBar actions:
var showBattleMenu by remember { mutableStateOf(false) }

Box {
    IconButton(
        onClick = { onNewChat(false) },
        modifier = Modifier.combinedClickable(
            onClick = { onNewChat(false) },
            onLongClick = {
                showBattleMenu = true
            },
        )
    ) {
        Icon(HugeIcons.MessageAdd01, "New Message")
    }

    DropdownMenu(
        expanded = showBattleMenu,
        onDismissRequest = { showBattleMenu = false },
    ) {
        DropdownMenuItem(
            text = { Text("Direct") },
            onClick = {
                showBattleMenu = false
                onNewChat(false)
            }
        )
        DropdownMenuItem(
            text = { Text("Battle") },
            onClick = {
                showBattleMenu = false
                onNewChat(true)
            }
        )
    }
}
```

Update `onNewChat` callback type from `() -> Unit` to `(Boolean) -> Unit` where the boolean indicates battle mode.

- [ ] **Step 2: Update ChatPageContent to handle battle new chat**

In `ChatPageContent`, update the `onNewChat` callback:

```kotlin
onNewChat = { isBattle ->
    val newId = Uuid.random()
    if (isBattle) {
        // Create a battle conversation
        vm.updateConversation(
            Conversation.ofId(
                id = newId,
                assistantId = setting.getCurrentAssistant().id,
            ).copy(battleMode = true)
        )
    }
    navigateToChatPage(navController, chatId = newId)
}
```

- [ ] **Step 3: Wire battle callbacks through ChatPageContent**

Pass the battle-related callbacks from `ChatPageContent` to `ChatList` and `ChatInput`:

```kotlin
// In ChatInput call:
ChatInput(
    // ... existing params ...
    battleMode = conversation.battleMode,
    battleModelA = conversation.battleModelA,
    battleModelB = conversation.battleModelB,
    onUpdateBattleModelA = { vm.setBattleModel("a", it) },
    onUpdateBattleModelB = { vm.setBattleModel("b", it) },
)

// In ChatList call:
ChatList(
    // ... existing params ...
    onRegenerateBattleSlot = { slot -> vm.regenerateBattleSlot(slot) },
    onSwitchToDirect = { slot -> vm.switchToDirectMode(slot) },
    onCompareWithModel = { message ->
        // Show model selector dialog, then call vm.compareWithModel()
    },
)
```

- [ ] **Step 4: Add model selector dialog for Compare with Model**

Add a state variable and dialog for selecting the comparison model:

```kotlin
var compareModelMessage by remember { mutableStateOf<UIMessage?>(null) }

// In the ChatList onCompareWithModel callback:
onCompareWithModel = { message ->
    compareModelMessage = message
},

// After ChatList, show the model selector dialog:
if (compareModelMessage != null) {
    ModelSelectorDialog(
        providers = setting.providers,
        onSelect = { model ->
            vm.compareWithModel(compareModelMessage!!.id, model.id)
            compareModelMessage = null
        },
        onDismiss = { compareModelMessage = null },
    )
}
```

Note: `ModelSelectorDialog` may need to be created as a wrapper around `ModelSelector` that shows in a dialog/bottom sheet. Alternatively, reuse the existing model selection bottom sheet pattern from the codebase.

- [ ] **Step 5: Verify build compiles**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew :app:compileDebugKotlin 2>&1 | tail -20`

Expected: BUILD SUCCESSFUL

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatPage.kt
git commit -m "feat(battle): add battle mode entry points and wiring in ChatPage"
```

---

## Task 10: Integration Testing and Polish

**Files:**
- Various files from previous tasks

- [ ] **Step 1: Verify full build**

Run: `cd /data/data/com.termux/files/home/Projects/rikkahub && ./gradlew assembleDebug 2>&1 | tail -30`

Expected: BUILD SUCCESSFUL with APK output in `app/build/outputs/apk/debug/`

- [ ] **Step 2: Fix any compilation errors**

If there are compilation errors, fix them one by one. Common issues:
- Missing imports (HugeIcons, Compose Foundation Pager)
- Parameter mismatches between caller and callee
- Type mismatches in callback signatures

- [ ] **Step 3: Verify serialization compatibility**

The new fields all have default values, so existing conversations should deserialize without issues. However, verify by:
1. Checking that `Conversation` and `MessageNode` have `@Serializable` annotation
2. Checking that `battleSlots: Map<String, List<UIMessage>>` serializes correctly (Kotlinx Serialization supports this natively)
3. Checking that `battleSelectIndex: Map<String, Int>` serializes correctly

- [ ] **Step 4: Commit any fixes**

```bash
git add -A
git commit -m "fix(battle): resolve compilation issues and polish"
```
