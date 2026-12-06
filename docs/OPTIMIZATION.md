# DailyTask 代码检查与优化建议

> 基于当前 `dev` 分支源码静态阅读（`dc6d20c`）整理。
> 等级：**P0 必须尽快修**（安全 / 正确性 / 平台兼容）→ **P1 架构与可维护性** → **P2 质量与体验**。
> 每条都给出文件与行号，方便直接定位。

---

## 总览

| 编号 | 等级 | 问题 | 位置 |
|---|---|---|---|
| P0-1 | 严重 | 冷启动时调度器初始化竞态，可能导致当天任务永远不自动开始 | `MainActivity.kt:205,284,651` + `ForegroundRunningService.kt:81` |
| P0-2 | 严重 | 签名 keystore 与明文密码已提交到公开仓库 | `app/DailyTask.jks` + `app/build.gradle:45` |
| P0-3 | 严重 | 邮箱授权码明文落盘、明文写日志、`allowBackup=true` | `EmailManager.kt:34`、`DailyTaskApplication.kt:37`、`AndroidManifest.xml:27` |
| P0-4 | 严重 | 内存占用 ≥90% 时每秒发一条报警消息（消息轰炸） | `FloatingWindowService.kt:131-148` |
| P0-5 | 严重 | 远程指令依赖 `MainActivity` 存活，Activity 不在时指令静默丢失 | `NotificationMonitorService.kt:37`、`MainActivity.kt:219` |
| P0-6 | 严重 | `dataSync` 前台服务在 Android 15+ 有 6 小时/24 小时限制，与 7×24 运行冲突 | `AndroidManifest.xml:51`、`app/build.gradle:20` |
| P0-7 | 高 | 通知记录表只增不删，长期运行无限膨胀 | `NotificationMonitorService.kt:108`、`NotificationBeanDao.java` |
| P0-8 | 高 | Release 未混淆、无收缩规则、`usesCleartextTraffic=true` | `app/build.gradle:54`、`AndroidManifest.xml:32` |
| P1-1 | 高 | `TaskScheduler` 上帝对象；调度完全依赖进程存活，无 `AlarmManager` / `WorkManager` | `TaskScheduler.kt` |
| P1-2 | 高 | `MainActivity`(679) / `SettingsActivity`(537) 过大，UI 与业务强耦合 | `ui/` |
| P1-3 | 高 | 全局 SharedFlow 分散、无重放，状态与事件语义不清晰 | 全工程 |
| P1-4 | 高 | 每日重置有三套逻辑，重复且互相依赖隐式约定 | `TaskScheduler.kt:279`、`ForegroundRunningService.kt:228`、`MainActivity.kt:651` |
| P1-5 | 高 | 配置存储三层重复（SP / ConfigStore / ExportDataModel），易漂移 | `Constant.kt`、`ConfigStore.kt`、`ExportDataModel.java` |
| P1-6 | 中 | app 与 lite 的 OkHttp/Retrofit/Gson 版本分裂，构建配置冗余 | `app/build.gradle:111`、`lite/build.gradle:42`、`settings.gradle:11` |
| P1-7 | 中 | lite 含大量未使用能力（Netty 等），增大包体与攻击面 | `lite/` |
| P1-8 | 中 | 无任何单元测试 / 集成测试 / CI | 全工程 |
| P1-9 | 中 | 截屏请求用共享 Flow 分发，并发调用会串结果 | `CaptureImageService.kt:62-94` |
| P1-10 | 中 | Room 用字符串前缀查询时间，无索引；实体/DAO 仍是 Java | `NotificationBeanDao.java`、`sqlite/` |
| P2-1 | 低 | `notifyDataSetChanged` 刷新列表 | `DailyTaskAdapter.kt:90` |
| P2-2 | 低 | 通知正文解析未覆盖 `MessagingStyle`；指令分隔符只处理空格/换行 | `NotificationMonitorService.kt:74,142` |
| P2-3 | 低 | 黑屏检测逐像素采样，可降采样 | `CaptureImageService.kt:416` |
| P2-4 | 低 | 手势阈值使用固定像素 1000 | `GestureController.kt:23` |
| P2-5 | 低 | 中文字符串硬编码在 Kotlin 中，未入 `strings.xml` | 全工程 |
| P2-6 | 低 | `DailyTaskApplication.get()!!`、`KotlinBaseActivity` 捕获后重抛 | `DailyTaskApplication.kt:24`、`KotlinBaseActivity.kt:25` |
| P2-7 | 低 | 调试字段 `debugWaitSeconds` 进入生产代码 | `TaskScheduler.kt:273` |
| P2-8 | 低 | `MaskViewController.hideMaskView()` 先 `GONE` 再动画，收起动画不可见 | `MaskViewController.kt:73-82` |
| P2-9 | 低 | `ConfigStore` 全量覆盖写，非原子；读写都在调用线程 | `ConfigStore.kt:110` |
| P2-10 | 低 | `onNewIntent` 每次回到前台都显示蒙层，需确认是否符合预期 | `MainActivity.kt:327` |
| P2-11 | 低 | 硬编码只用 QQ SMTP，渠道扩展性差 | `EmailManager.kt:44` |
| P2-12 | 低 | 版本号/README 日期与最新提交不一致 | `README.md:77` |

