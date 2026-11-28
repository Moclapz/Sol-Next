# Sol Next — 项目概览与二次开发说明（Project Overview & Extensibility）

> 作者：**重阳（Chongyang）** · 协议：**Apache License 2.0** · 平台：**Android 10–16（API 29–36），当前不支持鸿蒙系统（HarmonyOS）**

Sol Next 是一个完全开源的原生 Rust 2024 + Kotlin Android 手机 AI 智能体，聚焦于将手机智能体从“慢且费 Token 的演示玩具”推进到真正流畅、省 Token、可日常使用的工程体验。

## 仓库结构一览（欢迎学习与二次开发）

- `app/`：Android Material 3 / Jetpack Compose 客户端与界面层（零内置 Key，支持 BYOK 与本地 Ollama）
- `sol-core/`：纯 Kotlin 核心逻辑模块，内含开放扩展接口 `ai.sol.next.core.open.SolExtensionSdk`（支持自定义 Planner、自定义工具与上下文适配器二次开发）及基础完整性工具
- `rust/sol-kernel/`：Rust 2024 原生库与发布期编译/链接加固模块
- `src/`：零第三方依赖的 Rust 2024 桌面 CLI（`sol-cli`）与标准 `stdio` MCP Server（`sol-mcp`）
- `docs/`：双语项目主页与在线加密论文阅读器
- `paper/`：AES-256-GCM 加密归档的学术论文容器（阅读全文欢迎联系原作者 `重阳 (Chongyang)` 获取访问密码）

## 开源与署名

本项目遵循 [Apache License 2.0](LICENSE) 完全开源，鼓励大家自由优化、二次开发与广泛传播，让真正快速、省心的手机 AI 智能体惠及每一个人；由衷感谢所有传播爱与善意的人。 请按 [NOTICE](NOTICE) 保留原作者 **`重阳 (Chongyang)`** 的署名与仓库链接。
