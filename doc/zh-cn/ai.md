# 写作助手（设备端 AI）

Kotomo 的写作助手在支持设备上通过 ML Kit GenAI（Android AICore）调用 **Gemini Nano** 完成文本校对、风格改写与日语词典词义解析，并通过 ML Kit 设备端翻译模型在键盘内提供中、英、日离线互译。三项能力统一受单一总开关 `ai.enabled` 控制（[decisions.md](decisions.md#adr-017-通过-gemini-nano-prompt-api-提供设备端日语词义解析)），且绝不进入打字按键路径。

## 行为与隐私规则

| 规则 | 实现机制 |
|---|---|
| 默认关闭 | `ai.enabled` 默认为 `false`（[settings-format.md](settings-format.md)）；关闭期间点击 AI 或翻译按钮仅显示说明提示，日语词典中的 `AI Explain` 胶囊保持隐藏，且不会实例化任何 ML Kit 客户端 |
| 仅在用户主动触发时运行 | 仅当用户点击 AI 按钮并选择操作、在日语词典面板点击 `AI Explain` 或打开翻译面板时才会运行；语言与生成模型仅在用户手动点击**下载**后才开始获取 |
| 绝不进入按键路径 | 校对、改写与词义解析仅在内存中将文本交接至前台页面 `AiActivity`（AICore 强制要求前台应用焦点）；翻译在键盘翻译面板内由后台工作线程执行，绝不占用引擎线程 |
| 敏感与禁学场景严格禁用 | 凡不允许个性化学习的场景（`Fields.sensitive` 密码框与 `IME_FLAG_NO_PERSONALIZED_LEARNING`、网址/邮箱等直输框、全局无痕模式、按应用禁学模式及开机首次解锁前）一律拒绝运行 |
| 先预览、确认后替换、支持撤销 | 所有生成结果均先展示预览；仅在用户点击**替换**后才修改输入框文本，且候选栏随即提供绑定当前输入框会话的一键**撤销** |
| 输入文本绝不经 Kotomo 上传 | Kotomo 自身绝不通过网络发送任何用户文本（ML Kit SDK 自身的运行诊断信息已在 [upstream.md](upstream.md#ml-kit) 与 `PRIVACY_POLICY.md` 中如实披露） |
| 绝不记录日志或落盘存储 | 提示词、选中文本与生成结果仅存在于瞬态内存中，`AiActivity` 或翻译面板关闭时立即清空 |

## 键盘与前台界面的交接流程

1. 点击工具栏 **AI** 按钮时，键盘通过 `getExtractedText` 读取焦点输入框：若有选区则取选中文本，无选区且全文不超过 2,000 字时取全文（超过 2,000 字时提示用户先选中片段）。
2. 文本含假名，或处于日文模式且不含拉丁字母时，写作助手选择日文。其余文本中，有汉字且没有拉丁字母时会提示暂不支持，其他情况默认英文，包括中英混排。Kotomo 提供英文和日文两种选择。Google 的[校对](https://developers.google.com/ml-kit/genai/proofreading/android)和[改写](https://developers.google.com/ml-kit/genai/rewriting/android)接口都未列出中文。
3. `AiActivity` 在独立任务栈（`taskAffinity=""`）中打开，关闭或确认替换后直接返回原先正在输入的应用。
4. 点击**替换**并切回输入框时，`KotomoService` 会重新检查 AI 开关及输入框是否允许操作。若已受限，既不写入输入框，也不复制到剪贴板。允许操作时，若包名、控件 ID 或目标区间的原文发生变化，会将建议复制到剪贴板并提示。其余情况下，替换成功后启用 `AiUndo`。
5. 点击候选栏**撤销**仅在当前输入框会话序号与替换区间未被后续编辑改动时恢复原文。

## 校对与改写操作

| 操作 | 对应 ML Kit GenAI 接口 |
|---|---|
| 校对（**Beta**） | Proofreading（`InputType.KEYBOARD`） |
| 换种说法、更正式、更友好、扩写、精简（**Beta**） | Rewriting（`REPHRASE`、`PROFESSIONAL`、`FRIENDLY`、`ELABORATE`、`SHORTEN`） |

单次校对或改写请求上限为 256 个 token。超过 400 个字符的长文本会按句末标点与换行符切分后分段处理再拼接还原；若单个未断句长句超出 token 上限，则返回**文本过长**提示。

## 日语词义解析

当 `ai.enabled` 开启且当前输入框允许个性化时，日语词典视图（`FormsPanel` → `Dict`）会在词条标题旁显示内联 **`AI Explain`** 胶囊。

- 点击 `AI Explain` 会通过 `AiHandoff.beginExplain` 在内存中传入当前查询词条（辞书原型或选中的活用变形）、激活的假名读音、词性及可选的当前整句组合上下文，并启动前台 `AiActivity`（`AiExplainScreen`）。
- 用户可在**简体中文**、**繁體中文**、**English** 与 **日本語**之间即时切换解析输出语言（`ExplainLanguage`）。推理通过 `com.google.mlkit:genai-prompt`（`GenAiPrompt`）在本地完成；若 AICore 返回模型尚未下载，界面会等待用户明确点击**下载**。
- Kotomo 通过[自定义提示](https://developers.google.com/ml-kit/genai/prompt/android)指定 Gemini Nano 的解释语言。输出质量取决于设备上的模型。词汇解释和写作建议均以纯文本显示和复制，模型返回的 Markdown 标记可能直接出现在正文中。
- 词条、上下文与解析结果均不写日志、不落盘，关闭 `AiActivity` 即刻销毁未确认状态。

## 离线翻译

工具栏中的**翻译**工具读取相同规则的输入文本（当前选区或不超过 2,000 字的全文，并遵循同样的敏感框与无痕拦截规则），在键盘按键区位置展开内嵌翻译面板：

| 环节 | 行为说明 |
|---|---|
| 语种选择 | 源语言与目标语言均支持中文、英文与日文。自动识别源语言（`TranslateLang.guess`：含假名 → 日文；汉字多于拉丁词 → 中文；其余 → 英文），默认译为英文（源语言为英文时默认译为中文）。点击另一栏当前已选中的语种可一键互换方向 |
| 设备端模型管理 | ML Kit 按语种使用约 30 MB 的离线模型，不含英文的语种对以英文为桥接（`中文 ↔ 英文 ↔ 日文`）。缺失模型绝不自动后台下载：面板会先说明模型来自 Google（ML Kit）及大约体积，仅在点击**下载**后才开始获取；已下载的模型可随时在**设置 › 写作助手**中删除 |
| 预览、替换与撤销 | 原文固定显示在译文上方；点击**替换**时执行与写作助手一致的输入框身份、隐私门禁与原文区间核验，并在候选栏提供一键**撤销**；点击**复制**可将译文写入剪贴板 |
| 内存生命周期 | 原文与译文仅在翻译面板打开期间驻留内存，绝不写入日志或磁盘 |

已知限制：ML Kit 的中文译文固定输出简体中文，不随键盘简繁设置变化；中日互译经由英文中转，遇到多义同形词或专有名词时可能损失语境细节（详见 [upstream.md](upstream.md#ml-kit)）。

## 错误分类

| 错误类型 | 触发条件 |
|---|---|
| 不可用（Unavailable） | 设备不支持 Gemini Nano / AICore、需要升级系统或 AICore、已解锁 Bootloader 或存储空间不足 |
| 后台受限（Background） | Activity 失去前台焦点，被 AICore 拒绝推理 |
| 繁忙或配额受限（Busy / Quota） | AICore 正在处理其他任务，或暂时触发 Android 单应用电池/推理配额限制 |
| 文本过长（Too long） | 单句输入超过模型 token 上限 |
| 安全过滤（Filtered） | 输入或输出触发 AICore 本地安全策略拦截 |
| 其他失败（Failed） | 其他运行时异常 |
