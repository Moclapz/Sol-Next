# Sol Next

**从「演示玩具」迈向「主力机日用」：面向 Android 10–16 的极速、极省 Token 开源 Rust + Kotlin 移动 AI 智能体（`v0.1.0-beta`）**  
*Beyond Demo Toys: A Production-Grade, Fast & Token-Efficient Open-Source Android AI Agent — First Public Beta*

[![CI](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml/badge.svg)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![Rust 2024](https://img.shields.io/badge/built%20with-Rust%202024%20%2B%20Kotlin-dea584?style=flat-square&logo=rust&logoColor=white)](https://github.com/chongyangzhang92-hub/Sol-Next)
[![Release](https://img.shields.io/badge/release-v0.1.0--beta%20(Public%20Beta)-2563eb?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta)
[![License](https://img.shields.io/badge/license-Apache--2.0-059669?style=flat-square)](LICENSE)

[English](README.en.md) · [学术官网](https://chongyangzhang92-hub.github.io/Sol-Next/) · [🔒 论文加密阅览室（须联系作者获取密码）](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html) · [安全与隐私](SECURITY.md) · [配置指南](docs/guides/BYOK_SETUP.md) · [版本记录](CHANGELOG.md)

> [!TIP]
> **最佳性能与性价比体验建议**：推荐使用 **DeepSeek 官方直连 API**（`https://api.deepseek.com/v1`）——输入完 API Key 后点击**「拉取模型」**，优先选择 **Flash**（若列表中没有 Flash 则选择 **Chat**），并将**思考强度设置为最低**，以发挥满血速度性能与最佳性价比。公开版零内置密钥（BYOK），可在应用内「设置 → 模型与 API 服务商」自由配置。

---

## 致敬与致谢：献给每一位用户、谷歌生态与虚拟屏先驱

> 落到每个人握在掌心的手机上，真正有价值的技术从不在于晦涩的术语，而在于日常使用时的从容与克制——是想办一件事不必苦等数十秒的轻快，是不必为高频任务支付高昂 Token 账单的安心，也是开车时轻按音量键就能安静下来的片刻。
>
> **Sol Next 第一版公开测试版（`v0.1.0-beta`）**走到今天，凝聚着无数真实手机用户的耐心测试、坦率批评与信任。**致敬每一位用过、试过、批评过、鼓励过，以及即将打开本项目的人。愿技术永远安静、克制、省心，把时间真正还给生活。**
>
> 同时，谨以谦逊之心致敬以下给予我们深厚启发的生态与先驱：
> - **致敬谷歌（Google）及 Android 开源生态**：感谢 Android 开放系统（AOSP）、Jetpack Compose 与 Material 3 设计体系给予本项目的丰厚工程与交互借鉴；
> - **致敬手机后台虚拟屏执行工作的开创者——Mika 作者**：诚挚敬佩 Mika 作者在移动端后台隔离虚拟屏执行方向上的先驱探索，让“不打扰前台使用、在后台安静完成任务”成为可能；
> - **致敬全球开源社区**：感谢 Rust、Kotlin 及各项开源生态维护者。
>
> —— **重阳（Chongyang）**

---

## 一、为何市面上多数手机智能体至今仍停留在「玩具阶段」？

审视当前市面上林林总总的手机 AI 智能体方案，若剥离剪辑精美的宣传片、放回普通人的主力手机做真实日常使用，绝大多数同类方案仍普遍受困于两项根本性短板：

1. **执行速度极慢，等待成本高于亲手操作**：常规跨应用多步任务动辄耗时数十秒乃至一分钟以上，步与步之间停顿冗长，用户与其枯等智能体慢慢摸索，不如自己动手指点两下；
2. **云端 Token 消耗极高，日常高频使用根本用不起**：每一步操作都要付出沉重的云端算力与 Token 代价，跑寥寥几条跨应用任务便账单飙升，长期使用极不经济。

正因“**既慢又贵**”，市面上绝大多数手机智能体至今仍基本停留在**「仅可尝鲜演示、难以真正日用」的玩具阶段**。

---

## 二、Sol Next 的决定性产品优势（从「玩具」跨越到「生产力工具」）

针对上述行业顽疾，**Sol Next（`v0.1.0-beta`）**历经系统性工程打磨，在真实 Android 手机上交出了截然不同的日用体验答卷：

| 对比维度 | 市面常规手机智能体（行业普遍痛点） | **Sol Next `v0.1.0-beta`（主力机日用级体验）** |
| :--- | :--- | :--- |
| **真实执行速度** | 极慢，常规跨应用任务动辄数十秒甚至超一分钟，难以忍受等待 | **极速响应**：实机无剪辑 **26.2 秒**完成 20 步复杂跨应用流程（含两次人工安全确认），高频日常任务迅捷如原生交互 |
| **云端 Token 消耗** | 极高，单次任务消耗惊人，高频使用账单沉重 | **极度省 Token**：大幅压缩单次与长期高频任务的云端 Token 支出，日常高频使用依然轻盈省钱 |
| **前台使用干扰** | 往往霸占主屏，任务期间用户无法正常使用手机 | **后台独立虚拟屏静默办事**：任务在独立后台空间安静完成，不抢占、不打扰前台主屏 |
| **语音与通知体验** | 高度依赖云端付费语音接口，延迟高且易受网络波动影响 | **全离线低延迟语音与免看屏朗读**：无需云端语音 API，通勤播报自动隐藏验证码，轻按音量键瞬间静音 |
| **安全与密钥隐私** | 常见闭源中转或缺乏高危拦截 | **高危操作强制人工确认 + 零内置密钥（BYOK / 本地 Ollama）**：原生 Rust 2024 + Kotlin 构建（0 Python），密钥仅存于本机 |

---

## 三、26.2 秒真机零剪辑实录演示（翻页即自动播放 · 20 步跨应用找店讲价）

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

<sub>备用直链：[国内高速直链 MP4 (760 KB)](https://webui.67-230-181-51.sslip.io/assets/sol-public/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4) · [官网在线播放](https://chongyangzhang92-hub.github.io/Sol-Next/#demos) · [GitHub Release MP4](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4)</sub>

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

## 四、研究论文加密阅览方式（所有查看方式均已加密 · 须联系原作者获取密码）

配套研究论文由 **重阳（Chongyang）** 独立撰写，完整著作权归原作者所有（**All Rights Reserved**）。所有查看方式均采用 **AES-256-GCM 高强度加密**，**必须联系原作者获取解密密码**后方可阅读：
- **在线加密阅览室**：[paper.html（输入授权密码解密阅读）](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)
- **联系原作者申请解密密码**：[paper/README.md](paper/README.md) · [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) · [GitHub Issues](https://github.com/chongyangzhang92-hub/Sol-Next/issues) · [原作者主页](https://github.com/chongyangzhang92-hub)

---

## 五、第一版公开测试版下载与校验（`v0.1.0-beta`）

- **支持平台**：**仅支持 Android 10–16（API 29–36）**，**当前不支持鸿蒙系统（HarmonyOS）**。
- **GitHub Release**：[`v0.1.0-beta（第一版公开测试版）`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta)（已内置完整离线语音模型，零内置 API 密钥）
- **直接下载**：[ARM64 APK (GitHub)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-arm64.apk) · [ARM64 APK (国内高速直链)](https://webui.67-230-181-51.sslip.io/assets/sol-public/v0.1.0-beta/Sol-Next-v0.1.0-beta-arm64.apk) · [Universal APK (GitHub)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-universal.apk)

```text
Signing Cert SHA-256:
d7a6fed0ff42843a20329944f2b1741060048610546df6cf2ad8179cfe335478

APK SHA-256 (v0.1.0-beta · First Public Beta):
34223166ae4d006c4f23971d30c6c6932917f0bba51bff462c90cf881d1f124f  Sol-Next-v0.1.0-beta-arm64.apk       (352201275 bytes)
711dbc34e8028d94d8a59e63c622aedc6eb9615f1f9529ee2042466e963254ab  Sol-Next-v0.1.0-beta-universal.apk   (392765319 bytes)
```

---

## 六、开源与致谢

本项目采用 [Apache License 2.0](LICENSE) **完全开源**，真诚**鼓励大家自由下载、复刻（Fork）、优化、二次开发与广泛传播**，非常希望更多开发者一起参与二次开发，让好用的 AI 工具惠及每一个人（保留原作者 **重阳 / Chongyang** 署名即可，详见 [NOTICE](NOTICE)）。由衷感谢所有传播爱与善意的人。

- **研究论文**：全文采用 `AES-256-GCM` 加密归档（[在线阅读入口](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)），欢迎通过 [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) 联系作者获取阅读密码。
- **多语言导览**：**简体中文** · [English](README.en.md) · [繁體中文](docs/i18n/README.zh-TW.md) · [日本語](docs/i18n/README.ja.md) · [한국어](docs/i18n/README.ko.md) · [Español](docs/i18n/README.es.md) · [Français](docs/i18n/README.fr.md) · [Deutsch](docs/i18n/README.de.md) · [更多语言](docs/i18n/)
