# DailyTask 设计说明书

> 版本：对应 **2.4.2.2**（`app/build.gradle` 中 `versionName`）
> 适用读者：维护者、二次开发者、需要排查线上问题的使用者
> 用户使用教程请看根目录 [README.md](../README.md)；优化清单见 [OPTIMIZATION.md](OPTIMIZATION.md)。

---

## 目录

- [1. 项目定位](#1-项目定位)
- [2. 技术栈与构建环境](#2-技术栈与构建环境)
- [3. 工程结构](#3-工程结构)
- [4. 总体设计框架](#4-总体设计框架)
- [5. 模块职责](#5-模块职责)
- [6. 进程内通信机制](#6-进程内通信机制)
- [7. 核心业务流程](#7-核心业务流程)
- [8. 数据与存储设计](#8-数据与存储设计)
- [9. 权限与系统能力](#9-权限与系统能力)
- [10. 配置项说明](#10-配置项说明)
- [11. 远程指令协议](#11-远程指令协议)
- [12. 构建、签名与发布](#12-构建签名与发布)
- [13. 已知限制与排障](#13-已知限制与排障)
- [14. 目标架构演进方向](#14-目标架构演进方向)

---

## 1. 项目定位

DailyTask 是一个**纯本地运行**的 Android 无人值守考勤辅助工具：

- 在指定时间自动拉起目标考勤 App（钉钉 / 企业微信 / 飞书 / 移动办公 M3）；
- 通过**通知栏监听**（仅钉钉）或**全屏截屏**判断打卡是否成功；
- 通过**QQ 邮箱 SMTP** 或**企业微信机器人 Webhook** 把结果推送给用户；
- 通过 QQ / 微信 / TIM / 支付宝 / QQ 邮箱的**通知消息**接收远程指令（固定前缀 `DT#`）；
- 提供悬浮窗倒计时、伪装息屏（黑屏 + 时钟）、节假日跳过、随机时间等辅助能力。

设计上的三个关键词：

| 关键词 | 含义 |
|---|---|
| 无服务端 | 无后端、无账号体系，所有配置和结果都在本机 |
| 事件驱动 | 大量使用 `SharedFlow` 在 Service / 单例 / Activity 之间传递事件 |
| 系统能力拼装 | 通知监听、MediaProjection、悬浮窗、前台服务、精确时间轮询组合出完整链路 |

---

## 2. 技术栈与构建环境

| 分类 | 选型 | 版本 / 配置 |
|---|---|---|
| 语言 | Kotlin + 少量 Java | Kotlin 2.1.10，JVM target 17 |
| 构建 | Gradle + AGP | Gradle 8.11.1，AGP 8.9.1 |
| Android | compileSdk / targetSdk / minSdk | 36 / 36 / 26 |
| UI | View 体系（非 Compose） | AppCompat 1.7.1、Material 1.13.0、ViewBinding |
| 异步 | Kotlin Coroutines + Flow | `SharedFlow`、`StateFlow`、`CompletableDeferred`、`select` |
| 数据库 | Room | room-runtime 2.8.2，`annotationProcessor` 编译 |
| 键值存储 | SharedPreferences | 二次封装 `SaveKeyValues` |
| 结构化配置 | JSON 文件 + Gson | 自定义 `ConfigStore` |
| 网络 | Retrofit + OkHttp | app：Retrofit 3.0.0 / OkHttp 5.4.0；lite：Retrofit 2.11.0 / OkHttp 4.12.0 |
| 邮件 | JavaMail for Android | android-mail / android-activation 1.6.8 |
| 图片 | Glide（仅 lite） | 4.16.0 |
| 原生 | CMake + JNI | NDK 21.4.7075529，C++14，4 个 ABI |

构建配置要点：

- 仓库使用阿里云 Maven 镜像 + jitpack（`settings.gradle`），适配国内网络；
- `settings.gradle` 注册了 `foojay-resolver` 插件，但两个模块已不使用 Java Toolchain，属于冗余配置；
- `gradle.properties` 开启了并行构建、构建缓存、按需配置；
- 根目录 `build.gradle` 同时声明 `com.android.application` 与 `com.android.library` 两个插件版本。

---

## 3. 工程结构

```
DailyTask/
├── app/                         # 主应用模块
│   ├── src/main/
│   │   ├── cpp/                 # JNI：水印文案（防倒卖提示）
│   │   ├── assets/              # 常见问题 JSON
│   │   ├── java/com/pengxh/daily/app/
│   │   │   ├── DailyTaskApplication.kt
│   │   │   ├── ui/              # Activity 层
│   │   │   ├── service/         # 系统服务层
│   │   │   ├── utils/           # 领域逻辑 / 单例 / 控制器
│   │   │   ├── sqlite/          # Room 实体、DAO、Wrapper
│   │   │   ├── model/           # 导入导出 / 问答数据模型
│   │   │   ├── retrofit/        # 企业微信 Webhook 接口
│   │   │   ├── extensions/      # Context / Bean / View 扩展
│   │   │   ├── adapter/         # 任务列表适配器
│   │   │   └── widget/          # 自定义 View
│   │   └── res/
│   └── build.gradle
├── lite/                        # 通用 Android 工具库（Kotlin）
│   ├── base/                    # KotlinBaseActivity / Fragment
│   ├── adapter/                 # 通用 RecyclerView Adapter
│   ├── extensions/              # Kotlin 扩展函数集合
│   ├── widget/                  # 对话框、弹窗、自定义控件
│   ├── utils/                   # SP、Retrofit、文件、Socket、HTML 渲染
│   └── divider/                 # ItemDecoration
├── docs/
│   ├── ARCHITECTURE.md          # 本文件
│   └── OPTIMIZATION.md          # 优化建议
├── README.md                    # 用户手册
├── CHANGELOG.md
└── REVIEW.md                    # 按功能线的测试路线图
```

---

## 4. 总体设计框架

### 4.1 现状分层

```mermaid
flowchart TB
    subgraph UI["表现层 · app/ui"]
        MA[MainActivity<br/>任务列表 / 启动停止 / 事件响应]
        SA[SettingsActivity<br/>权限与服务开关]
        TCA[TaskConfigActivity<br/>调度参数 / 导入导出]
        MCA[MessageChannelActivity<br/>邮件 / 企微配置]
        CMA[CommandActivity<br/>指令列表]
        QAA[QuestionAndAnswerActivity]
    end

    subgraph SVC["系统服务层 · app/service"]
        FGS[ForegroundRunningService<br/>前台保活 + 托管调度协程]
        NLS[NotificationMonitorService<br/>通知监听 / 打卡识别 / 指令解析]
        CIS[CaptureImageService<br/>MediaProjection 截屏]
        FWS[FloatingWindowService<br/>悬浮窗倒计时 / 内存监控]
    end

    subgraph DOM["领域与协调层 · app/utils"]
        TS[TaskScheduler<br/>任务调度核心]
        MD[MessageDispatcher<br/>消息渠道分发]
        EM[EmailManager<br/>QQ 邮箱 SMTP]
        RSM[RetrofitServiceManager<br/>企微 Webhook]
        CHM[ChinaHolidayManager<br/>节假日数据]
        CWM[CustomWorkdayManager<br/>自定义工作日]
        MVC[MaskViewController<br/>伪装息屏]
        GC[GestureController<br/>手势]
        FWC[FloatingWindowController<br/>悬浮窗事件]
        CS[ConfigStore<br/>JSON 配置]
        LFM[LogFileManager<br/>运行日志]
    end

    subgraph DATA["数据层"]
        ROOM[(Room<br/>DailyTask.db)]
        SP[(SharedPreferences<br/>SaveKeyValues)]
        JSON[(DailyTaskConfig.json)]
        LOG[(app_runtime_log.txt)]
    end

    subgraph EXT["外部能力"]
        NLSvc[系统通知服务]
        MP[MediaProjection]
        OVL[SYSTEM_ALERT_WINDOW]
        SMTP[QQ SMTP]
        WXQY[企业微信机器人]
        CDN[chinese-days CDN]
    end

    MA --> TS
    MA --> MD
    MA --> NLS
    MA --> CIS
    MA --> FWS
    SA --> NLS
    SA --> CIS
    SA --> FWS
    TCA --> CS
    TCA --> ROOM
    MCA --> MD

    FGS --> TS
    NLS --> MD
    NLS --> TS
    NLS --> ROOM
    CIS --> MD
    FWS --> MD

    TS --> ROOM
    TS --> SP
    TS --> MD
    TS --> CHM
    TS --> CWM
    MD --> EM
    MD --> RSM
    EM --> CS
    CHM --> CS

    NLS -. 系统绑定 .-> NLSvc
    CIS -. 投屏授权 .-> MP
    FWS -. 悬浮窗 .-> OVL
    EM -. SMTP .-> SMTP
    RSM -. HTTPS .-> WXQY
    CHM -. HTTPS .-> CDN
```

### 4.2 设计特征

| 特征 | 体现 |
|---|---|
| 单例承载状态 | `TaskScheduler`、`MessageDispatcher`、`ChinaHolidayManager`、`ConfigStore` 均为 `object` |
| Service 承载生命周期 | 调度协程的作用域由 `ForegroundRunningService` 注入，进程存活即调度存活 |
| Activity 既是 UI 又是事件中枢 | `MainActivity` 订阅 `NotificationMonitorService.events` 并调用调度器 |
| 事件用全局 SharedFlow | 没有使用 ViewModel / LiveData / DataStore，模块间靠全局 Flow 解耦 |
| 数据双轨制 | Room 存任务与通知；SharedPreferences 存配置；JSON 文件存邮箱与节假日缓存 |
| 无依赖注入 | 依赖通过 `Application` 单例、`object`、`context` 扩展函数直接获取 |

---

## 5. 模块职责

### 5.1 app / ui

| 类 | 行数 | 职责 |
|---|---:|---|
| `MainActivity` | 679 | 任务列表展示与增删改、启动/停止调度、订阅所有运行事件、监听音量键与手势、处理远程指令结果、超时回主页 |
| `SettingsActivity` | 537 | 目标 App 选择、通知监听/截屏服务开关、结果来源单选、手势/返回桌面/省电/远程打卡截图开关 |
| `TaskConfigActivity` | 391 | 重置时间、超时时间、打卡口令、工作日、随机时间范围、配置导入导出 |
| `MessageChannelActivity` | 179 | 邮箱 / 企业微信配置与测试发送 |
| `CommandActivity` | 83 | 远程指令速查表，点击复制 |
| `QuestionAndAnswerActivity` | 71 | 读取 assets 中的 Q&A JSON 渲染 |

`MainActivity` 的入口顺序为 `KotlinBaseActivity.onCreate()` → `initViewBinding` → `setupTopBarLayout` → `initOnCreate` → `initEvent`。

### 5.2 app / service

| 服务 | 类型 | 职责 |
|---|---|---|
| `ForegroundRunningService` | `dataSync` 前台服务 | 保活；创建通知渠道；托管 `TaskScheduler` 协程作用域；每分钟 `TIME_TICK` 兜底检查每日重置；低电量提醒 |
| `NotificationMonitorService` | `NotificationListenerService` | 监听系统通知；识别目标 App 打卡成功；保存通知记录；解析 `DT#` 远程指令 |
| `CaptureImageService` | `mediaProjection` 前台服务 | 持有 `MediaProjection`、`VirtualDisplay`、`ImageReader`；按请求截屏并保存 PNG；黑屏重试 |
| `FloatingWindowService` | 普通 Service + 悬浮窗 | 显示悬浮倒计时球；内存占用环形进度；内存 > 90% 提醒 |

### 5.3 app / utils（领域与协调）

| 类 | 职责 |
|---|---|
| `TaskScheduler` | 每日调度核心：防重入、节假日/工作日过滤、构建当日排程、倒计时、拉起 App、`select` 等待打卡或超时、每日重置等待 |
| `MessageDispatcher` | 消息渠道统一入口：按配置分流到邮件或企微；统一追加日期、电量、版本号 |
| `EmailManager` | QQ SMTP 发送纯文本 / 带附件邮件 |
| `RetrofitServiceManager` | 企业微信机器人 `text` / `image` 消息 |
| `ChinaHolidayManager` | 从 CDN 下载当年节假日/补班数据，解析并缓存到 `ConfigStore` |
| `CustomWorkdayManager` | 用户自定义一周工作日，序列化为 `1,2,3,4,5` |
| `MaskViewController` | 伪装息屏：隐藏状态栏、亮度归零、黑色蒙层 + 30 秒漂移时钟 |
| `GestureController` | 上/下滑切换蒙层（阈值 1000px） |
| `FloatingWindowController` | 悬浮窗时间、超时值、可见性的 SharedFlow 出口 |
| `ConfigStore` | 线程安全的 JSON 文件配置中心（读写锁 + 全量落盘） |
| `LogFileManager` | 5MB 轮转、最多 5 份的运行日志 |
| `ProjectionSession` | `MediaProjection` 的全局状态机（`IDLE / ACTIVE / NEED_AUTH`） |
| `Constant` | 所有 SP key、包名、默认值、目标 App 映射 |

### 5.4 app / sqlite

- `DailyTaskDataBase`：Room 数据库，version = 1，两张表。
- `DailyTaskBean`：`daily_task_table(id, time)`，`time` 为 `HH:mm:ss` 字符串。
- `NotificationBean`：`notice_record_table(id, packageName, noticeTitle, noticeMessage, postTime)`，`postTime` 为 `yyyy-MM-dd HH:mm:ss` 字符串。
- `DatabaseWrapper`：对 DAO 的 `object` 包装，统一 `suspend` 调用。

### 5.5 lite 模块

`lite` 是一个通用工具库，app 实际依赖的只是一小部分：

```
KotlinBaseActivity / KotlinBaseFragment
NormalRecyclerAdapter / ViewHolder
RecyclerViewItemBorder
LoadingDialog / BottomActionSheet / AlertInputDialog
SaveKeyValues / RetrofitFactory / HtmlRenderEngine
extensions.*（dp2px、show、navigatePageTo、toJson 等）
```

仓库中还包含 **当前 app 未使用** 的能力：Socket（Netty TCP/UDP/WebSocket）、`HttpRequestKit`、`FileDownloadManager`、多选/单选/图片适配器、多个自定义控件等。这使得 lite 引入了 Netty 等较重依赖（见 [OPTIMIZATION.md](OPTIMIZATION.md)）。

---

## 6. 进程内通信机制

项目几乎不直接持有对象引用，模块间通过**全局 SharedFlow / StateFlow** 通信。维护时务必理解每条流的语义。

| 流 | 定义位置 | 生产者 | 消费者 | 缓冲 / 语义 |
|---|---|---|---|---|
| `TaskScheduler.isRunning` | `TaskScheduler` | 调度器自身 | `MainActivity` | `StateFlow`，可随时读取当前值 |
| `TaskScheduler.tipsEvent` | `TaskScheduler` | 调度器 | `MainActivity` | `SharedFlow(extraBufferCapacity=1)`，跳过/执行中/完成 |
| `TaskScheduler.returnToApp` | `TaskScheduler` | 调度器 | `MainActivity` | `SharedFlow`，超时后回主页 |
| `NotificationMonitorService.events` | `NotificationMonitorService` | 通知服务 | `MainActivity` | `SharedFlow(extraBufferCapacity=2)`，6 种 `MonitorEvent` |
| `NotificationMonitorService.listenerState` | `NotificationMonitorService` | 通知服务 | `SettingsActivity` | `SharedFlow(replay=1)` |
| `CaptureImageService.projectionEvents` | `CaptureImageService` | 截屏服务 | `SettingsActivity` | `SharedFlow`，`Ready / Failed` |
| `CaptureImageService.captureResults` | `CaptureImageService` | 截屏服务 | `requestCaptureScreen()` | 私有 `SharedFlow` |
| `FloatingWindowController.timeTick/overtime/visibility` | `FloatingWindowController` | 调度器 / Activity / 设置 | `FloatingWindowService` | `SharedFlow` |
| `ForegroundRunningService.notificationText` | 前台服务 | 调度器 / 服务 | 服务自身 | 更新常驻通知文字 |
| `ForegroundRunningService.resetTickTime/resetTaskTime` | 前台服务 | 服务 / 设置页 | `MainActivity` / 服务自身 | 重置倒计时 |
| `ChinaHolidayManager.syncResult` | 节假日管理 | 网络同步 | `SettingsActivity` | `SharedFlow` |

**关键约束**：`SharedFlow` 默认没有 replay，且 `tryEmit` 在无收集者时可能丢弃。因此：

> 远程指令最终由 `MainActivity` 消费，一旦 Activity 不存在（被系统回收、用户退出），指令事件会被丢弃。这是当前远程控制的可靠性短板。

`TaskScheduler` 内部的打卡信号则使用 `CompletableDeferred`，并通过 `select { timeoutJob.onJoin / deferred.onAwait }` 做竞态等待，避免超时与成功分支同时推进。

---

## 7. 核心业务流程

### 7.1 应用启动

```mermaid
sequenceDiagram
    participant A as DailyTaskApplication
    participant MA as MainActivity
    participant FGS as ForegroundRunningService
    participant NLS as NotificationMonitorService
    participant CIS as CaptureImageService

    A->>A: onCreate：SaveKeyValues / MessageDispatcher / LogFileManager / ConfigStore / Room
    MA->>MA: onCreate：加载任务列表、注册 ViewBinding
    MA->>FGS: startForegroundService()
    MA->>MA: 若无悬浮窗权限 → 跳授权页
    MA->>FGS: 订阅 resetTickTime / isRunning / tipsEvent / returnToApp
    MA->>NLS: 订阅 events
    MA->>MA: checkMissedReset()（兜底每日重置）
    FGS->>FGS: onCreate：TaskScheduler.attach(serviceScope)
    NLS->>NLS: onListenerConnected → listenerState
    CIS->>CIS: 用户授权后 onStartCommand → 建立 MediaProjection
```

> 注意：`MainActivity` 先调用 `startForegroundService()`，之后同步执行 `checkMissedReset()`；而 `TaskScheduler.attach()` 发生在前台服务异步的 `onCreate` 中。冷启动场景下 `checkMissedReset()` 可能早于 `attach()`，导致 `startTask()` 因 `scope == null` 直接返回。详见 [OPTIMIZATION.md](OPTIMIZATION.md) 的 P0-1。

### 7.2 每日任务调度

```mermaid
sequenceDiagram
    participant TS as TaskScheduler
    participant DB as Room
    participant CHM as 节假日
    participant FW as 悬浮窗
    participant APP as 目标 App
    participant NLS as 通知监听
    participant MD as 消息渠道

    TS->>TS: startTask()：isRunning 防重入、检查 scope
    loop 每天
        alt 节假日 / 休息日
            TS->>MD: 发送“任务跳过通知”
        else 工作日
            TS->>DB: loadAllTask()
            TS->>TS: resolveExecutionTime()：计划时间 + 随机分钟/秒
            TS->>TS: 过滤已过期任务，按时间排序
            loop 每个任务
                TS->>FW: 每秒更新倒计时
                TS->>APP: openApplication()
                par 超时分支
                    TS->>TS: delay(超时秒数)
                    TS->>CIS: 最后 5 秒兜底截屏（截屏来源时）
                and 打卡成功分支
                    NLS-->>TS: notifyClockIn()
                end
                alt 超时
                    TS->>MA: returnToApp
                    TS->>MD: 发送失败/截图
                end
            end
        end
        TS->>TS: waitUntilNextReset()：delay 到重置时间
    end
```

时间计算细节：

- 计划时间来自 `DailyTaskBean.time`（`HH:mm:ss`）；
- `resolveExecutionTime()` 在开启随机时间时，用 `当天日期|任务id|计划时间|随机范围` 的 hash 作为随机种子，保证**同一天多次计算得到相同时间**；
- 结果统一裁剪到 `00:00:00 ~ 23:59:59`；
- 倒计时使用 `SystemClock.elapsedRealtime()` 自校准，设备休眠唤醒后不会漂移。

跳过规则优先级：

1. 调休补班日 → **必须执行**；
2. 法定节假日 → 跳过；
3. 用户自定义的一周休息日 → 跳过；
4. 其余 → 执行。

### 7.3 打卡结果识别

| 结果来源 | 条件 | 识别方式 |
|---|---|---|
| 通知监听（0） | 目标 App 为钉钉 | 通知包名 == 钉钉，且正文包含“成功” |
| 截屏服务（1） | 任意目标 App | 超时前 5 秒或远程指令触发 `MediaProjection` 截屏，发送图片 |

识别成功后的链路：

```
NotificationMonitorService.onNotificationPosted()
  → emitMonitorEvent(ClockInSuccess)
  → MainActivity.handleMonitorEvent()
  → TaskScheduler.notifyClockIn()
  → CompletableDeferred.complete()
  → select 走「打卡成功」分支，推进下一个任务
```

### 7.4 远程指令

```mermaid
sequenceDiagram
    participant IM as QQ/微信/TIM/支付宝/QQ邮箱
    participant NLS as NotificationMonitorService
    participant MD as MessageDispatcher
    participant MA as MainActivity
    participant TS as TaskScheduler
    participant CIS as CaptureImageService

    IM-->>NLS: 消息通知
    NLS->>NLS: lastIndexOf("DT#")，截取其后首个单词
    alt 执行任务 / 终止任务
        NLS-->>MA: MonitorEvent.Start/StopTaskCommand
        MA->>TS: startTask() / stopTask()
    else 息屏 / 亮屏
        NLS-->>MA: Show/HideMaskCommand
        MA->>MA: MaskViewController
    else 截屏
        NLS->>NLS: openApplication()
        NLS-->>MA: AppOpenedForScreenshot
        MA->>CIS: requestCaptureScreen()
    else 打卡（自定义口令）
        NLS->>NLS: openApplication()
        NLS-->>MA: AppOpenedForRemoteClockIn
        MA->>MA: 倒计时后截图/返回
    else 考勤记录 / 状态查询 / 开启循环 / 关闭循环
        NLS->>MD: 直接发送结果消息
    end
```

### 7.5 截屏链路

1. 用户在设置页通过 `MediaProjectionManager.createScreenCaptureIntent()` 授权；
2. 授权结果通过 `Intent` 传入 `CaptureImageService.onStartCommand()`；
3. 服务调用 `getMediaProjection()`，注册 `MediaProjection.Callback`，状态写入 `ProjectionSession`；
4. 创建 `ImageReader` + `VirtualDisplay`；
5. 截屏请求通过 `_captureScreenRequest` 触发 `captureScreen()`：
   - 优先取 `ImageReader` 中已有帧；
   - 1 秒超时；若为黑屏且重试次数 < 2，则 1 秒后重试；
   - 截取屏幕中间区域，保存到 `Android/data/<包名>/files/Pictures/`（由 lite `createImageFileDir` 决定）；
   - 成功时 `emitCaptureResult(path)`，失败则**不发射**，调用方 5 秒超时后得到空结果；
6. 远程截屏 / 远程打卡 / 兜底截图都会通过 `MessageDispatcher.sendAttachmentMessage()` 发送。

### 7.6 消息发送

```
MessageDispatcher.sendMessage(title, content)
  ├─ channel == 0 → EmailManager.sendEmail()  → smtp.qq.com:465
  └─ channel == 1 → RetrofitServiceManager.sendMessage() → qyapi.weixin.qq.com
```

统一在正文追加：日期、当前电量、版本号。失败信息会在 UI 层通过回调 Toast 展示。

### 7.7 每日重置

当前有三条路径，互相兜底：

| 路径 | 触发 | 行为 |
|---|---|---|
| 协程 | `TaskScheduler.waitUntilNextReset()` 的 `delay` | 到点进入下一天循环 |
| 广播兜底 | `ForegroundRunningService` 的 `ACTION_TIME_TICK` | 每分钟检查，仅在 `重置时间 ~ 重置时间+1` 小时内触发 |
| 启动兜底 | `MainActivity.checkMissedReset()` | 每次打开 App 检查当天是否已重置 |

三者共享 `LAST_RESET_DATE_KEY`（`yyyy-MM-dd`）做幂等。**没有使用 `AlarmManager` 或 `WorkManager`**，进程被杀后只能等下一次启动或广播（深睡时 `TIME_TICK` 也不可靠）。

### 7.8 伪装息屏与手势

- `MaskViewController.showMaskView()`：隐藏系统栏、屏幕亮度设为 OFF、显示黑色蒙层、隐藏任务界面、启动 30 秒漂移时钟；
- `MainActivity.onKeyDown(KEYCODE_VOLUME_DOWN)`：切换蒙层；
- `GestureController`：下滑显示蒙层、上滑隐藏，阈值固定 `1000px`；
- `MainActivity.onNewIntent()`：每次通过 `singleTask` 重新进入时，若蒙层不可见则显示蒙层。

---

## 8. 数据与存储设计

### 8.1 Room

```sql
-- 任务表
CREATE TABLE daily_task_table (
    id   INTEGER PRIMARY KEY AUTOINCREMENT,
    time TEXT              -- HH:mm:ss
);

-- 通知记录表
CREATE TABLE notice_record_table (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    packageName   TEXT,
    noticeTitle   TEXT,
    noticeMessage TEXT,
    postTime      TEXT     -- yyyy-MM-dd HH:mm:ss
);
```

查询：

- 任务：`SELECT * FROM daily_task_table ORDER BY time ASC`；
- 当日通知：`postTime LIKE :date || '%'`（前缀匹配，无索引）。

### 8.2 SharedPreferences（`SaveKeyValues`）

SP 文件名为包名最后一段（`app`），未加密。

| Key | 类型 | 含义 | 默认值 |
|---|---|---|---|
| `RESET_TIME_KEY` | Int | 每日重置小时 | 0 |
| `STAY_OVERTIME_KEY` | Int | 打卡停留/超时秒数 | 30 |
| `TIME_RANGE_KEY` | Int | 随机时间范围（分钟） | 5 |
| `MSG_CHANNEL_KEY` | Int | 0 邮箱 / 1 企业微信 | -1 |
| `TARGET_APP_KEY` | Int | 0 钉钉 / 1 企微 / 2 飞书 / 3 M3 | 0 |
| `REMOTE_COMMAND_KEY` | String | 自定义打卡口令 | 打卡 |
| `MESSAGE_TITLE_KEY` | String | 通知标题 | 打卡结果通知 |
| `WX_WEB_HOOK_KEY` | String | 企微机器人 key | 空 |
| `CUSTOM_WORKDAYS_KEY` | String | 工作日，逗号分隔 | 1,2,3,4,5 |
| `GESTURE_DETECTOR_KEY` | Boolean | 手势开关 | true |
| `BACK_TO_HOME_KEY` | Boolean | 打卡后先回桌面 | false |
| `TASK_AUTO_RECYCLE_KEY` | Boolean | 每日自动循环 | true |
| `RANDOM_TIME_KEY` | Boolean | 随机时间 | true |
| `SKIP_HOLIDAY_KEY` | Boolean | 跳过节假日 | true |
| `POWER_SAVE_MODE_KEY` | Boolean | 省电模式（内存监控降频） | false |
| `REMOTE_CLOCK_IN_CAPTURE_KEY` | Boolean | 远程打卡返回截图 | false |
| `LAST_RESET_DATE_KEY` | String | 最近一次重置日期 | 空 |
| `RESULT_SOURCE_KEY` | Int | 0 通知 / 1 截屏 | -1 |

### 8.3 ConfigStore JSON

路径：`getExternalFilesDir(Documents)/DailyTaskConfig.json`

```json
{
  "emailConfig": { "outbox": "...", "authCode": "...", "inbox": "..." },
  "holidayConfig": { "year": 2026, "holidays": {...}, "workdays": {...} }
}
```

`ConfigStore` 用 `ReentrantReadWriteLock` 保护内存 Map，每次保存全量序列化落盘。

### 8.4 导入 / 导出格式

`ExportDataModel` 序列化为 JSON，可分享到 QQ/微信/TIM/支付宝或复制到剪贴板。字段覆盖：

- 调度：`resetTime`、`overtime`、`timeRange`；
- 渠道：`msgChannel`、`targetApp`、`wxKey`、`emailConfig`；
- 口令：`remoteCommand`、`msgTitle`；
- 工作日：`customWorkdays`；
- 开关：`detectGesture`、`backToHome`、`autoRecycle`、`randomTime`、`skipHoliday`、`savePower`；
- 任务：`tasks[]`。

导入时 `TaskDataManager` 会校验时间格式（`HH:mm:ss`）、去重、重置自增 id，并同步保存配置。

### 8.5 日志

`LogFileManager` 写入 `getExternalFilesDir(Documents)/app_runtime_log.txt`，单文件 5MB，轮转为 `app_runtime_log_<timestamp>.txt`，最多保留 5 份。

---

## 9. 权限与系统能力

| 权限 / 能力 | 用途 | 获取方式 |
|---|---|---|
| `POST_NOTIFICATIONS` | 前台服务通知、结果通知 | 系统弹窗 / 设置页 |
| `SYSTEM_ALERT_WINDOW` | 悬浮窗倒计时；后台拉起 Activity 的豁免条件 | 设置页跳转授权 |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` | 常驻前台服务 | 清单声明 |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | 截屏前台服务 | 清单声明 + 用户授权 |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | 监听通知栏 | 系统“通知使用权” |
| `QueryAllPackages`（≤30）/ `<queries>` | 查找目标 App | 清单声明 |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 邮件、Webhook、节假日下载 | 清单声明 |
| `usesCleartextTraffic=true` | 当前所有接口均为 HTTPS，实际不需要 | 清单声明 |

系统交互要点：

- **通知监听**：`NotificationListenerService` 由系统绑定；断开时主动 `requestRebind()`；
- **截屏**：Android 14+ 每次授权对应一次 `MediaProjection`，进程被杀后需重新授权；
- **后台启动 Activity**：`openApplication()` 使用 `FLAG_ACTIVITY_NEW_TASK`，依赖悬浮窗权限豁免后台启动限制；
- **前台服务类型**：`dataSync` 用于保活，`mediaProjection` 用于截屏。

---

## 10. 配置项说明

| 配置 | 位置 | 说明 |
|---|---|---|
| 目标应用 | 设置页 | 钉钉 / 企业微信 / 飞书 / 移动办公 M3 |
| 结果来源 | 设置页 | 仅钉钉可选“通知监听”；其他 App 只能“截屏服务” |
| 通知监听 | 设置页 | 监听打卡结果与远程指令；关闭后远程指令失效 |
| 截屏服务 | 设置页 | 授权 MediaProjection；断开后需重新授权 |
| 悬浮窗 | 设置页 | 核心服务，无法在应用内关闭；用于倒计时与自动回主页 |
| 消息渠道 | 消息配置页 | QQ 邮箱或企业微信 |
| 重置时间 | 任务配置页 | 每天几点刷新任务周期 |
| 超时时间 | 任务配置页 | 进入目标 App 后等待打卡成功的秒数 |
| 随机时间 | 任务配置页 | 在计划时间后 0~N 分钟 + 0~59 秒内随机（当天固定） |
| 工作日 | 任务配置页 | 一周中哪些天执行 |
| 跳过节假日 | 任务配置页 | 法定节假日/周末跳过；补班日强制执行 |
| 打卡口令 | 任务配置页 | 远程打卡指令正文，默认“打卡” |
| 后台返回方式 | 设置页 | 打卡后直接回本应用，或先回桌面再回本应用 |
| 手势检测 | 设置页 | 上/下滑切换伪装蒙层 |
| 省电模式 | 设置页 | 内存监控 1s → 60s |
| 远程打卡截图 | 设置页 | 远程打卡后是否回传截图 |

---

## 11. 远程指令协议

**格式**：通知正文中必须出现 `DT#`，其后第一个单词为指令。解析使用 `lastIndexOf("DT#")`，兼容折叠通知（如 `[4条]昵称: DT#执行任务`）。

| 指令 | 行为 | 是否反馈 |
|---|---|---|
| `执行任务` | 启动调度 | 否 |
| `终止任务` | 停止当天调度 | 否 |
| `开启循环` | 打开每日自动循环标志 | 是 |
| `关闭循环` | 关闭每日自动循环标志 | 是 |
| `息屏` | 显示伪装蒙层 | 否 |
| `亮屏` | 隐藏伪装蒙层 | 否 |
| `考勤记录` | 汇总当天通知中含“考勤打卡”的记录 | 是 |
| `打卡`（可配置） | 打开目标 App 并倒计时 | 视配置 |
| `状态查询` | 返回任务/悬浮窗/监听/截屏/渠道状态 | 是 |
| `截屏` | 打开目标 App，10 秒后截屏返回 | 是 |

支持的消息来源包名：微信、QQ、TIM、支付宝、QQ 邮箱。指令不做鉴权，任何人只要能给该账号发消息即可控制设备，建议只使用小号。

---

## 12. 构建、签名与发布

### 环境要求

- JDK 17（AGP 8.9 要求 Gradle 8.11.1）；
- Android SDK Platform 36、Build-Tools；
- NDK 21.4.7075529（`app/build.gradle` 指定）；
- 国内网络建议保留 `settings.gradle` 中的阿里云镜像。

### 常用命令

```bash
# Debug
./gradlew :app:assembleDebug

# Release（当前签名配置在 app/build.gradle 内）
./gradlew :app:assembleRelease

# 静态检查
./gradlew lint

# 清理
./gradlew clean
```

Release 产物名格式：`DT_<yyyyMMdd>_<versionName>.apk`。

> 仓库中提交了 `app/DailyTask.jks`，且 `build.gradle` 明文保存了 keystore 密码。公开发布前必须处理，见优化清单 P0-2。

---

## 13. 已知限制与排障

| 现象 | 可能原因 | 排查 |
|---|---|---|
| 到点不拉起 App | 前台服务被系统杀、处于深度休眠、`TaskScheduler.scope` 未初始化 | 看 `app_runtime_log.txt` 是否有“scope 未初始化”、检查电池优化白名单 |
| 打卡成功但不推进 | 通知监听未开启、通知文案不含“成功”、来源设置为截屏但未授权 | 设置页看两个开关、`状态查询` 指令 |
| 远程指令无响应 | 通知监听断开、消息被折叠但格式不匹配、MainActivity 不存在 | 看 logcat `MonitorService`、`DT#` 解析日志 |
| 截屏失败/黑屏 | MediaProjection 失效、系统限制后台帧率 | 重新授权截屏服务；看 `CaptureImageService` 日志 |
| 邮件发送失败 | 使用登录密码而非 SMTP 授权码、未开 SMTP 服务 | 看失败提示中的 535 / authentication failed |
| 企微消息失败 | key 填错、机器人被移除 | 消息配置页重新测试 |
| 节假日不更新 | CDN 不可达、缓存年份不匹配 | 设置页“更新节假日” |
| 手机重启后不自动执行 | 无 BOOT_COMPLETED 监听，需手动打开一次 App | 设计如此，见优化清单 |

---

## 14. 目标架构演进方向

现有架构能用，但耦合点集中在 `TaskScheduler`、`MainActivity` 和全局 Flow 上。推荐的目标分层：

```mermaid
flowchart TB
    subgraph Presentation["表现层"]
        VM[ViewModel + StateFlow]
        UI[Activity / Fragment]
    end
    subgraph Domain["领域层（纯 Kotlin，可单测）"]
        PLAN[SchedulePlanner<br/>时间计算 / 跳过规则]
        EXEC[TaskExecutor<br/>调度状态机]
        CMD[CommandRouter<br/>DT# 指令解析与分发]
        RESET[DailyResetCoordinator<br/>幂等重置]
        MSG[MessageSender 接口]
    end
    subgraph Data["数据层"]
        SET[SettingsRepository<br/>DataStore / 加密 SP]
        TASK[TaskRepository<br/>Room]
        NOTICE[NoticeRepository<br/>Room + 保留策略]
    end
    subgraph Platform["平台适配层"]
        NLS[NotificationListener]
        MP[MediaProjection]
        OVL[Overlay]
        SCHED[Scheduler<br/>WorkManager + AlarmManager]
        FGS[ForegroundService]
    end

    UI --> VM --> EXEC
    VM --> CMD
    EXEC --> PLAN
    EXEC --> TASK
    EXEC --> MSG
    CMD --> EXEC
    CMD --> MSG
    RESET --> EXEC
    MSG --> SET
    EXEC --> SET
    PLAN --> SET
    NLS --> CMD
    NLS --> EXEC
    EXEC --> FGS
    RESET --> SCHED
```

演进原则：

1. **调度状态机与 Android API 解耦**：`SchedulePlanner` 输入“当前时间 + 配置 + 任务列表”，输出排程，纯函数可单测；
2. **指令处理从 Activity 下移到 Service/Domain**：远程控制不依赖 UI 存活；
3. **单一配置源**：把 `SaveKeyValues` + `ConfigStore` + `ExportDataModel` 收敛为类型化 `SettingsRepository`；
4. **事件收敛**：全局 Flow 改为 ViewModel 暴露的 `StateFlow`，Service 与 Domain 之间用接口或明确的 EventBus；
5. **平台调度补强**：`WorkManager` 负责每日重置，`AlarmManager` 负责精确唤醒，前台服务只负责常驻与截屏；
6. **安全默认值**：密钥、备份、日志脱敏、混淆全部按发布标准配置。

具体落地项与优先级见 [OPTIMIZATION.md](OPTIMIZATION.md)。