---

## P0：安全与正确性

### P0-1 冷启动调度竞态：当天任务可能永远不自动开始

**现象（代码推演）**：

1. `MainActivity.initOnCreate()` 先异步调用 `startForegroundService()`（`MainActivity.kt:205`）；
2. 紧接着同步执行 `checkMissedReset()`（`MainActivity.kt:284` → `651-667`）；
3. 该方法在“今天尚未重置”时先写入 `LAST_RESET_DATE_KEY = today`（`MainActivity.kt:662`），再调用 `TaskScheduler.startTask()`（`MainActivity.kt:665`）；
4. 但 `TaskScheduler` 的协程作用域只在 `ForegroundRunningService.onCreate()` 里注入（`ForegroundRunningService.kt:81` → `TaskScheduler.attach`），而 Service 的 `onCreate` 是主线程消息队列中的后续任务；
5. `startTask()` 发现 `scope == null`，打日志后直接 `return`（`TaskScheduler.kt:86-90`），`isRunning` 仍为 `false`；
6. `LAST_RESET_DATE_KEY` 已经是今天，之后 `ForegroundRunningService.checkAndTriggerReset()`（`ForegroundRunningService.kt:241`）和 Activity 的兜底都会认为“今天已重置”，**当天不会再自动启动**。

**触发条件**：进程冷启动（重启手机、系统杀进程后首次打开）且当前时间不在 `resetHour ~ resetHour+1` 窗口内。

**建议修复**（任选其一，推荐 1+2）：

1. 把 `TaskScheduler.attach()` 改为可重复注入，并在 `startTask()` 中若 `scope == null` 则使用 `CoroutineScope(SupervisorJob() + Dispatchers.Default)` 自建作用域；
2. 将“自动启动”逻辑从 Activity 移到 `ForegroundRunningService.onCreate()`，在 `attach()` 之后执行；Activity 只负责展示；
3. `checkMissedReset()` 只有在 `startTask()` 真正成功后才写 `LAST_RESET_DATE_KEY`，失败则允许下次重试；
4. 增加可观测日志：`startTask` 成功/失败原因写入运行日志并更新通知栏。

> 建议在真机复现验证：清空 App 数据 → 隔天冷启动 → 观察任务是否自动开始。

---

### P0-2 签名密钥与密码提交到公开仓库

**位置**：

- `app/DailyTask.jks` 已被 git 跟踪；
- `app/build.gradle:45-52`：

```groovy
signingConfigs {
    release {
        storeFile file('DailyTask.jks')
        storePassword '123456789'
        keyAlias 'key0'
        keyPassword '123456789'
    }
}
```

**风险**：任何拿到源码的人都能用该密钥签名同包名 APK，存在冒充分发、覆盖安装、供应链风险。密码过于简单且公开。

**建议**：

1. 立即更换签名密钥（旧 key 视为已泄露），并评估是否需要从 git 历史中清除（`git filter-repo` / GitHub 密钥扫描）；
2. 密钥文件放到仓库外（如 `~/.android/keystores/`），通过 `local.properties` 或环境变量注入：

```groovy
def keystoreProps = new Properties()
file("${rootDir}/local.properties").withInputStream { keystoreProps.load(it) }
...
storeFile file(keystoreProps['RELEASE_STORE_FILE'])
storePassword keystoreProps['RELEASE_STORE_PASSWORD']
keyAlias keystoreProps['RELEASE_KEY_ALIAS']
keyPassword keystoreProps['RELEASE_KEY_PASSWORD']
```

