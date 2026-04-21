# Battle Mode Design Spec

## Overview

Battle mode allows users to compare two AI models side-by-side in a single conversation. Both models receive the same user messages but maintain independent response contexts. Users can switch between model responses with swipe/arrow navigation and seamlessly transition between Battle and Direct modes.

## Data Model

### Conversation Extensions

```kotlin
data class Conversation(
    // ...existing fields...
    val battleMode: Boolean = false,
    val battleModelA: Uuid? = null,
    val battleModelB: Uuid? = null,
)
```

- `battleMode`: Whether the conversation is currently in Battle mode.
- `battleModelA` / `battleModelB`: The model IDs for the two competing models.

### MessageNode Extensions

```kotlin
data class MessageNode(
    val id: Uuid,
    val messages: List<UIMessage>,
    val selectIndex: Int = 0,
    val isFavorite: Boolean = false,
    val battleSlots: Map<String, List<UIMessage>> = emptyMap()
)
```

- `battleSlots`: Keys are `"a"` and `"b"`. Each value is a list of UIMessages for that model slot (list supports regeneration branching within a slot).
- User messages are always stored in `messages` (shared by both models).
- Assistant replies in Battle mode go into `battleSlots["a"]` and `battleSlots["b"]` respectively.
- In Direct mode, `battleSlots` remains empty; behavior is unchanged.

### Context Construction

- **Model A context**: Traverse `messageNodes`, take user messages from `messages`, take assistant replies from `battleSlots["a"]`.
- **Model B context**: Same traversal, assistant replies from `battleSlots["b"]`.
- For nodes without `battleSlots` (pre-Battle or Direct nodes), assistant replies come from `messages` as usual.
- When switching from Battle to Direct, the selected slot's replies are used for subsequent context.

### Persistence

- All new fields have default values and are serialized via Kotlinx Serialization.
- `Conversation` and `MessageNode` are stored as JSON blobs in Room (via TypeConverter), so no Room schema migration is needed.
- Old data deserializes cleanly: `battleMode = false`, `battleSlots = emptyMap()`.

## Entry Points

### New Chat Button (Top Bar)

- **Tap**: Create new Direct conversation (existing behavior, unchanged).
- **Long press**: Show popup with two options — "Direct" / "Battle".
- Selecting "Battle" creates a new conversation with `battleMode = true`, the bottom input bar shows dual model selectors.

### "Compare with Model" (Message Action Menu)

- Add a "Compare with Model" option in `ChatMessageActionsSheet` (visible only for assistant messages in Direct mode).
- On tap: open model selector, user picks Model B.
- The current assistant reply moves from `messages` into `battleSlots["a"]`.
- Model B generates a reply based on the same context, stored in `battleSlots["b"]`.
- Conversation switches to `battleMode = true`, `battleModelA` = original model, `battleModelB` = selected model.
- The message position switches to Battle view with arrow navigation.

### Battle → Direct Transition

- Provide a "Use this model to continue" action in the Battle reply area (e.g., in the action menu or as a dedicated button).
- On tap: `battleMode = false`, record the selected slot.
- Subsequent messages use Direct mode; context inherits the selected slot's reply chain.

## UI Design

### Bottom Input Bar (Battle Mode)

- Reuse the existing `ModelSelector` component, duplicated.
- Left: Model A selector. Right: Model B selector.
- Each selector operates independently, opening its own model list.

### Battle Reply View

Reference: lmarena.ai mobile layout — one model response shown at a time, full width, with arrow navigation.

```
┌──────────────────────────────┐
│  ←  Model A (GPT-4o)     →  │  Indicator + arrows
├──────────────────────────────┤
│                              │
│  Response content (full w.)  │
│  Markdown, code blocks, etc. │
│                              │
├──────────────────────────────┤
│  Copy  Regen  TTS  Trans  ⋯ │  Action buttons (same as Direct)
└──────────────────────────────┘
```

- Only assistant reply nodes with non-empty `battleSlots` render as Battle view.
- User messages display identically to Direct mode (no arrow navigation).
- Swipe gesture or arrow tap switches between Model A / Model B with horizontal slide animation.

### Implementation

- New `BattleChatMessage` composable wrapping a `HorizontalPager` (Compose Foundation).
- Two pages: slot "a" and slot "b".
- Each page reuses existing `MessagePartsBlock` and `ChatMessageActionButtons`.

### Action Button Behavior

- All action buttons operate only on the currently displayed model's response.
- Regenerate: Only regenerates the current model; the other model is unaffected.
- Copy, TTS, Translate: Operate on the currently displayed response.

## Generation Flow

### Battle Mode Message Send

1. User sends message → stored in the new `MessageNode`'s `messages`.
2. `ChatService` launches two concurrent coroutine jobs.
3. Model A streams results into `battleSlots["a"]` of the current node.
4. Model B streams results into `battleSlots["b"]` of the current node.
5. Both streams run independently; UI updates the currently displayed response in real time.

### ConversationSession Changes

- Current `_generationJob: MutableStateFlow<Job?>` needs to support two concurrent jobs.
- Add `battleGenerationJobs: Map<String, Job>` (keys: "a" / "b").
- `stopGeneration()` supports stopping a single slot or all.

### "Compare with Model" Generation

- Build full context up to the current node position (from `messages`, since it was Direct mode).
- Move existing reply into `battleSlots["a"]` (no re-generation needed).
- Launch one generation job for Model B with the same context, results into `battleSlots["b"]`.

### Error Handling

- One model failing does not affect the other.
- Failed slot displays an error message; user can retry individually via the regenerate button.
