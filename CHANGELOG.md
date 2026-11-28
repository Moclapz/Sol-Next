# Changelog

## v0.1.0-beta (First Public Beta) — 2026

- 首个面向公众的完全开源测试版发布，支持 **Android 10–16（API 29–36）**（当前不支持鸿蒙系统）。
- 聚焦“快”与“极省 Token”的真机体验，附 26.2 秒一镜到底 20 步真实跨应用交互实录（含 2 次人工安全确认）。
- 零内置 API Key，支持 BYOK 与本地 Ollama；推荐直连 DeepSeek 官方 API（`https://api.deepseek.com/v1`），输入 Key 后点击「拉取模型」，优先选 Flash（无 Flash 选 Chat），思考强度设为最低。
- 独立后台虚拟屏执行、离线低延迟语音与通知播报（按一次音量键立刻静音）、敏感操作默认失败关闭人工确认。
- 同步提供零依赖 Rust 2024 桌面 CLI（`sol-cli`）、标准 `stdio` MCP Server（`sol-mcp`）以及开放扩展接口 `SolExtensionSdk`，欢迎社区二次开发。
- 以 [Apache License 2.0](LICENSE) 完全开源（请保留原作者 `重阳 (Chongyang)` 署名）；配套研究论文采用 AES-256-GCM 加密归档，欢迎联系原作者获取阅读密码。
