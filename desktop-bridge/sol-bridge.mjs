#!/usr/bin/env node
/**
 * Sol Next Desktop CLI Companion Bridge (v9.5.0) — Zero-Dependency Node.js 18+
 *
 * Connects your macOS / Linux / Windows computer's local AI coding CLIs
 * (Claude Code, Codex, Gemini CLI, OpenCode, Aider, Cursor CLI, Qwen Code, Shell)
 * directly to Sol Next Android with Zero-Knowledge End-to-End Encryption (AES-256-GCM).
 *
 * Quick Start (1 command on any computer with Node.js 18+):
 *   node sol-bridge.mjs
 *
 * Optional flags:
 *   --relay https://webui.67-230-181-51.sslip.io/sol-world/v1/bridge
 *   --port 7788
 *   --cwd /path/to/your/project
 *   --name "My MacBook Pro"
 *   --lan-only
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { spawn, execFileSync } from 'node:child_process';

const DEFAULT_RELAY = 'https://webui.67-230-181-51.sslip.io/sol-world/v1/bridge';
const CONFIG_DIR = path.join(os.homedir(), '.sol-bridge');
const CONFIG_FILE = path.join(CONFIG_DIR, 'config.json');

const args = process.argv.slice(2);
function getArg(flag, fallback) {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : fallback;
}
const LAN_ONLY = args.includes('--lan-only');
const PORT = Number(getArg('--port', '7788')) || 7788;
const WORKSPACE_CWD = path.resolve(getArg('--cwd', process.cwd()));
const MACHINE_NAME = getArg('--name', os.hostname().replace(/\.local$/i, '') || 'My Computer');
const RELAY_URL = LAN_ONLY ? '' : getArg('--relay', DEFAULT_RELAY).replace(/\/+$/, '');

// ---------------------------------------------------------------------------
// 1. Persistent Pairing Identity + AES-256-GCM E2EE (bit-for-bit Kotlin parity)
// ---------------------------------------------------------------------------
function loadOrCreateConfig() {
  fs.mkdirSync(CONFIG_DIR, { recursive: true, mode: 0o700 });
  if (fs.existsSync(CONFIG_FILE)) {
    try {
      const cfg = JSON.parse(fs.readFileSync(CONFIG_FILE, 'utf8'));
      if (cfg.roomId && cfg.keyBase64Url && Buffer.from(cfg.keyBase64Url, 'base64url').length === 32) {
        return cfg;
      }
    } catch {}
  }
  const cfg = {
    roomId: 'sol_' + crypto.randomBytes(12).toString('hex'),
    keyBase64Url: crypto.randomBytes(32).toString('base64url'),
    createdAt: Date.now(),
  };
  fs.writeFileSync(CONFIG_FILE, JSON.stringify(cfg, null, 2), { mode: 0o600 });
  return cfg;
}

const config = loadOrCreateConfig();
const KEY_BUF = Buffer.from(config.keyBase64Url, 'base64url');

function encryptEnvelope(obj) {
  const plaintext = typeof obj === 'string' ? obj : JSON.stringify(obj);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', KEY_BUF, iv);
  const ct = Buffer.concat([cipher.update(plaintext, 'utf8'), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `${iv.toString('base64url')}.${Buffer.concat([ct, tag]).toString('base64url')}`;
}

function decryptEnvelope(envelope) {
  const [ivB64, ctTagB64] = String(envelope || '').trim().split('.');
  if (!ivB64 || !ctTagB64) throw new Error('Invalid E2EE envelope');
  const iv = Buffer.from(ivB64, 'base64url');
  const ctTag = Buffer.from(ctTagB64, 'base64url');
  const ct = ctTag.subarray(0, ctTag.length - 16);
  const tag = ctTag.subarray(ctTag.length - 16);
  const decipher = crypto.createDecipheriv('aes-256-gcm', KEY_BUF, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ct), decipher.final()]).toString('utf8');
}

// ---------------------------------------------------------------------------
// 2. Auto-Detect Mainstream Desktop Coding CLIs
// ---------------------------------------------------------------------------
const CLI_DEFS = [
  { id: 'claude', label: 'Claude Code', bin: 'claude' },
  { id: 'codex', label: 'Codex CLI', bin: 'codex' },
  { id: 'gemini', label: 'Gemini CLI', bin: 'gemini' },
  { id: 'opencode', label: 'OpenCode', bin: 'opencode' },
  { id: 'aider', label: 'Aider', bin: 'aider' },
  { id: 'cursor', label: 'Cursor CLI', bin: 'cursor-agent' },
  { id: 'qwen', label: 'Qwen Code', bin: 'qwen' },
];

function commandExists(bin) {
  try {
    const checker = process.platform === 'win32' ? 'where' : 'which';
    execFileSync(checker, [bin], { stdio: 'ignore' });
    return true;
  } catch {
    return false;
  }
}

function detectInstalledClis() {
  const found = CLI_DEFS.filter((c) => commandExists(c.bin)).map((c) => c.id);
  found.push('shell');
  return found;
}

function getLanIp() {
  const nets = os.networkInterfaces();
  for (const list of Object.values(nets)) {
    for (const net of list || []) {
      if (net.family === 'IPv4' && !net.internal) return net.address;
    }
  }
  return '127.0.0.1';
}

// ---------------------------------------------------------------------------
// 3. Live Session Runner, Streaming Logs, Approval Queue & Git Inspector
// ---------------------------------------------------------------------------
let activeChild = null;
let activeRunId = '';
let activeCliId = '';
let currentWorkspace = WORKSPACE_CWD;
let pendingApproval = null;
let installedClis = detectInstalledClis();
const eventBuffer = [];
let eventSeq = 0;

function pushEvent(type, payload) {
  const ev = {
    seq: ++eventSeq,
    ts: Date.now(),
    type,
    ...payload,
  };
  eventBuffer.push(ev);
  if (eventBuffer.length > 240) eventBuffer.shift();
  relaySendToPhone(ev).catch(() => {});
}

const APPROVAL_PROMPT_RE = /(\[y\/n\]|\(y\/n\)|allow this tool|approve|proceed\?|confirm\?|是否允许|是否继续|按\s*y\s*确认)/i;

function buildSpawnSpec(cliId, prompt, effort) {
  const isWin = process.platform === 'win32';
  switch (cliId) {
    case 'claude':
      return { cmd: 'claude', args: ['-p', prompt] };
    case 'codex':
      return { cmd: 'codex', args: ['exec', prompt] };
    case 'gemini':
      return { cmd: 'gemini', args: ['-p', prompt] };
    case 'opencode':
      return { cmd: 'opencode', args: ['run', prompt] };
    case 'aider':
      return { cmd: 'aider', args: ['--message', prompt, '--yes-always'] };
    case 'cursor':
      return { cmd: 'cursor-agent', args: ['-p', prompt] };
    case 'qwen':
      return { cmd: 'qwen', args: ['-p', prompt] };
    case 'shell':
    default:
      return isWin
        ? { cmd: 'powershell.exe', args: ['-NoProfile', '-Command', prompt] }
        : { cmd: process.env.SHELL || '/bin/zsh', args: ['-lc', prompt] };
  }
}

function startRun({ cli, prompt, workspace, effort }) {
  if (activeChild) {
    try { activeChild.kill('SIGINT'); } catch {}
    activeChild = null;
  }
  const targetCwd = workspace && fs.existsSync(workspace) ? path.resolve(workspace) : currentWorkspace;
  currentWorkspace = targetCwd;
  const cliId = cli || (installedClis[0] || 'shell');
  const spec = buildSpawnSpec(cliId, prompt, effort);
  const runId = 'run_' + crypto.randomBytes(4).toString('hex');
  activeRunId = runId;
  activeCliId = cliId;
  pendingApproval = null;

  pushEvent('run_started', {
    runId,
    cli: cliId,
    cwd: targetCwd,
    prompt: String(prompt).slice(0, 260),
  });

  const child = spawn(spec.cmd, spec.args, {
    cwd: targetCwd,
    env: { ...process.env, FORCE_COLOR: '0', NO_COLOR: '1' },
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  activeChild = child;

  const onChunk = (streamName) => (buf) => {
    const text = buf.toString('utf8').replace(/\x1B\[[0-9;]*[a-zA-Z]/g, '');
    if (!text) return;
    pushEvent('output', { runId, stream: streamName, text: text.slice(0, 3200) });
    if (APPROVAL_PROMPT_RE.test(text)) {
      const approvalId = 'apr_' + crypto.randomBytes(4).toString('hex');
      pendingApproval = { id: approvalId, runId, cli: cliId, prompt: text.trim().slice(-240) };
      pushEvent('approval_needed', pendingApproval);
    }
  };

  child.stdout.on('data', onChunk('stdout'));
  child.stderr.on('data', onChunk('stderr'));
  child.on('error', (err) => {
    pushEvent('run_finished', {
      runId,
      cli: cliId,
      exitCode: -1,
      summary: `启动 ${spec.cmd} 失败：${err.message}`,
    });
    if (activeChild === child) activeChild = null;
  });
  child.on('close', (code) => {
    if (activeChild === child) activeChild = null;
    pendingApproval = null;
    pushEvent('run_finished', {
      runId,
      cli: cliId,
      exitCode: code ?? 0,
      summary: code === 0 ? `${cliId} 任务已完成` : `${cliId} 已结束 (exit=${code})`,
    });
  });
}

function runGitInspect(workspace) {
  const cwd = workspace && fs.existsSync(workspace) ? path.resolve(workspace) : currentWorkspace;
  try {
    const status = execFileSync('git', ['status', '-sb'], { cwd, encoding: 'utf8', timeout: 6000 }).trim();
    const diff = execFileSync('git', ['diff', '--stat'], { cwd, encoding: 'utf8', timeout: 6000 }).trim();
    const log = execFileSync('git', ['log', '-n', '5', '--oneline'], { cwd, encoding: 'utf8', timeout: 6000 }).trim();
    return { ok: true, cwd, status, diff, log };
  } catch (e) {
    return { ok: false, cwd, status: `非 Git 仓库或无法读取：${e.message}`, diff: '', log: '' };
  }
}

function handleCommand(cmdObj) {
  switch (cmdObj.op) {
    case 'ping':
    case 'status':
      installedClis = detectInstalledClis();
      pushEvent('status', {
        machineName: MACHINE_NAME,
        platform: `${os.platform()}/${os.arch()}`,
        cwd: currentWorkspace,
        installedClis,
        busy: Boolean(activeChild),
        activeCli: activeCliId,
        activeRunId,
        pendingApproval,
      });
      break;
    case 'run':
      if (cmdObj.prompt) {
        startRun({ cli: cmdObj.cli, prompt: cmdObj.prompt, workspace: cmdObj.workspace, effort: cmdObj.effort });
      }
      break;
    case 'approve':
      if (activeChild && activeChild.stdin && !activeChild.stdin.destroyed) {
        activeChild.stdin.write(cmdObj.allow ? 'y\n' : 'n\n');
        pendingApproval = null;
        pushEvent('approval_resolved', {
          approvalId: cmdObj.approvalId || '',
          allow: Boolean(cmdObj.allow),
        });
      }
      break;
    case 'stdin':
      if (activeChild && activeChild.stdin && !activeChild.stdin.destroyed && typeof cmdObj.text === 'string') {
        activeChild.stdin.write(cmdObj.text);
      }
      break;
    case 'interrupt':
      if (activeChild) {
        try { activeChild.kill('SIGINT'); } catch {}
        pendingApproval = null;
        pushEvent('output', { runId: activeRunId, stream: 'system', text: '\n[已收到手机端 Ctrl+C 中断指令]\n' });
      }
      break;
    case 'git_diff': {
      const report = runGitInspect(cmdObj.workspace);
      pushEvent('git_report', report);
      break;
    }
    case 'set_cwd':
      if (cmdObj.workspace && fs.existsSync(cmdObj.workspace)) {
        currentWorkspace = path.resolve(cmdObj.workspace);
        pushEvent('status', {
          machineName: MACHINE_NAME,
          platform: `${os.platform()}/${os.arch()}`,
          cwd: currentWorkspace,
          installedClis,
          busy: Boolean(activeChild),
          activeCli: activeCliId,
          activeRunId,
          pendingApproval,
        });
      }
      break;
  }
}

// ---------------------------------------------------------------------------
// 4. Encrypted Cloud Relay Client (Zero-Knowledge Ciphertext Only)
// ---------------------------------------------------------------------------
async function relaySendToPhone(ev) {
  if (!RELAY_URL) return;
  const envelope = encryptEnvelope(ev);
  await fetch(`${RELAY_URL}/push`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ room: config.roomId, dir: 'pc2phone', envelope }),
  });
}

let lastRelaySeq = 0;
async function pollRelayLoop() {
  if (!RELAY_URL) return;
  while (true) {
    try {
      const url = `${RELAY_URL}/poll?room=${encodeURIComponent(config.roomId)}&dir=phone2pc&since=${lastRelaySeq}&wait=20`;
      const res = await fetch(url, { signal: AbortSignal.timeout(25000) });
      if (res.ok) {
        const data = await res.json();
        for (const item of data.items || []) {
          if (item.seq > lastRelaySeq) lastRelaySeq = item.seq;
          try {
            const plain = decryptEnvelope(item.envelope);
            handleCommand(JSON.parse(plain));
          } catch (e) {
            console.error('[E2EE] Ignored undecryptable message:', e.message);
          }
        }
      }
    } catch {
      await new Promise((r) => setTimeout(r, 2000));
    }
  }
}

// ---------------------------------------------------------------------------
// 5. Direct LAN Encrypted HTTP Server (Zero-Latency on Same Wi-Fi / Tailscale)
// ---------------------------------------------------------------------------
const server = http.createServer((req, res) => {
  res.setHeader('Content-Type', 'application/json');
  const u = new URL(req.url || '/', `http://127.0.0.1:${PORT}`);
  if (req.method === 'POST' && u.pathname === '/cmd') {
    let body = '';
    req.on('data', (d) => { body += d; if (body.length > 256 * 1024) req.destroy(); });
    req.on('end', () => {
      try {
        const { room, envelope } = JSON.parse(body);
        if (room !== config.roomId) { res.writeHead(403); res.end('{"ok":false}'); return; }
        const cmd = JSON.parse(decryptEnvelope(envelope));
        handleCommand(cmd);
        res.writeHead(200);
        res.end('{"ok":true}');
      } catch (e) {
        res.writeHead(400);
        res.end(JSON.stringify({ ok: false, error: e.message }));
      }
    });
    return;
  }
  if (req.method === 'GET' && u.pathname === '/events') {
    const room = u.searchParams.get('room');
    const since = Number(u.searchParams.get('since') || '0') || 0;
    if (room !== config.roomId) { res.writeHead(403); res.end('{"ok":false}'); return; }
    const items = eventBuffer
      .filter((e) => e.seq > since)
      .map((e) => ({ seq: e.seq, envelope: encryptEnvelope(e) }));
    res.writeHead(200);
    res.end(JSON.stringify({ ok: true, items }));
    return;
  }
  res.writeHead(200);
  res.end(JSON.stringify({ ok: true, bridge: 'sol-next-desktop-bridge', version: '9.5.0' }));
});

server.listen(PORT, '0.0.0.0', () => {
  const lanUrl = `http://${getLanIp()}:${PORT}`;
  const qs = new URLSearchParams({
    room: config.roomId,
    key: config.keyBase64Url,
    ...(RELAY_URL ? { relay: RELAY_URL } : {}),
    lan: lanUrl,
    name: MACHINE_NAME,
    cwd: currentWorkspace,
  });
  const pairingUri = `solbridge://v1?${qs.toString()}`;

  console.log('\n╔══════════════════════════════════════════════════════════════╗');
  console.log('║     Sol Next v9.5.0 电脑远程编程中枢 (E2EE 端到端加密)       ║');
  console.log('╚══════════════════════════════════════════════════════════════╝');
  console.log(`  电脑名称 : ${MACHINE_NAME} (${os.platform()}/${os.arch()})`);
  console.log(`  工作目录 : ${currentWorkspace}`);
  console.log(`  已检测CLI: ${installedClis.join(', ')}`);
  console.log(`  局域网直连: ${lanUrl}`);
  if (RELAY_URL) console.log(`  加密中继 : ${RELAY_URL} (仅转发 AES-256-GCM 密文)`);
  console.log('\n📱 请复制下方配对链接，在 Sol Next 手机端「远程编程 → 粘贴配对链接」即可 1 秒连接：\n');
  console.log(pairingUri);
  console.log('\n(按 Ctrl+C 随时停止服务；所有代码与终端输出均在本地运行并端到端加密)\n');

  // Announce initial online status cleanly
  handleCommand({ op: 'status' });
  pollRelayLoop();
});
