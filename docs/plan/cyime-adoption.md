# CyIME 借鉴清单与 KASM 补强顺序

> 2026-12-08。CyIME 是 GPL-3.0，本仓库也是 GPL-3.0；这里只借鉴架构与交互，不直接复制其 Compose 界面。

## 已经补上的

### 外观：键帽形状

CyIME 的外观不是只有主题色，还能选键帽形状。KASM 已加入「外观 → 键位形状」：

- 圆角：沿用当前主题；
- 方形：小圆角，接近 CyIME 的方形键帽；
- 直角：近乎直角的皮肤。

只改键帽轮廓，不改布局、高度和点击区域。实现：

- `theme/KeyShape.kt`
- `KeyPainter` 按形状取圆角
- `AppearanceActivity` 增加选项

### 手写 P1

已落地第一版：

- 「手写」入口在功能面板（笔图标）；
- `HandwritingPanel` 自绘画布，返回/清空；
- `HandwritingEngine` 读 `assets/handwriting/ochwpro.onnx` + `char_index.json`；
- 笔迹按 CyIME 的每笔 8 点、200×5 序列预处理；
- 停笔 550 ms 后后台识别，结果只进候选行，点选上屏；
- 模型随 APK 分发，离线运行。

参考 msime 的 Android 手写键盘重做了一层：

- 手写改成键盘内手写区，不再占满屏幕；上方候选行、中间书写卡、底部操作栏；
- 默认候选点选，设置里可改成 msime 的叠写上屏首选；
- 笔迹模型限制 64 笔 / 每笔 512 点，过密的点不入库；
- 画布有 3 dp 笔宽；识别后笔迹保留到上屏/重写；
- 每轮笔迹带 revision，迟到的识别结果直接丢弃，不会盖掉新写的字；
- 笔迹变更取消上一轮识别；⌫ 有笔迹时撤销一笔，没笔迹时删字；
- 画布尺寸变化只更新边界，不因为候选行出现/消失清掉笔迹。

### 本地联想 P2

已接入第一版：

- `assets/association/lccc-base-v1.bin`（LCCC MIT，2.4 MB）；
- 上屏连续中文后取尾部 1–4 字查表；
- 候选条显示 2–4 个下一词，点选走现有上屏入口；
- 默认离线，不发送文本；输入新拼音时自动让位。

下一步：个人 n-gram 融合、整词续写、联想开关和长按删除。

下一步外观项（按收益排）：

1. 键帽材质/视觉样式（霓虹描边、流光玻璃、柔光、磨砂）——CyIME 的四种 visual style；
2. 键盘浮动/缩放/旋转——CyIME 的固定/悬浮/分体三种放法；
3. 键帽形状扩展为独立圆角滑杆；
4. 背景图支持亮/暗各一张、裁切位置调整。

## 手写：CyIME 的做法

CyIME 的手写不是“一个识别按钮”，而是一条完整链路（`CyIME/app/src/main/java/com/kingzcheung/xime/handwriting/`）：

1. **笔迹采集**：`HandwritingPenInput` / `HandwritingInputSession` 管理按下、移动、抬手和每轮识别，旧结果会因取消/切换而失效。
2. **预处理**：
   - 普通字符每笔均匀取 8 点；
   - 连笔按 Douglas-Peucker 拐点增加到最多 40 点；
   - 归一化到 200×5 序列（x、y、dx、dy、抬笔位）；
   - 这是 `HandwritingInference.kt` 里最值得借鉴的部分。
3. **模型**：`ochwpro` ONNX（CyIME 模型目录的 `ochwpro.onnx` + `char_index.json`，约 6.7 MB），通过独立 `:inference` 进程加载，主输入法进程不常驻 ONNX。
4. **候选策略**：模型 top-N → 字表过滤 → 生僻字模板 → 常用字/词频/词库重排（`HandwritingCandidatePolicy`）。
5. **交互**：停笔约 0.5–1 秒自动识别、候选点选、连续写下一字追加；有笔迹时删除先清笔迹，没笔迹才退格。
6. **可选**：生僻字模板、日语假名模板、LaTeX 公式模型分别按需下载。

KASM 现在只有手写方案文档，没有手写画布。建议按以下顺序做，而不是直接把 CyIME 的 Compose 页面搬过来：

### P1：手写画布 + ochwpro

- 新增 `HandwritingPanel`（覆盖候选条和键盘，保留工具栏返回键）；
- 自绘 `HandwritingCanvas` 记录 `x/y/time/pressure`，按 CyIME 的 8 点/拐点规则简化；
- 复用 `ochwpro` 6.7 MB 模型；模型放 `filesDir/models/handwriting/`，首次下载并校验 SHA256；
- 识别结果只进候选条，首选不自动上屏；
- 默认离线，不写输入日志；
- 先只做中文单字，短词第二版再加。

### P2：候选策略

- 用 KASM 现有词库和字频做重排；
- 候选 top-5，点选后按现有 `Composer` 上屏；
- 增加「连续写」：选中一个字后保留画布/识别会话，下一字追加；
- 有笔迹时删除先清笔迹，这一点直接借 CyIME 的交互，避免误删输入框文字。

### P3：模型与进程隔离

- 若 ONNX 运行时导致输入法主进程内存明显上升，再拆独立推理进程；
- 手写模型独立下载/删除，不塞主 APK；
- 生僻字模板按需下载。

## 模型与联想：CyIME 比 KASM 多什么

CyIME 有：

- `association/lccc-base-v1.bin`（约 2.4 MB，LCCC MIT）：提交后的下一词/续词联想表；
- `rime_chinese/t9_sentence.onnx`（约 35 MB）：九键整句模型；
- 模型管理（下载、校验、启停、按设备性能选模型）；
- 手写 `ochwpro`、拍照 OCR `PP-OCRv5`、离线 TTS/ASR 等独立模型。

KASM 现在的“联想”主要是云端联想，本地只有词频和用户 n-gram。最值得先补的不是再塞一个大模型，而是：

1. **本地提交后联想**：用 LCCC 小表（2.4 MB）做 `上一词 → 下一词`，在候选条末尾/工具栏位置出 2–3 个词；不联网、可关闭。
2. **个人 n-gram 融合**：CyIME 的 `NgramFusionEngine` 是 0.7 基础表 + 0.15 神经 + 0.15 个人；KASM 可先做 0.8 基础 + 0.2 个人，避免一上来引入神经模型。
3. **模型管理页**：把手写、联想、语音模型统一为“可下载、可删除、有哈希、有版本”的条目，而不是散落在设置里。
4. **整句模型**：CyIME 的 `t9_sentence.onnx` 只适合九键；KASM 的拼音整句已有 `lm.kasm`/神经重排路线，不应为了追 CyIME 再叠一套。

## KASM 不该照搬的

- CyIME 的 Compose 页面和主题系统与 KASM 的 `KeyboardView`/bamboo-slip 渲染不同，直接搬会重写一套 UI；
- CyIME 的模型下载/升级体系比 KASM 现有云模型设置重，第一步不要引入完整模型市场；
- CyIME 的部分手写模板、词典和模型是后续版本下载项，不应全部塞进主 APK；
- 手写默认自动上屏首选不适合 KASM 的“输入不阻塞、用户点选”原则，KASM 应只出候选。

## 建议的下一步

1. 已完成：外观键帽形状；
2. 下一项：手写 P1（画布 + ochwpro + 离线候选），先做可关闭的实验开关；
3. 再下一项：本地 LCCC 提交后联想（2.4 MB，低风险）；
4. 最后再评估整句模型/九键模型，不先动 KASM 已有的拼音模型链路。
