# WatchAIStudio

**WatchAIStudio**（包名：`com.yansheng.watchaistudio`）是一款面向 **Wear OS 圆屏智能手表**（尤其是三星 Galaxy Watch 7 国行版等低内存穿戴设备）的原生 **AIStudio2API** 本地服务管理器。

它将上游静态编译的 `aistudio2api`（`linux-arm64`，内置 SpiderMonkey WAA 引擎）打包为原生 `libaistudio2api.so`，以 **300MB 级严格内存预算 + 仅本机回环监听** 的方式在手表端安全运行，并通过 Wear Compose Material 3 与表盘磁贴提供简洁直观的启停、监控与账户导入体验。

---

## 架构概览

```text
WatchAIStudio/
├── .github/workflows/build.yml        # 构建 linux-arm64 静态内核 + 签名 Wear OS APK
├── app/src/main/java/com/yansheng/watchaistudio/
│   ├── WatchAiStudioApp.kt            # Application 初始化与通知渠道
│   ├── data/Models.kt                 # 内存档位、配置、账户与运行态模型
│   ├── core/
│   │   ├── SettingsRepository.kt      # SharedPreferences 配置与 0700/0600 账户 JSON 仓库
│   │   ├── AiStudioProcessManager.kt  # libaistudio2api.so 进程托管、RSS 采集、日志脱敏
│   │   ├── AiStudioApiClient.kt       # 纯 HttpURLConnection /health 与 /v1/models 探活
│   │   └── WatchAiStudioStateHolder.kt# 全局 StateFlow 状态中心
│   ├── service/
│   │   ├── AiStudioForegroundService.kt # 前台保活、OngoingActivity、4s 轮询与内存熔断
│   │   ├── AccountImportServer.kt     # 临时局域网扫码导入（4 位 PIN、5 分钟超时、防 XSS）
│   │   ├── QrCodeGenerator.kt         # 本地二维码生成（ZXing）
│   │   ├── TileActionReceiver.kt      # 磁贴与通知栏快捷操作
│   │   └── BootCleanupReceiver.kt     # 开关机残留临时文件清理
│   ├── tile/AiStudioTileService.kt    # Wear OS 独立表盘磁贴
│   └── ui/WatchAiStudioViewModel.kt   # 面向 UI 层的响应式业务协调器
└── LICENSE                            # MIT License
```

---

## 300MB 内存优化策略

手表端 RAM 有限，WatchAIStudio 在进程启动时固定注入受控参数：

- **强制回环**：仅绑定 `LISTEN_ADDR=127.0.0.1:<port>`（默认 `2048`），禁止暴露 `0.0.0.0`。
- **轻量后端**：`WAA_BACKEND=spidermonkey`、`WARM_WORKER_LIMIT=0`、`MAX_ACTIVE_WORKERS=1`、`PER_ACCOUNT_CONCURRENCY=1`。
- **Go GC 控顶**：`GOGC=30`、`GOMAXPROCS=2`、`CLEANUP_ENABLED=true`（30 秒周期、180 秒空闲回收、120 秒动作冷却）。
- **关闭冗余落盘**：`LOG_FILE=false`、`REQUEST_BODY_LOG=false`。
- **三档内存档位（`MemoryProfile`）**：

| 档位 | `GOMEMLIMIT` | `WAA_HEAP_MB` | `CLEANUP_MEMORY_HIGH_MB` | `CLEANUP_MEMORY_CRITICAL_MB` | 硬熔断水位 |
|---|---:|---:|---:|---:|---:|
| `ECO`（省电） | 64 MiB | 64 MB | 160 MB | 200 MB | 240 MB |
| `BALANCED`（均衡，默认） | 80 MiB | 96 MB | 200 MB | 250 MB | 280 MB |
| `PERFORMANCE`（宽松） | 96 MiB | 128 MB | 240 MB | 275 MB | 295 MB |

前台服务每 **4 秒** 采集子进程 `VmRSS`（读取 `/proc/<pid>/status`）；连续 **3 次** 超过硬熔断水位时，自动安全重启服务并记录脱敏日志。

---

## 与 WatchMeta 代理协同

- 默认开启上游代理并指向 WatchMeta 本机 Mixed 端口：`http://127.0.0.1:7890`。
- 仅校验放行 `http://`、`https://`、`socks5://` 协议前缀。
- 可在设置中按需关闭代理或切换为其他本地/局域网代理地址。
- 应用全局禁用明文 HTTP（`usesCleartextTraffic="false"`），`network_security_config.xml` 仅放行 `127.0.0.1` 与 `localhost`。

---

## 安全与合规

- **账户权限隔离**：`auth/` 目录权限为 `0700`，保存的账户 `.json` 文件权限为 `0600`，严格文件名白名单与 `canonicalFile` 防路径穿越校验（单文件上限 2MB）。
- **局域网导入防护**：临时 NanoHTTPD 服务（默认端口 `8089`）仅在用户打开导入页时启动，**5 分钟无操作自动关闭**；每次启动通过 `SecureRandom` 生成 **4 位随机 PIN**，使用常数时间比较校验 `X-Import-Pin`，连续错误 **5 次** 自动锁定；响应附带 `X-Content-Type-Options: nosniff`、`Cache-Control: no-store` 与 HTML 转义防 XSS。
- **日志脱敏**：捕获输出前自动脱敏 `Cookie`、`Authorization`、`PROXY_API_KEY`、`SID`、`HSID`、`SSID`、`SAPISID`、`Bearer` 等敏感字段，环形缓冲区最多保留 200 行。
- **禁用系统备份**：`android:allowBackup="false"`，避免凭据被同步至云端。
- **合规提示**：本项目仅用于个人设备本地学习与测试，使用前请阅读并遵守目标服务条款与当地法律法规；请勿将个人账户凭据泄露或用于商业转售。

---

## 致谢

- 上游内核项目：[Mag1cFall/AIStudio2API](https://github.com/Mag1cFall/AIStudio2API)
- 工程架构参考：[yansheng1014/WatchMeta](https://github.com/yansheng1014/WatchMeta)
- 协议许可：本项目采用 [MIT License](./LICENSE)。
