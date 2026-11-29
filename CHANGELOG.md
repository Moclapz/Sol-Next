# Changelog

## v0.2.0 — 2026

面向 **Android 10–16（API 29–36）** 的全链路自研端侧内核与多智能体任务能力升级版（当前不支持鸿蒙系统；保持零内置 API Key / BYOK 原则，遵循 **Sol Next Source-Available License v1.0** 公开源码——个人下载体验与阅读学习免费，任何二次开发、再分发或商业使用必须事先取得原作者重阳书面同意）。

### 任务处理与系统能力跃升（较 `v0.1.0-beta`）
- **无上限并行多智能体任务（Unbounded Parallel Multi-Agent）**：多条跨应用与本地任务并行执行、互不阻塞，保留后台独立虚拟屏与高危操作人工确认护栏。
- **知识转技能编译器（Knowledge-to-Skill Compiler）**：将用户知识库、SOP 与操作范式自动编译为可复用低 Token 技能。
- **E2EE 端到端加密远程桌面编程桥接**：在移动端安全联动远程桌面开发环境与代码工作流。
- **54 项纯 JVM 零 Token 离线核心工具 + 32 套原创模板**：本地确定性任务消耗 0 云端 Token，断网可用。
- **安装包显著瘦身（-57 MB）**：借助自研 Rust 声学前端、按需加载 SenseVoice-Small Pro 与零体积占用内置 Android 默认 TTS，**ARM64 APK 从 99 MB 降至 42 MB**。
- **工程验证全绿**：Rust / `sol-core` / Android `app` **459 / 459 自动化测试全部通过**，**0 Lint 告警**。

### 全链路自研端侧引擎与实测指标（Clean-Room Self-Developed Engines）
> 工程边界说明：保留标准 AndroidX / Jetpack Compose / OkHttp / ML Kit / ONNX Runtime 作为平台运行时底座；彻底零 ZXing、零 `sherpa-onnx`、零 Leaflet、零第三方调色板。

- **Rust 2024 零依赖 64-bit Hi-Res 音频引擎（`hires_audio_dsp.rs` + `SolHiResAudioPipeline`）**：
  - 零第三方 Rust crate，覆盖 `MediaCodec` → 64-bit Double 10 段 RBJ 参量 EQ + BS2B 耳机交叉声场 + M/S 声场宽度 + ITU-R BS.1770-4 LUFS 响度计量 + 4× Cubic Hermite 真峰值限幅器 + 24-bit TPDF 抖动 + 1024 点基-2 FFT + WSOLA → `AudioTrack(ENCODING_PCM_FLOAT)` 与 **Android 14+ Bit-Perfect USB-C DAC 协商**。
  - 实测性能：**`0.084 ms / 1024-frame @ 192 kHz`**（**63× 实时**），平直 EQ **THD+N < -100 dB**。
- **自研 Rust 声学前端 + SenseVoice-Small Pro 端侧强化 ASR（彻底移除 `sherpa-onnx`）**：
  - 零依赖 Rust 2024 Kaldi 80-bin Log-Mel Fbank + LFR(7,6) + CMVN（10 秒音频 **`1.491 ms`**，**>6,700× 实时**）+ 自适应 Boll 谱减法 VAD（**`1.47 µs/帧`**）。
  - 通过标准 ONNX Runtime 按需驱动阿里 SenseVoice-Small INT8，叠加 5 项增强（75 Hz 低频滤波/AGC、XNNPACK 多核加速、650 ms 伪流式中间结果、自定义热词纠错、多模态情绪同步 3D 伴侣）。
  - ARM64 真机实测 **`155 ms`**（`RTF = 0.019`，**52.6× 实时**）；同时提供 **6 家 BYOK 云端 ASR**、Android 系统 ASR 回退与内置 Android 默认 TTS。
