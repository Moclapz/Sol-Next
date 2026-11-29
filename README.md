<div align="center">
  <img src="docs/media/v020/sol-next-3d-fox-logo.jpg" alt="Sol Next — 3D 科研灵狐品牌标识" width="112" />
</div>

# Sol Next

**面向 Android 10–16 的开源 Rust 2024 + Kotlin 移动 AI 智能体与全链路自研端侧内核（`v0.2.0`）**  
*From Demo Toy to Daily-Driver Mobile AI Agent & Clean-Room On-Device Systems Stack — Open-Source Public Beta*

[![CI](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml/badge.svg)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![Rust 2024](https://img.shields.io/badge/built%20with-Rust%202024%20%2B%20Kotlin-dea584?style=flat-square&logo=rust&logoColor=white)](https://github.com/chongyangzhang92-hub/Sol-Next)
[![Release](https://img.shields.io/badge/release-v0.2.0--beta-2563eb?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0)
[![Tests](https://img.shields.io/badge/tests-459%2F459%20passing%20%C2%B7%200%20lint-16a34a?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![ARM64 APK](https://img.shields.io/badge/ARM64%20APK-42%20MB%20(-57%20MB)-0284c7?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0)
[![License](https://img.shields.io/badge/license-Source--Available%20(Consent%20Required)-d97706?style=flat-square)](LICENSE)

[English](README.en.md) · [项目官网](https://chongyangzhang92-hub.github.io/Sol-Next/) · [实机演示页](https://chongyangzhang92-hub.github.io/Sol-Next/demo.html) · [🔒 论文加密阅览室（须联系作者获取密码）](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html) · [安全与隐私](SECURITY.md) · [配置指南](docs/guides/BYOK_SETUP.md) · [版本记录](CHANGELOG.md)

> [!TIP]
> **最佳性能与性价比体验建议**：推荐使用 **DeepSeek 官方直连 API**（`https://api.deepseek.com/v1`）——输入完 API Key 后点击**「拉取模型」**，优先选择 **Flash**（若列表中没有 Flash 则选择 **Chat**），并将**思考强度设置为最低**，以发挥高速响应与低 Token 开销的平衡体验。公开版零内置密钥（BYOK），支持接入 DeepSeek、OpenAI、Anthropic、Gemini、本地 Ollama 等任意兼容服务，在应用内「设置 → 模型与 API 服务商」自由配置。

---

## `v0.2.0` 真机实拍一览（Live On-Device UI Showcase）

<div align="center">
  <img src="docs/media/v020/sol-next-v020-showcase-banner.png" alt="Sol Next v0.2.0 五屏真机实拍总览：首页灵动岛、3D 活体伴侣、64-bit Hi-Res 调音台、纯 Canvas 四叉树离线地图、OKLCH+APCA 光学主题" width="100%" />
  <br/>
  <sub>▲ Sol Next <code>v0.2.0</code> Android 真机五屏实拍：首页工作区与 3D 灵动岛 · 3D 活体伴侣画廊 · Rust 64-bit Hi-Res 调音台 · 纯 Compose Canvas 离线地图 · OKLCH + APCA 光学主题</sub>
</div>

<br/>

<div align="center">
<table>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v020/01-home-dynamic-island.png" alt="首页工作区与 3D 漫步灵动岛" width="190"/><br/><sub><b>首页工作区 · 3D 灵动岛</b><br/>3D 科研灵狐与可交互灵动岛</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/04-3d-pet-gallery.png" alt="4 款 3D 触感伴侣画廊" width="190"/><br/><sub><b>3D 活体伴侣画廊</b><br/>灵狐·朔 / 云豚·悠 / 玄猫·墨 / 水母·汐</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/06-hires-64bit-eq.png" alt="Rust 64-bit 10 段参量均衡器" width="190"/><br/><sub><b>Rust 64-bit Hi-Res 调音台</b><br/>10 段参量 EQ · BS2B · LUFS 实测</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/07-native-canvas-map.png" alt="纯 Compose Canvas 四叉树离线地图" width="190"/><br/><sub><b>纯 Canvas 四叉树离线地图</b><br/>零 WebView / 零 Leaflet · 156 地标</sub></td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v020/08-office-dag-spreadsheet.png" alt="DAG 拓扑计算图电子表格与 WPS 互通" width="190"/><br/><sub><b>DAG 办公电子表格</b><br/>48 函数拓扑计算图 · 双向互通 WPS</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/09-oklch-optics-themes.png" alt="OKLCH + APCA WCAG 3.0 光学主题工坊" width="190"/><br/><sub><b>OKLCH + APCA 光学主题</b><br/>12 套原创主题 · WCAG AAA ≥ 7:1</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/13-sensevoice-pro-asr.png" alt="端侧强化 SenseVoice-Small Pro 语音与系统 TTS" width="190"/><br/><sub><b>SenseVoice-Small Pro 语音</b><br/>Rust 声学前端 · 155 ms ARM64 实测</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/10-battery-kalman.png" alt="1D 卡尔曼滤波电池内阻与健康诊断" width="190"/><br/><sub><b>卡尔曼滤波电池诊断</b><br/>1D 卡尔曼内阻估计与健康监测</sub></td>
  </tr>
</table>
</div>

<details>
<summary>▶ 展开更多 5 张真机实拍（云豚灵动岛展开 · 3D 伴侣专注中心 · Hi-Res 32-bit 播放器 · 蓝牙 LDAC/LHDC 实时编码 · 空间 3D 液态玻璃设置）</summary>

<br/>

<div align="center">
<table>
  <tr>
    <td align="center" width="20%"><img src="docs/media/v020/02-dynamic-island-capybara.png" alt="展开态 3D 灵动岛：云豚·悠" width="155"/><br/><sub><b>灵动岛实时切换</b><br/>展开态云豚·悠</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/03-3d-pet-center.png" alt="3D 活体伴侣专注中心" width="155"/><br/><sub><b>3D 伴侣专注中心</b><br/>灵狐·朔 · 专注计时</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/05-hires-audio-player.png" alt="Hi-Res 32-bit Float 媒体播放器" width="155"/><br/><sub><b>Hi-Res 32-bit 播放</b><br/>USB-C DAC 独占直出</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/11-bluetooth-hires.png" alt="蓝牙 LDAC / LHDC / aptX 真编码监测" width="155"/><br/><sub><b>蓝牙高清编码监测</b><br/>LDAC / LHDC / aptX</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/12-spatial-3d-settings.png" alt="Spatial 3D 液态玻璃设置中心" width="155"/><br/><sub><b>空间 3D 液态玻璃设置</b><br/>120Hz AGSL 光学材质</sub></td>
  </tr>
</table>
</div>

</details>

---

## 致敬与致谢：献给每一位用户、谷歌生态与虚拟屏先驱

> 落到每个人握在掌心的手机上，真正有价值的技术从不在于晦涩的术语，而在于日常使用时的从容与克制——是想办一件事不必苦等数十秒的轻快，是不必为高频任务支付高昂 Token 账单的安心，也是开车时轻按音量键就能安静下来的片刻。
>
> **Sol Next（从 `v0.1.0-beta` 走到 `v0.2.0`）**一路演进至今，凝聚着无数真实手机用户的耐心测试、坦率批评与信任。**致敬每一位用过、试过、批评过、鼓励过，以及即将打开本项目的人。愿技术永远安静、克制、省心，把时间真正还给生活。**
>
> 同时，谨以谦逊之心致敬以下给予我们深厚启发的生态与先驱：
> - **致敬谷歌（Google）及 Android 开源生态**：感谢 Android 开放系统（AOSP）、Jetpack Compose、AGSL 着色器管线与 Material 3 设计体系给予本项目的丰厚工程与交互借鉴；
> - **致敬手机后台虚拟屏执行工作的开创者——Mika 作者**：诚挚敬佩 Mika 作者在移动端后台隔离虚拟屏执行方向上的先驱探索，让“不打扰前台使用、在后台安静完成任务”成为可能；
> - **致敬全球开源社区**：感谢 Rust、Kotlin、ONNX Runtime、Alibaba SenseVoice 以及各项开源生态维护者。
>
> —— **重阳（Chongyang）**

---

## 一、从「演示玩具」到「主力机日用」：问题定位与产品取舍

审视当前市面上多数手机 AI 智能体方案，若剥离剪辑后的演示片段、放回普通人的主力手机日常使用，普遍仍受困于两项短板：

1. **执行速度偏慢，等待成本高于亲手操作**：常规跨应用多步任务动辄耗时数十秒乃至一分钟以上，步间停顿冗长；
2. **云端 Token 消耗高，高频日常难以承受**：连基础计算、表格处理、二维码识别、离线地图与本地工具都依赖云端大模型往返，长期使用既慢又贵。

**Sol Next** 的工程思路很直接：**能由原生 Rust / JVM 在本机零 Token 确定性完成的任务，坚决不送云端；必须由大模型规划的跨应用任务，则通过后台独立虚拟屏、并行多智能体与低冗余执行链路压低等待时间与 Token 开销。**

| 对比维度 | 市面常规手机智能体常见痛点 | **Sol Next `v0.2.0`（主力机日用级工程实测）** |
| :--- | :--- | :--- |
| **真实执行速度** | 常规跨应用任务动辄数十秒甚至超一分钟 | 实机零剪辑 **26.2 秒**完成 20 步跨应用流程（含 2 次人工安全确认）；支持无上限并行多智能体任务 |
| **云端 Token 消耗** | 常规工具与重复步骤高频消耗云端算力 | **54 项纯 JVM 零 Token 离线工具** + **知识转技能编译器（Knowledge-to-Skill）**，大幅压缩日常云端 Token 支出 |
| **前台使用干扰** | 霸占主屏，任务期间手机难以正常操作 | **后台独立虚拟屏静默办事** + 可随时展开/一键关闭的 3D 漫步灵动岛与悬浮窗 |
| **语音与包体体积** | 依赖付费云端语音接口，或内置重型模型导致包体臃肿 | 自研 Rust 声学前端 + 按需加载 **SenseVoice-Small Pro**（ARM64 实测 **155 ms / 52.6× 实时**）+ 系统零占用默认 TTS，**ARM64 APK 从 99 MB 瘦身至 42 MB（-57 MB）** |
| **安全与隐私边界** | 闭源中转或缺乏高危拦截 | **高危操作默认失败关闭强制人工确认** + **零内置密钥（BYOK / 本地 Ollama）** + **E2EE 端到端加密远程桌面编程桥接**，原生 Rust 2024 + Kotlin（0 Python） |

---

## 二、较 `v0.1.0-beta` 的任务处理与工程跃升

`v0.2.0` 并非表层视觉改版，而是在任务调度能力、离线工具覆盖面、安装包瘦身与工程测试覆盖率上完成了一次系统性升级：

| 升级维度 | `v0.1.0-beta`（首个公开测试版） | **`v0.2.0`（当前版本）** |
| :--- | :--- | :--- |
| **任务并行与编排** | 单任务顺序执行为主 | **无上限并行多智能体任务编排（Unbounded Parallel Multi-Agent）**，多条任务互不阻塞 |
| **经验沉淀与复用** | 通用提示词与基础工具调用 | **知识转技能编译器（Knowledge-to-Skill Compiler）**，将用户文档与操作流程自动编译为可复用低 Token 技能 |
| **桌面协作与编程** | 本地桌面 CLI（`sol-cli`）与 `stdio` MCP | 新增 **E2EE 端到端加密远程桌面编程桥接**，移动端安全联动桌面开发环境 |
| **零 Token 离线工具集** | 基础离线辅助工具 | 扩展至 **54 项纯 JVM 零 Token 离线核心工具 + 32 套原创模板**（含 DAG 办公套件、离线地图、二维码、音频 DSP、电池/蓝牙诊断） |
| **语音栈与包体体积** | 内置完整重型模型（~352 MB；解耦前 ARM64 99 MB） | 自研 Rust Fbank/VAD + 按需 SenseVoice-Small Pro + 零占用系统默认 TTS，**ARM64 APK 瘦身至 42 MB（-57 MB）** |
| **自动化验证与代码质量** | 基础构建与核心测试 | **459 / 459 自动化测试全绿**（覆盖 Rust / `sol-core` / Android `app`），**0 Lint 告警** |

---

## 三、全链路深度自研内核与实测指标（Clean-Room Self-Developed Engines）

> [!NOTE]
> **透明的工程边界说明**：本项目严格区分「平台基础运行时」与「核心业务引擎」。我们保留行业标准的 **AndroidX / Jetpack Compose / OkHttp / ML Kit / ONNX Runtime** 作为系统与推理运行时底座；在音频 DSP、声学前端、离线地图、二维码编解码、光学色彩体系、办公公式引擎、3D 伴侣交互及硬件诊断等核心模块上采用**零第三方业务依赖的纯自研实现**——**彻底零 ZXing、彻底零 `sherpa-onnx`、彻底零 Leaflet、彻底零第三方预设调色板**。所有性能数据均来自真实设备或可复现基准测试。

### 实测基准速览

| 自研内核 | 核心实现 | 关键实测指标 | 已移除的重型/外部依赖 |
| :--- | :--- | :--- | :--- |
| **64-bit Hi-Res 音频引擎** | Rust 2024 零第三方 crate（`hires_audio_dsp.rs`） | **`0.084 ms / 1024-frame @ 192 kHz`**（**63× 实时**）<br/>平直 EQ **THD+N < -100 dB** | 零第三方 Rust DSP crate |
| **Rust 声学前端 + SenseVoice Pro** | Rust Kaldi Fbank/LFR/CMVN + Boll VAD + ONNX Runtime | 前端 10s 音频 **`1.491 ms`**（**>6,700× 实时**）；VAD **`1.47 µs/帧`**<br/>ARM64 端到端 **`155 ms`**（`RTF = 0.019`，**52.6× 实时**） | **彻底移除 `sherpa-onnx`**<br/>ARM64 APK **99 MB → 42 MB** |
| **四叉树离线地图引擎** | 纯 Jetpack Compose Canvas GPU 瓦片管线 | L1 16 MB + L2 100 MB 磁盘 LRU、`z-1..z-3` 回退、156 离线地标 | **彻底零 WebView / 零 Leaflet** |
| **ISO/IEC 18004 二维码引擎** | 纯 Kotlin `SolQrEngine`（V1–V40 + RS + BM/Chien/Forney） | **160 / 160 矩阵经 OpenCV 交叉验证逐字节一致** | **彻底移除 ZXing** |
| **OKLCH + APCA 光学主题引擎** | 感知均匀 OKLCH + WCAG 3.0 APCA + AGSL 120Hz | 12 套原创主题、96 组色板全部满足 **APCA `\|Lc\| ≥ 75`** & **WCAG AAA ≥ 7:1** | **彻底零第三方调色板** |
| **DAG 拓扑办公计算套件** | 纯 Kotlin `SolOpenOfficeEngine`（Kahn + Kosaraju SCC） | **48 个真实 Excel/WPS 函数**、3 类矢量图表 + PDF 矢量导出、5 套原创 PPT 主题 | **零外部办公 Jar** · 双向互通 WPS |

### 1. Rust 2024 零依赖 64-bit Hi-Res 音频引擎（`hires_audio_dsp.rs` + `SolHiResAudioPipeline`）
- **零第三方 Rust crate**：从头用 Rust 2024 编写完整高解析数字信号处理管线。
- **全链路 64-bit Double 精度**：`MediaCodec` 解码 → 64-bit Double 10 段 RBJ 参量均衡器（Parametric EQ） → BS2B 耳机自然交叉声场（Crossfeed） → M/S 中侧声场宽度调节 → ITU-R BS.1770-4 响度计量（LUFS） → 4× 三次 Hermite 过采样真峰值限幅器（True-Peak Limiter） → 24-bit TPDF 抖动（Dither） → 1024 点基-2 FFT 频谱分析 → WSOLA 变速不变调 → `AudioTrack(ENCODING_PCM_FLOAT)` 输出，并支持 **Android 14+ Bit-Perfect USB-C DAC 独占协商**。
- **实测性能**：**`0.084 ms / 1024 采样帧 @ 192 kHz`**（达到 **63× 实时处理速度**），平直 EQ 状态下 **THD+N < -100 dB**。

### 2. 自研 Rust 声学前端 + SenseVoice-Small Pro 端侧强化 ASR（零 `sherpa-onnx`）
- **零依赖 Rust 2024 声学前端**：自研 Kaldi 80-bin Log-Mel Fbank + LFR(7,6) 帧拼接 + CMVN 归一化，处理 10 秒音频仅需 **`1.491 ms`**（**>6,700× 实时**）；配套自适应 Boll 谱减法 VAD 语音活动检测，单帧耗时仅 **`1.47 µs/帧`**。
- **按需 ONNX Runtime 推理 + 5 项端侧增强**：驱动阿里开源 SenseVoice-Small INT8 模型按需下载运行，并叠加 5 项工程增强——① 75 Hz 低频隆隆声滤除与 AGC 增益调理；② XNNPACK 多核并行推理；③ 650 ms 伪流式中间结果回显；④ 自定义热词纠错器；⑤ 多模态情绪标签同步驱动 3D 伴侣表情。
- **ARM64 真机实测与瘦身成果**：端侧推理 **`155 ms`**（`RTF = 0.019`，**52.6× 实时**）；同时内置 **6 家 BYOK 云端 ASR 服务商**、Android 系统 ASR 回退以及零体积占用的内置 Android 默认 TTS，使 **ARM64 APK 从 99 MB 降至 42 MB（减少 57 MB）**。

### 3. 纯 Compose Canvas 四叉树离线地图引擎（彻底零 WebView / 零 Leaflet）
- 摒弃高内存占用的 WebView 与 Leaflet，直接基于 Jetpack Compose Canvas 实现原生 GPU 瓦片渲染。
- 支持 **L1 16 MB 内存 + L2 100 MB 磁盘 LRU** 二级缓存、`z-1..z-3` 父级瓦片无缝兜底与基于拖动速度向量的预取策略。
- 内置 **156 个离线地标**，完整实现 **WGS-84 ↔ GCJ-02** 坐标转换、**Vincenty 椭球测地线距离**、**Douglas-Peucker 轨迹抽稀**以及硬件 `ColorMatrix` 夜间导航护眼滤镜。

### 4. 零依赖 ISO/IEC 18004 二维码编解码引擎（`SolQrEngine`，彻底移除 ZXing）
- 纯洁净室实现 ISO/IEC 18004 标准：完整覆盖 **Versions 1–40**、GF(256) Reed-Solomon 纠错编码与 8 掩码 N1–N4 罚分寻优器。
- 解码侧自研 **Berlekamp-Massey / Chien 搜索 / Forney 误差值** 完整纠错链，经 **OpenCV 交叉验证 160 / 160 组矩阵逐字节完全一致**。
- 内置圆角码点与中心徽标艺术渲染器，满足日常扫码与品牌二维码生成需求。

### 5. OKLCH + APCA (WCAG 3.0) 光学主题引擎 + AGSL 120Hz GPU 着色器 + Spatial 3D 液态玻璃 UI
- **12 套 Sol Next 原创主题**：在感知均匀的 OKLCH 色彩空间求解，并针对全部 **96 组深浅/材质色板**执行自动化验证，100% 满足 **APCA `|Lc| ≥ 75`** 与 **WCAG AAA ≥ 7:1** 高可读对比度标准。
- **物理光学护眼色温**：在线性光空间中按 **2700K–6500K 普朗克黑体辐射曲线**实时调节暖色温，避免传统滤镜偏色发灰。
- **120Hz GPU 原生着色器与空间 UI**：在 Android 13+ 上通过 `RuntimeShader` 编写 AGSL 液态极光与谐波着色器，结合空间 3D 液态玻璃质感与 **3D 科研灵狐**视觉标识，保持 120Hz 顺滑渲染。

### 6. DAG 拓扑计算图办公套件（`SolOpenOfficeEngine` · 零外部 Jar · 双向互通 WPS）
- **自研依赖图求值内核**：基于 **Kahn 拓扑排序**与 **Kosaraju 强连通分量（SCC）环检测**（自动识别并标记 `#CIRC!` 循环引用）。
- **48 个真实 Excel / WPS 公式函数**：覆盖 `XLOOKUP`、`INDEX`/`MATCH`、`VLOOKUP`、`SUMIF`、`IRR`、`NPV`、`PMT`、`STDEV` 等财务、统计、查表与逻辑函数，并与 WPS 双向互通。
- **矢量图表与多模态文档**：支持柱状图、折线图、饼图 **3 类原生矢量图表**及 **PDF 矢量图表导出**，内置 **5 套原创演示文稿（PPT）主题**，并支持 Markdown 表格、代码块与自定义水印。

### 7. 3D 活体伴侣与漫步灵动岛（`灵狐·朔 / 云豚·悠 / 玄猫·墨 / 浮光水母·汐`）
- **8 张零白边（Zero-Halo）3D 触感渲染资产**（总计仅 **341 KB**），内置四位风格各异的 3D 伴侣。
- 支持 **±22° 实时 3D 透视触摸倾斜**与 Pixar 式挤压拉伸（Squash-and-Stretch）弹簧物理反馈。
- 顶部 **3D 漫步灵动岛**支持点击展开切换伴侣、查看任务状态或一键关闭；配套可关闭的伴侣同步悬浮窗、Muse 风格目标管理（Goals）以及人工介入审批护栏（Human-in-the-Loop）。

### 8. 硬件诊断、车机互联与零 Token 离线工具生态
- **电化学 1D 卡尔曼滤波电池诊断**：基于电压/电流采样实时估计电池内阻与健康度趋势。
- **蓝牙高清编码真监测**：实时读取并展示 **LDAC / LHDC / aptX / AAC / SBC** 实际协商编码、采样率与码率。
- **多协议车机投屏**：适配主流车载投屏与通勤免看屏交互体验。
- **54 项离线核心工具 + 32 套原创模板**：所有工具运行在本地纯 JVM / Rust 环境，断网可用且消耗 0 云端 Token。

---

## 四、26.2 秒真机零剪辑实录演示（翻页即自动播放 · 20 步跨应用找店讲价）

> **真实 Android 手机无加速录屏**：自然语言指令「打开淘宝找个卖5090的商家和他讲价」→ 在后台独立虚拟屏中自动打开淘宝、筛选商品、进入商家聊天并拟定讲价消息；在涉及高额交易入口与发送消息前两次自动弹出人工安全确认，并在未确认发送状态时主动停机防重发。**含两次人工点击确认耗时在内，20 步复杂跨应用流程总计 26.2 秒。**

<div align="center">
  <img src="docs/media/demo/sol-next-demo-preview.gif" alt="Sol Next 26.2 秒真机实录演示（20 步淘宝找 RTX 5090 商家与讲价）" width="280" />
  <br/>
  <sub>▲ 无需点击链接，向下翻页即自动循环播放完整 26.2 秒 20 步真机过程</sub>
</div>

<details>
<summary>▶ 展开带进度条的高清原画视频播放器（可暂停 / 逐帧拖拽）</summary>

https://github.com/user-attachments/assets/4262a5d1-2993-46b8-aebd-5c29f3fddd08

</details>

<sub>备用直链：[国内高速直链 MP4 (760 KB)](https://webui.67-230-181-51.sslip.io/assets/sol-public/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4) · [官网在线播放](https://chongyangzhang92-hub.github.io/Sol-Next/demo.html) · [GitHub Release MP4](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4)</sub>

<div align="center">
<table>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v930/final_06_light_expanded_pip.png" alt="后台独立虚拟屏" width="180"/><br/><sub>后台独立虚拟屏</sub></td>
    <td align="center" width="25%"><img src="docs/media/v931/volume_key_instant_stop.png" alt="音量键瞬停播报" width="180"/><br/><sub>免看屏朗读 · 音量键瞬停</sub></td>
    <td align="center" width="25%"><img src="docs/media/v920/05-ai-call-dial.png" alt="离线语音与 AI 电话" width="180"/><br/><sub>离线语音与 AI 电话辅助</sub></td>
    <td align="center" width="25%"><img src="docs/media/v940/03_quick_model_switch.png" alt="模型与网关工作室" width="180"/><br/><sub>开放模型一键切换</sub></td>
  </tr>
</table>
</div>

---

## 五、研究论文加密阅览方式（所有查看方式均已加密 · 须联系原作者获取密码）

配套研究论文由 **重阳（Chongyang）** 独立撰写，完整著作权归原作者所有（**All Rights Reserved**）。所有查看方式均采用 **AES-256-GCM 高强度加密**，**必须联系原作者获取解密密码**后方可阅读：
- **在线加密阅览室**：[paper.html（输入授权密码解密阅读）](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)
- **联系原作者申请解密密码**：[paper/README.md](paper/README.md) · 邮箱 `chongyangzhang92@gmail.com` · [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) · [GitHub Issues](https://github.com/chongyangzhang92-hub/Sol-Next/issues) · [原作者主页](https://github.com/chongyangzhang92-hub)

---

## 六、下载、运行环境与签名校验（`v0.2.0`）

- **支持平台**：**仅支持 Android 10–16（API 29–36）**，**当前不支持鸿蒙系统（HarmonyOS）**。
- **GitHub Release（最新）**：[`v0.2.0`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0)（ARM64 包体瘦身至 **42 MB**，支持应用内按需加载 SenseVoice-Small Pro 端侧语音模型，零内置 API 密钥）
- **历史版本归档**：[`v0.1.0-beta（首个公开测试版）`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta)

```text
Signing Cert SHA-256 (Official Release Key):
d7a6fed0ff42843a20329944f2b1741060048610546df6cf2ad8179cfe335478

v0.2.0 APK SHA-256:
d07b7f1707dfdbe1d71e4b7c9fdcc695563411c5dd7ee10334f857587f558dba  Sol-Next-v0.2.0-arm64.apk      (43624801 bytes · ~41.6 MB)
52dc3fd512eae671473d1d1057119b01eeff370bc8c4a5717096009be84eace1  Sol-Next-v0.2.0-universal.apk  (76479129 bytes · ~72.9 MB)
```

<details>
<summary>▶ 展开历史版本 v0.1.0-beta 校验记录</summary>

```text
APK SHA-256 (v0.1.0-beta · First Public Beta):
34223166ae4d006c4f23971d30c6c6932917f0bba51bff462c90cf881d1f124f  Sol-Next-v0.1.0-beta-arm64.apk       (352201275 bytes)
711dbc34e8028d94d8a59e63c622aedc6eb9615f1f9529ee2042466e963254ab  Sol-Next-v0.1.0-beta-universal.apk   (392765319 bytes)
```

</details>

---

## 七、开源与致谢

本项目采用 [Sol Next Source-Available License v1.0](LICENSE) 公开源代码（保留所有权利）：**欢迎个人免费下载体验、阅读源码与学习交流**；**但任何个人、团队或组织基于本项目进行的二次开发、修改改编、重新打包分发、集成或商业使用，均必须事先取得原作者 重阳 (Chongyang) 的明确书面授权同意**（联系邮箱：`chongyangzhang92@gmail.com` 或 [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions)，并须保留原作者署名与 [NOTICE](NOTICE)）。由衷感谢所有尊重原创、传播爱与善意的人。

- **研究论文**：全文采用 `AES-256-GCM` 加密归档（[在线阅读入口](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)），欢迎通过 `chongyangzhang92@gmail.com` 或 [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) 联系作者获取阅读密码。
- **多语言导览**：**简体中文** · [English](README.en.md) · [繁體中文](docs/i18n/README.zh-TW.md) · [日本語](docs/i18n/README.ja.md) · [한국어](docs/i18n/README.ko.md) · [Español](docs/i18n/README.es.md) · [Français](docs/i18n/README.fr.md) · [Deutsch](docs/i18n/README.de.md) · [更多语言](docs/i18n/)