3. `.gitignore` 增加 `*.jks`、`*.keystore`；
4. 若仍需开源可复现构建，可提供**示例**签名配置，而非真实密钥。

---

### P0-3 敏感信息：授权码落盘 / 写日志 / 允许备份

| 位置 | 问题 |
|---|---|
| `EmailManager.kt:34` | `Log.d(kTag, "邮箱配置: $obj")` 会把 SMTP 授权码输出到 logcat |
| `DailyTaskApplication.kt:37-46` | 邮箱配置写入外部存储 `Android/data/.../Documents/DailyTaskConfig.json`，明文 |
| `SaveKeyValues` | 所有配置在普通 SharedPreferences，明文 |
| `AndroidManifest.xml:27` | `android:allowBackup="true"`，未配置 `dataExtractionRules`，SP/ConfigStore 可能被云备份或 adb 备份导出 |
| `TaskConfigActivity.kt:210-216` | 导出配置时把 `authCode` 一并序列化，可被分享到聊天软件 |

**建议**：

1. 删除授权码日志，统一改为脱敏（如 `outbox: ab***@qq.com`）；
2. 使用 `EncryptedSharedPreferences`（AndroidX Security）或 Keystore 封装敏感字段；
3. 配置文件迁移到内部存储 `filesDir`，并原子写入；
4. `allowBackup=false`，或提供 `dataExtractionRules` 排除 `authCode`；
5. 导出配置时默认不包含授权码，或提示用户风险后再导出；
6. 截图/日志文件避免进入共享目录。

---

### P0-4 内存预警消息轰炸

`FloatingWindowService.updateMemoryInfo()`（`131-148`）在内存 ≥90% 时每次都调用 `MessageDispatcher.sendMessage`，而监控间隔默认 **1 秒**（`113-129`）：

```kotlin
if (usagePercent >= 90) {
    MessageDispatcher.sendMessage("内存使用预警", "当前内存使用已超过90%...")
}
```

设备一旦长时间高内存，会持续发邮件/企微消息，可能触发邮箱频率限制甚至封禁。

**建议**：

1. 加时间窗限流（参考电量提醒的 5 分钟，`ForegroundRunningService.kt:212`）；
2. 只在“从 <90% 跨越到 ≥90%”时提醒一次，回落后复位；
3. 预警消息走低优先级渠道或仅更新通知，不发送外部消息。

---

### P0-5 远程指令依赖 Activity 存活

`NotificationMonitorService` 只负责把指令转成 `MonitorEvent` 发到全局 `SharedFlow`（`NotificationMonitorService.kt:37-45`），而唯一消费者是 `MainActivity`（`MainActivity.kt:219-221`）。`SharedFlow(replay=0)` 在无订阅者时事件会被丢弃。

因此以下场景远程控制会失效：

- 用户按返回键退出 Activity（进程仍在、前台服务仍在）；
- 系统回收 Activity 但保留 Service；
- 冷启动后 Activity 尚未恢复。

**建议**：

1. 把指令处理下沉到 Service / Domain 层（`CommandRouter`），直接操作 `TaskScheduler`、`MaskViewController`（改为不依赖 Activity 的 Overlay 实现）、`CaptureImageService`；
2. `MainActivity` 只订阅“需要更新 UI 的状态”，不再承担命令执行；
3. 若必须依赖 UI（如蒙层、截屏倒计时），用 `PendingIntent` / 前台通知动作或 `startActivity` 明确拉起，并保证幂等；
4. 使用 `replay=1` 或 `Channel` + `MutableStateFlow` 保留最后一状态，降低丢事件概率。

---

### P0-6 Android 15+ 对 `dataSync` 前台服务的时长限制

`ForegroundRunningService` 在清单中声明为：

```xml
<service
    android:name=".service.ForegroundRunningService"
    android:foregroundServiceType="dataSync" />
```

从 Android 15（API 35）开始，`targetSdk >= 35` 的应用，`dataSync` 前台服务在 24 小时内累计运行超过约 6 小时会被系统停止并回调 `onTimeout()`。本项目 `targetSdk = 36`，且设计目标是 7×24 常驻，存在**被系统定时终止**的风险。

**建议**：

1. 评估改用 `specialUse` 类型：

```xml
<service
    android:name=".service.ForegroundRunningService"
    android:foregroundServiceType="specialUse">
    <property
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="unattended scheduled task execution" />
</service>
```

