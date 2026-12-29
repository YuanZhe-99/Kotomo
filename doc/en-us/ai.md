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
| Nothing is logged or persisted | Prompts, selected text, and generated outputs live exclusively in transient memory and are cleared immediately when `AiActivity` or the Translate panel closes |

## The hand-off

1. Tapping the **AI** toolbar button reads the focused editor via `getExtractedText`: the current selection, or the entire field when nothing is selected and its length is at most 2,000 characters (longer fields prompt the user to select a passage first).
2. Writing help selects Japanese for text containing kana or for Japanese mode with no Latin letters. Otherwise it declines Han text with no Latin letters and defaults to English for the rest, including mixed Chinese and Latin text. Kotomo offers English and Japanese. Neither Google's [Proofreading](https://developers.google.com/ml-kit/genai/proofreading/android) nor [Rewriting](https://developers.google.com/ml-kit/genai/rewriting/android) API lists Chinese.
3. `AiActivity` launches in a dedicated task (`taskAffinity=""`), so closing or confirming returns directly to the host app being typed in.
4. On **Replace**, when focus returns, `KotomoService` checks that AI is still enabled and the editor still permits the operation. A restricted editor receives nothing, including no clipboard copy. In an eligible editor, a changed package, field ID or original text at the target range sends the suggestion to the clipboard with a notice. Otherwise, a successful replacement enables `AiUndo`.
5. **Undo** restores the original text only while the active field serial and replaced span remain unchanged.

## Actions

| Action | ML Kit GenAI API |
|---|---|
| Proofread (**Beta**) | Proofreading (`InputType.KEYBOARD`) |
| Rephrase, More formal, Friendlier, Longer, Shorter (**Beta**) | Rewriting (`REPHRASE`, `PROFESSIONAL`, `FRIENDLY`, `ELABORATE`, `SHORTEN`) |

Each proofreading or rewriting request accepts under 256 tokens. Passages longer than 400 characters are split at sentence boundaries and line breaks, processed sequentially, and rejoined; a single unbroken sentence exceeding the token limit reports **Too long**.

## Word explanation

The Japanese Dictionary view (`FormsPanel` → `Dict`) displays an inline **`AI Explain`** pill beside the headword whenever `ai.enabled` is true and the current field permits personalization.

- Tapping `AI Explain` passes the inspected lemma (base dictionary form or active conjugated form), selected kana reading, part of speech, and optional current composition context in memory via `AiHandoff.beginExplain`, opening `AiActivity` (`AiExplainScreen`).
- Users can switch explanation output among **Simplified Chinese**, **Traditional Chinese**, **English**, and **Japanese** (`ExplainLanguage`). Inference uses `com.google.mlkit:genai-prompt` (`GenAiPrompt`); if AICore reports that the Gemini Nano model needs downloading, inference waits for an explicit tap on **Download**.
- Gemini Nano receives the requested explanation language in a [custom prompt](https://developers.google.com/ml-kit/genai/prompt/android). Output quality depends on the on-device model. Both explanations and writing suggestions are displayed and copied as plain text, so Markdown markers can appear literally.
- No headwords, context strings, or explanations are logged or written to disk, and transient state clears as soon as `AiActivity` closes.

## Translation

The toolbar's **Translate** tool accepts the same text selection (or whole field up to 2,000 characters, subject to the same sensitive-field and incognito guards) and opens an inline panel in place of the key area:

| Stage | Behavior |
|---|---|
| Language pair | Source and target rows offer Chinese, English, and Japanese. Source language is inferred automatically (`TranslateLang.guess`: kana → Japanese; more Han characters than Latin words → Chinese; otherwise English), defaulting target to English (or Chinese when source is English). Selecting the opposite row's active language swaps the pair |
| On-device models | ML Kit uses one ~30 MB model per language and pivots non-English pairs through English (`Chinese ↔ English ↔ Japanese`). Missing models never download automatically: the panel discloses Google (ML Kit) and approximate size first, downloading only on **Download**. Downloaded models can be deleted at any time in **Settings › Writing help** |
| Preview, Replace & Undo | Original text stays visible above the translation. Field replacement runs the same field-identity, privacy, and unchanged-span verification as Writing Help and offers **Undo** on the candidate bar; **Copy** copies the result to the clipboard |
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
| Failed | Any other runtime or transport error |