- **纯 Compose Canvas 四叉树离线地图引擎（彻底零 WebView / 零 Leaflet）**：
  - 原生 GPU 瓦片渲染，L1 16 MB 内存 + L2 100 MB 磁盘 LRU 缓存、`z-1..z-3` 父级瓦片兜底、拖动速度预取、**156 个离线地标**、WGS-84 ↔ GCJ-02 坐标转换、Vincenty 椭球测距、Douglas-Peucker 轨迹抽稀与硬件 `ColorMatrix` 夜间导航。
- **零依赖 ISO/IEC 18004 二维码编解码引擎（`SolQrEngine`，彻底移除 ZXing）**：
  - 完整支持 Versions 1–40、GF(256) Reed-Solomon、8 掩码 N1–N4 罚分优化、Berlekamp-Massey / Chien / Forney 解码链（**160 / 160 矩阵经 OpenCV 交叉验证逐字节一致**），并内置圆角/中心徽标样式渲染。
- **OKLCH + APCA (WCAG 3.0) 光学主题引擎 + AGSL 120Hz GPU 着色器 + Spatial 3D 液态玻璃 UI**：
  - **12 套 Sol Next 原创主题**，全部 **96 组色板**通过 **APCA `|Lc| ≥ 75`** 与 **WCAG AAA ≥ 7:1** 校验；线性光 **2700K–6500K 普朗克黑体暖色温**护眼曲线；Android 13+ `RuntimeShader` AGSL 液态极光与谐波着色器；引入 **3D 科研灵狐**品牌视觉。
- **DAG 拓扑计算图办公套件（`SolOpenOfficeEngine` · 零外部 Jar · 双向互通 WPS）**：
  - Kahn 拓扑排序 + Kosaraju SCC 环检测（`#CIRC!`）、**48 个真实 Excel/WPS 函数**（`XLOOKUP`、`INDEX`/`MATCH`、`IRR`、`NPV`、`SUMIF`、`VLOOKUP`、`PMT`、`STDEV` 等）、3 类原生矢量图表（柱状/折线/饼图）及 PDF 矢量图表导出、5 套原创 PPT 主题、Markdown 表格/代码块/水印支持。
- **3D 活体伴侣与漫步灵动岛（`灵狐·朔 / 云豚·悠 / 玄猫·墨 / 浮光水母·汐`）**：
  - **8 张零白边 3D 触感渲染**（总计 **341 KB**）、**±22°** 实时 3D 透视触摸倾斜、Pixar 挤压拉伸物理弹簧；可点击展开/一键关闭的 3D 漫步灵动岛与伴侣同步悬浮窗；Muse 风格目标管理与人工审批护栏。
- **硬件诊断与车机互联**：
  - **电化学 1D 卡尔曼滤波**电池内阻与健康诊断、**蓝牙 LDAC / LHDC / aptX 真编码实时监测**、多协议车机投屏。

---

## v0.1.0-beta (First Public Beta) — 2026

- 首个面向公众的完全开源测试版发布，支持 **Android 10–16（API 29–36）**（当前不支持鸿蒙系统）。
- 聚焦“快”与“极省 Token”的真机体验，附 26.2 秒一镜到底 20 步真实跨应用交互实录（含 2 次人工安全确认）。
- 零内置 API Key，支持 BYOK 与本地 Ollama；推荐直连 DeepSeek 官方 API（`https://api.deepseek.com/v1`），输入 Key 后点击「拉取模型」，优先选 Flash（无 Flash 选 Chat），思考强度设为最低。
- 独立后台虚拟屏执行、离线低延迟语音与通知播报（按一次音量键立刻静音）、敏感操作默认失败关闭人工确认。
- 同步提供零依赖 Rust 2024 桌面 CLI（`sol-cli`）与标准 `stdio` MCP Server（`sol-mcp`）。
- 遵循 [Sol Next Source-Available License v1.0](LICENSE) 公开源码（个人非商用下载与源码学习免费；任何二次开发、修改再分发或商业使用均须事先取得原作者 `重阳 (Chongyang)` 书面授权同意，联系邮箱 `chongyangzhang92@gmail.com`）；配套研究论文采用 AES-256-GCM 加密归档，欢迎联系原作者获取阅读密码。