（侧载分发无需 Play 审核；上架 Play 需说明用途。）

2. 处理 `Service.onTimeout()`（API 35+）：降级、重启或切换类型；
3. 若开启截屏服务，截屏服务本身是 `mediaProjection` 类型，不受该限制；可考虑让截屏服务承担长期驻留，`dataSync` 仅做短期任务；
4. 用 `AlarmManager` / `WorkManager` 做兜底重启（见 P1-1）。

---

### P0-7 通知记录无限增长

`saveTargetNotice()`（`NotificationMonitorService.kt:108-125`）把目标 App 与微信/QQ/TIM/支付宝/QQ 邮箱的**每一条通知**写入 Room，没有任何清理策略。长期无人值守设备上：

- `notice_record_table` 会持续膨胀；
- `loadCurrentDayNotice()` 使用 `postTime LIKE :date || '%'` 全表扫描。

**建议**：

1. 增加保留策略：每次插入后删除 N 天前记录（如 7 天），或每天重置时清理；
2. `postTime` 改为 `Long` 时间戳，建索引；查询用 `BETWEEN`；
3. 只保存目标 App / 关键来源，减少无关噪声；
4. 考虑用 `Room` 的 `@Query("DELETE FROM notice_record_table WHERE postTime < :threshold")` 定时执行。

---

### P0-8 Release 构建安全基线

| 问题 | 位置 | 建议 |
|---|---|---|
| `minifyEnabled false` | `app/build.gradle:56` | Release 开启 R8 + `shrinkResources`，并补齐 keep 规则 |
| `proguard-rules.pro` 全是注释 | `app/proguard-rules.pro` | 为 Room、JavaMail、Gson 反射模型、JNI 类添加 keep |
| `usesCleartextTraffic="true"` | `AndroidManifest.xml:32` | 全部接口均为 HTTPS，删除该项 |
| `android:allowBackup="true"` | `AndroidManifest.xml:27` | 见 P0-3 |
| NDK 21.4 较旧 | `app/build.gradle:23` | 评估升级 NDK / CMake，或确认 16KB page size 兼容（Android 15+） |

> 补充：Android 15 起 16KB page size 设备逐步出现，带原生库的 APK 需要检查 `.so` 对齐；当前只有一个返回字符串的 JNI，风险低，但升级目标 SDK 时建议一并验证。

---

## P1：架构与可维护性

### P1-1 `TaskScheduler` 职责过重，调度依赖进程存活

`TaskScheduler.kt` 同时承担：

- 每日循环与重置等待；
- 节假日/工作日过滤；
- 排程计算（含随机时间、排序、过期过滤）；
- 打开 App、竞态等待、超时处理；
- 通知栏文案、消息发送、UI 提示事件；
- 调试用 `debugWaitSeconds`。

且完全依赖 `ForegroundRunningService` 注入的协程作用域，进程被杀后没有 `AlarmManager` / `WorkManager` 兜底。`MainActivity.kt:651` 的注释提到 “Alarm 未触发”，但工程中**没有任何 Alarm 代码**。

**拆分建议**：

| 新组件 | 职责 | 可测试性 |
|---|---|---|
| `SchedulePlanner` | 输入任务列表 + 配置 + 日期，输出排程；纯 Kotlin | 单元测试 |
| `TaskExecutor` | 状态机：Idle → Waiting → Opening → AwaitingResult → Done | 注入 Clock/Dispatcher |
| `TaskNotifier` | 通知栏、悬浮窗、消息文案 | 接口化 |
| `DailyResetCoordinator` | 幂等重置（含 Alarm/WorkManager 兜底） | 单元测试 |

同时：

- 用 `WorkManager` 周期任务 + `AlarmManager.setExactAndAllowWhileIdle` 保证重置；
- 监听 `BOOT_COMPLETED` 恢复调度；
- 把 `debugWaitSeconds` 用 `BuildConfig.DEBUG` 包裹或移到测试代码。

---

### P1-2 Activity 过大、UI 与业务耦合

- `MainActivity.kt` 679 行：列表 CRUD、按钮状态、事件订阅、远程指令处理、截屏、倒计时、权限、手势、音量键全部混在一起；
- `SettingsActivity.kt` 537 行：权限状态同步、服务开关、单选互斥、配置读写全在 `onResume` / 点击回调中。

**建议**：

