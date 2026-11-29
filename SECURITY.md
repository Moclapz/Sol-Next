# Security Policy / 安全策略

- **零内置 API Key**：Sol Next 不内置、不写死任何 API Key 或中转凭证。所有模型凭证由用户在本地自行配置（BYOK / Ollama），直连所选模型服务商。
- **敏感操作人工确认**：涉及支付、密码、删除、对外发送等高敏感操作默认遵循失败关闭（fail-closed）原则，暂停并交由用户亲自确认。
- **平台范围**：当前仅支持 **Android 10–16（API 29–36）**，不支持鸿蒙系统（HarmonyOS）。
- **开源协议与署名**：本项目以 [Sol Next Source-Available License v1.0 (written consent required for derivative works)](LICENSE) 完全开源，欢迎学习与二次开发；请按 [NOTICE](NOTICE) 保留原作者 `重阳 (Chongyang)` 署名。
- **漏洞反馈**：如发现任何安全问题，欢迎通过 [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) 或私信联系原作者 `重阳 (Chongyang)`。
