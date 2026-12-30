# Writing help (on-device AI)

Kotomo's writing help proofreads and rewrites text and explains Japanese dictionary headwords on supported devices using **Gemini Nano** through ML Kit GenAI (Android AICore), while its **Translate** tool translates offline between Chinese, English, and Japanese using ML Kit on-device translation. All three capabilities are governed by the single master `ai.enabled` switch ([decisions.md](decisions.md#adr-017-on-device-japanese-word-explanation-through-gemini-nano-prompt-api)) and never enter the typing key path.

## Rules

| Rule | Implementation |
|---|---|
| Off by default | `ai.enabled` defaults to `false` ([settings-format.md](settings-format.md)); while off, the AI and Translate toolbar buttons show an informational notice, the Japanese dictionary's `AI Explain` pill remains hidden, and no ML Kit client is instantiated |
| Explicit user action only | Inference runs only when the user taps the AI button and selects an action, taps `AI Explain` inside the Japanese Dictionary view, or opens the Translate panel; model downloads start only when the user taps **Download** |
| Never on the key path | Proofreading, rewriting, and word explanation hand off to `AiActivity`, a foreground activity (required by AICore). Translation runs inside the keyboard's translate panel on background worker threads, never touching the engine thread |
| Never in sensitive or non-personalizing contexts | Refused whenever personalization is disallowed (`Fields.sensitive` passwords and `IME_FLAG_NO_PERSONALIZED_LEARNING`, direct-typing URL/e-mail fields, global incognito, per-app no-learning mode, or before first device unlock) |
| Preview, confirm, and undo | Generated suggestions are previewed first; field text changes only when the user taps **Replace**, after which the candidate bar offers one-tap **Undo** bound to that exact field session until the next edit |
| Nothing typed is uploaded by Kotomo | Kotomo transmits zero user text over the network (ML Kit's own operational diagnostics are documented in [upstream.md](upstream.md#ml-kit) and `PRIVACY_POLICY.md`) |
| In-memory requests | Kotomo never logs prompts or stores a suggestion history. A preview survives rotation in memory. Closing the screen discards unconfirmed work. A confirmed replacement expires after ten seconds if the keyboard cannot claim it. Undo retains the original only for the current edit. |

## The hand-off

1. Tapping the **AI** toolbar button reads the focused editor via `getExtractedText`: the current selection, or the entire field when nothing is selected and its length is at most 2,000 characters (longer fields prompt the user to select a passage first).
2. Check the language next to the title. Kana suggests Japanese. For text in Han characters, Japanese mode helps resolve ambiguous titles and names. Chinese writing can include English abbreviations, numbers and URLs. The picker offers Simplified Chinese, Traditional Chinese, English and Japanese. Choosing a writing language clears prior suggestions and waits for an action.
3. `AiActivity` launches in a dedicated task (`taskAffinity=""`). Android may briefly start an editorless input view for that activity. This placeholder cannot consume a confirmation or release the dictionary. On return from an explanation, only the same eligible editor with an unchanged cursor and composing text can resume the dictionary. The keyboard reattaches the composing span without inserting text.
4. On **Replace**, when focus returns, `KotomoService` checks that AI is still enabled and the editor still permits the operation. A restricted editor receives nothing, including no clipboard copy. In an eligible editor, a changed package, field ID or original text at the target range sends the suggestion to the clipboard with a notice. Otherwise, a successful replacement enables `AiUndo`.
5. **Undo** restores the original text only while the active field serial and replaced span remain unchanged.

## Actions

| Action | ML Kit GenAI API |
|---|---|
| English and Japanese proofreading (**Beta**) | Proofreading (`InputType.KEYBOARD`) |
| English and Japanese rewrites (**Beta**) | Rewriting (`REPHRASE`, `PROFESSIONAL`, `FRIENDLY`, `ELABORATE`, `SHORTEN`) |
| Simplified and Traditional Chinese writing (**Beta**) | Prompt API with an example in the selected script for each action, covering proofreading, rephrasing, a formal or friendly tone, expansion and shortening |

The dedicated English and Japanese APIs take fewer than 256 input tokens per call. Longer passages are split at sentence boundaries and line breaks where possible. A missing answer for any part invalidates the entire edit. The Prompt API shares a device-specific token budget between the request and response. Kotomo checks the prompt size against that budget and reserves space for the answer. A passage that will not fit needs a shorter selection. Availability and quality depend on the installed model. There is no automatic fallback to another language or to a cloud service.

## Preview and transfer

The source stays literal. Suggestions and explanations use native text for headings, paragraphs, emphasis, lists, quotes and inline code. Unclosed markers remain visible. The display does not execute HTML, fetch images or open links. **Show text** reveals the exact writing suggestion used for copying and replacement, including markup that belongs to the source. Switching suggestions changes both the preview and the text to transfer. Unchanged text, incomplete responses and suggestions that cannot be separated reliably from commentary are ineligible for replacement. Check names, numbers and meaning before confirming.

For Chinese writing, Kotomo protects numbers, URLs, foreign words, quoted text and common negations with ordered markers. It restores each literal locally only if every marker occurs exactly once in order. A suggestion needs a single complete body, the requested script and the original protected details. Longer and Shorter must also change the length in the requested direction. These checks cannot guarantee the meaning of an edit. An explanation can cite the Japanese headword in its translation without changing the requested explanation language.

If a completed answer fails validation or a rewrite just repeats the input, Kotomo can try once more on the same device with different instructions and the original passage. For a malformed edit, the second prompt can mark line breaks and leave negations in context. Kotomo checks their order relative to quantities, times and other protected details before showing the result. Proofreading can finish unchanged on the first attempt. A cancelled request, a loss of foreground access, a model error or a system restriction stops the operation. No partial response is transferred.

Switching languages or actions, stopping generation or leaving the screen cancels the active request. A late result cannot replace the next one. A copy is an explicit transfer to the Android clipboard and is subject to [clipboard history settings](clipboard.md).

## Word explanation

The Japanese Dictionary view (`FormsPanel` → `Dict`) displays an inline **`AI Explain`** pill beside the headword whenever `ai.enabled` is true and the current field permits personalization.

- Tapping `AI Explain` passes the inspected lemma (base dictionary form or active conjugated form), selected kana reading, part of speech, and optional current composition context in memory via `AiHandoff.beginExplain`, opening `AiActivity` (`AiExplainScreen`).
- Users can switch explanation output among **Simplified Chinese**, **Traditional Chinese**, **English**, and **Japanese** (`ExplainLanguage`). Inference uses `com.google.mlkit:genai-prompt` (`GenAiPrompt`); if AICore reports that the Gemini Nano model needs downloading, inference waits for an explicit tap on **Download**.
- The [custom prompt](https://developers.google.com/ml-kit/genai/prompt/android) asks for the meaning in context, usage, a Japanese example and its translation. Without a source sentence it asks for a common meaning. Copy preserves paragraphs in plain text. Explanations can be regenerated and never replace editor text.
- No headwords, context strings, or explanations are logged or written to disk, and transient state clears as soon as `AiActivity` closes.

## Translation

The toolbar's **Translate** tool accepts the same text selection (or whole field up to 2,000 characters, subject to the same sensitive-field and incognito guards) and opens an inline panel in place of the key area:

| Stage | Behavior |
|---|---|
| Language pair | The top row offers Chinese, English and Japanese. `TranslateLang.guess` favors Japanese for kana, Chinese when Han characters outnumber Latin words and English otherwise. The initial target is English, or Chinese for English input. The swap button and selecting the opposite language exchange the pair without editing the original. Changing the pair cancels the previous preview. |
| On-device models | ML Kit uses one ~30 MB model per language and pivots non-English pairs through English (`Chinese ↔ English ↔ Japanese`). Missing models never download automatically: the panel discloses Google (ML Kit) and approximate size first, downloading only on **Download**. Downloaded models can be deleted at any time in **Settings › Writing help** |
| Preview, Replace & Undo | Independently scrollable panes stack on narrow keyboards and sit side by side on wide ones. An unchanged result cannot replace the original. **Replace** checks the editor, privacy and original range and offers **Undo** on the candidate bar. **Copy** transfers the result to the clipboard. |
| Memory scope | Source and translated strings exist only while the panel is open and are never logged or saved to storage |

Known ML Kit translation limitations: Chinese output is always Simplified Chinese regardless of the keyboard's active script setting, and Chinese ↔ Japanese translations pass through an English pivot, which can lose nuance on ambiguous homographs or proper nouns ([upstream.md](upstream.md#ml-kit)).

## Failures

| Category | Condition |
|---|---|
| Unavailable | Device lacks Gemini Nano / AICore support, requires an OS or AICore update, has an unlocked bootloader, or is out of storage |
| Background | AICore rejected a request because the activity lost foreground focus |
| Busy / Quota | AICore is serving another request or Android's per-app battery/inference quota is temporarily exhausted |
| Too long | Input exceeded the single-segment token limit |
| Filtered | AICore safety filters declined the input or response |
| Unverified edit | The Chinese suggestions failed validation. Try selecting a shorter passage. |
| Failed | Any other runtime or transport error |