1. 引入 ViewModel + `StateFlow`，Activity 只做渲染与事件转发；
2. 按功能拆分：`TaskListViewModel`、`TaskEditorSheet`、`ServiceStatusViewModel`、`SettingsViewModel`；
3. 把“权限/服务状态检测”收敛到 `ServiceStatusRepository`，避免 `onResume` 里大段状态同步；
4. 用 `repeatOnLifecycle(STARTED)` 替代裸 `lifecycleScope.launch { collect }`，避免后台收集浪费。

---

### P1-3 全局 SharedFlow 分散、事件不可靠

工程中有 10+ 组全局 Flow（见设计文档第 6 节），问题：

- 无统一命名与生命周期归属；
- `replay=0` + `tryEmit`，无订阅者时事件丢失；
- `extraBufferCapacity` 大小随意，语义不清晰；
- 状态（`isRunning`）与事件（`tipsEvent`）混用 Flow 类型；
- 调试时难以追踪“谁发的、谁收了”。

**建议**：

1. 状态用 `StateFlow`（可随时读取），一次性事件用 `Channel` / `SharedFlow(replay=1)`；
2. 按领域归并：`TaskRuntimeState`、`ServiceStatus`、`CommandEvent`、`CaptureEvent`；
3. 对外暴露只读接口，写入口集中到对应 Repository/Manager；
4. 重要事件加日志（发送方 + 接收方）。

---

### P1-4 每日重置三套逻辑重复

| 位置 | 行为 | 缺陷 |
|---|---|---|
| `TaskScheduler.waitUntilNextReset()` | `delay` 到点 | 进程被杀即失效 |
| `ForegroundRunningService.checkAndTriggerReset()` | 每分钟 `TIME_TICK` 检查 | 深睡时广播不派发；仅在重置后 1 小时窗口 |
| `MainActivity.checkMissedReset()` | 打开 App 时检查 | 与 P0-1 竞态 |

三处都读写 `LAST_RESET_DATE_KEY`，但没有统一的幂等协调器。

**建议**：抽出 `DailyResetCoordinator`，内部维护“最后重置日期 + 当前状态”，对外暴露 `ensureReset()`；由 Alarm / WorkManager / 前台服务 / Activity 共同调用，重复调用安全。

---

### P1-5 配置存储三层重复

- `Constant.kt`：key 常量；
- `SaveKeyValues`：SP 读写；
- `ConfigStore`：JSON 文件读写；
- `ExportDataModel`：导入导出字段手工对应；
- `TaskDataManager.saveConfiguration()`：再手工赋值一遍。

新增一个配置项需要改 4~5 个地方，且默认值分散（`Constant.DEFAULT_*`、各调用点的字面量、`TaskDataManager` 的兜底各不相同，例如 `TIME_RANGE_KEY` 的导入下限是 `DEFAULT_TIME_RANGE` 而不是 0）。

**建议**：

1. 用 Kotlin `data class AppSettings` 作为唯一模型；
2. 用 DataStore / 单一 JSON 文件持久化，字段默认值集中定义；
3. 导入导出直接序列化同一模型，删除 `ExportDataModel` 手工映射；
4. 邮箱等敏感字段单独加密存储。

---

### P1-6 依赖版本分裂与构建配置冗余

| 模块 | OkHttp | Retrofit | Gson |
|---|---|---|---|
| app | 5.4.0 | 3.0.0 | 2.14.0 |
| lite | 4.12.0 | 2.11.0 | 2.11.0 |

Gradle 最终会解析到高版本，但 lite 是按旧版本编译的，存在二进制兼容与行为差异风险（尤其 OkHttp 5 的 API 变更）。此外：

- `settings.gradle:11-13` 注册了 `foojay-resolver`，但模块已不使用 Java Toolchain；
- Room 使用 `annotationProcessor`，而 Kotlin 代码为主，后续迁移实体到 Kotlin 时必须改 KSP；
- 根 `build.gradle` 同时声明 application / library 两个 AGP 插件版本，`library` 在模块里未显式使用（由 AGP 自带），可精简。

**建议**：

1. 引入 `gradle/libs.versions.toml`，两个模块共用同一组版本；
2. Room 改用 KSP（`com.google.devtools.ksp`），删除 `annotationProcessor`；
3. 删除 foojay 插件或真正启用 Toolchain（二选一）；
4. 统一 `compileSdk` / `minSdk` / `targetSdk` 到根配置。

---

### P1-7 lite 模块冗余

app 实际只用到 lite 的一小部分（见设计文档 5.5）。未使用但仍在编译/打包的内容包括：

- `io.netty:netty-all:4.1.23.Final`（2018 年版本，体积大）；
- TCP/UDP/WebSocket 客户端；
- `HttpRequestKit`、`FileDownloadManager`；
- 多选/单选/图片适配器；
- `KeyBoardView`、`SteeringWheelView`、`EasyPopupWindow`、`EmptyView` 等控件；
- lite 清单声明了 `CHANGE_WIFI_STATE` 等 app 未必需要的权限（会合并进最终 APK）。

**建议**：

1. 明确 lite 定位：要么作为独立通用库维护并补齐测试，要么拆出 app 真正需要的 `core-ui`；
2. 删除未使用依赖与权限，至少把 Netty 移出主链路；
3. 为 lite 增加 consumer ProGuard 规则（目前 `consumer-rules.pro` 为空）。

---

### P1-8 无测试、无 CI

- 工程没有 `src/test` / `src/androidTest`；
- 没有 `.github/workflows`；
- `app/build.gradle:12-15` 直接关闭了依赖版本相关 lint。

**建议**：

1. 先补纯逻辑单测：`resolveExecutionTime()`（随机种子、跨天边界）、`DT#` 解析、`CustomWorkdayManager`、`TaskDataManager` 导入校验、`calculateSecondsUntilReset`；
2. 用 Robolectric 覆盖通知解析与设置页状态机；
3. GitHub Actions：`./gradlew lint testDebugUnitTest assembleDebug`，缓存 Gradle；
4. 为 Release 增加签名/构建校验。

---

### P1-9 截屏请求并发串结果

`CaptureImageService` 用两个全局流分发截屏：

```kotlin
private val _captureResults = MutableSharedFlow<String>(extraBufferCapacity = 1)
...
fun requestCaptureScreen(): CompletableDeferred<String?> {
    _captureScreenRequest.tryEmit(Unit)
    val deferred = CompletableDeferred<String?>()
    captureScope.launch {
        val result = withTimeoutOrNull(5000L) { captureResults.first() }
        deferred.complete(result ?: "")
    }
    return deferred
}
```

两个并发调用（例如“任务超时兜底截图”与“远程截屏”）会同时订阅 `captureResults`，一次成功截图会同时完成两个 Deferred，导致重复发送/错配。`_captureScreenRequest` 缓冲为 1，连续请求也可能被丢弃。

**建议**：

1. 用 `Channel` 或按请求 id 匹配结果；
2. 服务内部串行化截屏（Mutex / 单消费者队列）；
3. 失败路径也发射明确结果（`Result` 封装路径或错误），避免调用方只能等 5 秒超时。

---

### P1-10 Room 设计与查询

- `NotificationBeanDao.loadCurrentDayNotice` 用 `LIKE :date || '%'`，无法用索引，数据量大时全表扫描；
- `postTime` 是字符串，排序/时区/跨天都依赖格式约定；
- 实体与 DAO 是 Java，`annotationProcessor` 生成；后续 Kotlin 化需 KSP；
- 数据库 version = 1，无迁移策略，后续加字段会直接崩溃（`fallbackToDestructiveMigration` 也未配置）。

**建议**：

1. `postTime` 存 `Long` epoch，建索引；查询用范围；
2. 增加 `@Query` 清理旧数据；
3. 制定 schema 迁移策略并导出 schema；
4. 实体迁移到 Kotlin data class + KSP。

---

## P2：质量、性能与体验

### P2-1 列表刷新用 `notifyDataSetChanged`

`DailyTaskAdapter.refresh()`（`90-94`）全量刷新，任务多时闪动、丢失动画。建议 `ListAdapter` + `DiffUtil`。

### P2-2 通知正文解析覆盖不足

`NotificationMonitorService.kt:74-83` 依次读取 `EXTRA_TEXT` / `EXTRA_BIG_TEXT` / `EXTRA_TEXT_LINES` / `EXTRA_SUMMARY_TEXT`，但：

- 聊天类应用常用 `MessagingStyle`（`EXTRA_MESSAGES`），部分系统上 `EXTRA_TEXT` 为空；
- `getString()` 对带 Span 的 `CharSequence` 可能取不到值，建议 `getCharSequence()`；
- 指令分割 `split("[\n ]")` 未处理 `\r`、连续空白、制表符，建议 `Regex("\\s+")`。

### P2-3 黑屏检测可降采样

`isBitmapMostlyBlack()` 每 10 像素采样一次，1080×2400 约 2.6 万次 `getPixel`。可先缩放到 1/8 再判断，或只采样中心区域。当前可接受，但截屏频率高时可优化。

### P2-4 手势阈值固定像素

`GestureController.kt:23` 的 `minFlingDistance = 1000f` 在不同密度屏幕上体验不一致。建议按 `dp` 或屏幕高度比例计算。

### P2-5 硬编码中文

Kotlin 中大量用户可见文案（Toast、Dialog、通知）直接写死，未进 `strings.xml`。影响国际化、文案复用与测试。建议逐步下沉资源。

### P2-6 单例与应用基类健壮性

- `DailyTaskApplication.get()` 使用 `instance!!`，在 `onCreate` 之前调用会 NPE；建议 `lateinit` + 明确初始化检查；
- `KotlinBaseActivity.onCreate()` 捕获异常后 `finish()` 再 `throw`，既退出又崩溃，行为矛盾；建议只记录并按需降级。

### P2-7 调试字段进入生产

`TaskScheduler.debugWaitSeconds` 是 `public var`，注释写“生产环境保持 null”。建议 `@VisibleForTesting` 或 `internal`，并用 `BuildConfig.DEBUG` 限制。

### P2-8 蒙层收起动画不可见

`MaskViewController.hideMaskView()` 先 `startAnimation`，随即 `binding.maskView.visibility = GONE`（`73-82`），动画来不及播放。建议用 `Animator` + `doOnEnd { GONE }` 或 `ViewPropertyAnimator`。

### P2-9 配置写入非原子

`ConfigStore.writeToFileSafe()` 直接 `File.writeText`，写入过程中进程被杀会留下半截 JSON（读取失败会回退为空配置）。建议临时文件 + `renameTo` 原子替换，并放到 IO 线程。

### P2-10 回到前台即显示蒙层

`MainActivity.onNewIntent()`（`327-329`）只要蒙层不可见就显示。打卡成功/远程截图后 `backToMainActivity()` 会重新进入 Activity，从而黑屏。若这是“打卡后伪装息屏”的产品设计，建议在文档中明确；否则应改为仅由指令/按键触发。

### P2-11 邮箱仅支持 QQ

`EmailManager.createSmtpProperties()` 固定 `smtp.qq.com:465`，UI 也按 QQ 邮箱裁剪显示。若后续支持其他邮箱，建议把 host/port/加密方式做成配置。

### P2-12 版本文档一致性

`README.md` 标注最新版本 `2.4.2.2 — 2026年8月13日`，但最近提交已包含功能变更且 `versionName` 未变。建议每次发布同步 `versionCode` / `versionName` / README / CHANGELOG。

---

## 建议落地顺序

| 阶段 | 内容 | 目标 |
|---|---|---|
| 第 1 周 | P0-2、P0-3、P0-4、P0-7、P0-8 | 先止血：密钥、隐私、消息轰炸、数据膨胀、发布配置 |
| 第 2 周 | P0-1、P0-5、P0-6 | 保证核心链路可靠：调度启动、远程指令、前台服务存活 |
| 第 3~4 周 | P1-1 ~ P1-5 | 拆分调度与配置，收敛事件与重置逻辑 |
| 第 5 周 | P1-6 ~ P1-8 | 构建统一、lite 瘦身、补测试与 CI |
| 持续 | P1-9、P1-10、P2-* | 细节质量与体验优化 |

---

## 附：快速收益清单（改动小、收益大）

1. 删除 `EmailManager.kt:34` 的配置日志；
2. `FloatingWindowService` 内存预警加 5 分钟限流；
3. `checkMissedReset()` 改为 `startTask()` 成功后再写 `LAST_RESET_DATE_KEY`；
4. 通知记录表增加 7 天清理；
5. `.gitignore` 加 `*.jks`，移除仓库内 keystore；
6. `usesCleartextTraffic` 删除；
7. `MaskViewController.hideMaskView()` 改为动画结束后再 `GONE`；
8. `DayTask` 列表改 `DiffUtil`；
9. 给 `NotificationMonitorService` 解析加 `EXTRA_MESSAGES` 兜底；
10. 补 3 个纯逻辑单测（随机时间、指令解析、工作日）。
