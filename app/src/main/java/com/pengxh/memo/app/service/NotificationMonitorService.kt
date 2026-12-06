package com.pengxh.memo.app.service

import android.app.Notification
import android.content.ComponentName
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.pengxh.memo.app.extensions.openApplication
import com.pengxh.memo.app.sqlite.DatabaseWrapper
import com.pengxh.memo.app.sqlite.bean.NotificationBean
import com.pengxh.memo.app.utils.Constant
import com.pengxh.memo.app.utils.MessageDispatcher
import com.pengxh.memo.app.utils.MonitorEvent
import com.pengxh.memo.app.utils.ProjectionSession
import com.pengxh.memo.app.utils.TaskScheduler
import com.pengxh.kt.lite.extensions.show
import com.pengxh.kt.lite.extensions.timestampToCompleteDate
import com.pengxh.kt.lite.utils.SaveKeyValues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @description: 状态栏监听服务
 * @author: Pengxh
 * @email: 290677893@qq.com
 * @date: 2019/12/25 23:17
 */
class NotificationMonitorService : NotificationListenerService() {
    companion object {
        private val _events = MutableSharedFlow<MonitorEvent>(extraBufferCapacity = 2)
        val events = _events.asSharedFlow()

        /**
         * 发送事件
         */
        fun emitMonitorEvent(event: MonitorEvent) {
            _events.tryEmit(event)
        }

        private val _listenerState = MutableSharedFlow<Boolean>(replay = 1, extraBufferCapacity = 1)
        val listenerState = _listenerState.asSharedFlow()

        /**
         * 发送监听状态
         */
        fun emitListenerState(connected: Boolean) {
            _listenerState.tryEmit(connected)
        }
    }

    private val kTag = "MonitorService"
    private val auxiliaryApp = arrayOf(Constant.WECHAT, Constant.QQ, Constant.TIM, Constant.ZFB, Constant.QQ_MAIL)
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var listenerConnected = false

    /**
     * 有可用的并且和通知管理器连接成功时回调
     */
    override fun onListenerConnected() {
        listenerConnected = true
        emitListenerState(true)
    }

    /**
     * 当有新通知到来时会回调
     */
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val pkg = sbn.packageName
        val title = extras.getString(Notification.EXTRA_TITLE) ?: ""
        val notice = extras.getString(Notification.EXTRA_TEXT)
            ?: extras.getString(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.joinToString("\n")
            ?: extras.getString(Notification.EXTRA_SUMMARY_TEXT)

        if (notice.isNullOrBlank()) {
            return
        }
        val targetApp = Constant.getTargetApp()

        // 保存指定包名的通知，其他的一律不保存
        saveTargetNotice(pkg, targetApp, title, notice)

        // 截屏模式选中 + 钉钉手动打卡 → 通知被第 99 行拦截，仅测试场景会出现
        // 目标应用打卡通知，如果设置通知监听，那么结果来源只能选通知监听。
        if (SaveKeyValues.loadInt(Constant.RESULT_SOURCE_KEY, Constant.DEFAULT_INDEX) == 0) {
            if (pkg == targetApp && notice.contains("成功")) {
                emitMonitorEvent(MonitorEvent.ClockInSuccess)
                "即将发送通知邮件，请注意查收".show(this)
                val messageTitle =
                    SaveKeyValues.loadString(Constant.MESSAGE_TITLE_KEY, "打卡结果通知")
                MessageDispatcher.sendMessage(title.ifBlank { messageTitle }, notice)
            }
        }

        // 其他消息指令：只处理新鲜通知，避免旧通知被重新投递后重复触发
        if (isFreshNotification(sbn)) {
            handleRemoteCommand(pkg, notice)
        } else {
            Log.d(kTag, "onNotificationPosted: 通知已过期，忽略旧指令")
        }
    }

    private fun saveTargetNotice(pkg: String, targetApp: String, title: String, notice: String) {
        if (pkg != targetApp && pkg !in auxiliaryApp) return

        NotificationBean().apply {
            packageName = pkg
            noticeTitle = title
            noticeMessage = notice
            postTime = System.currentTimeMillis().timestampToCompleteDate()
        }.also {
            serviceScope.launch {
                try {
                    DatabaseWrapper.insertNotice(it)
                } catch (e: Exception) {
                    Log.e(kTag, "Insert notice failed", e)
                }
            }
        }
    }

    /**
     * 判断通知是否新鲜。部分应用（如 QQ 邮箱）会把通知栏里的旧邮件通知重新发布一遍，
     * 如果不做时间过滤，旧指令会再次触发。取 when 与 postTime 中较早者作为通知发布时间。
     */
    private fun isFreshNotification(sbn: StatusBarNotification): Boolean {
        val whenTime = sbn.notification.`when`
        val postTime = sbn.postTime
        val timestamp = when {
            whenTime > 0 && postTime > 0 -> minOf(whenTime, postTime)
            whenTime > 0 -> whenTime
            else -> postTime
        }
        val age = System.currentTimeMillis() - timestamp
        if (age > Constant.COMMAND_FRESH_WINDOW_MS) {
            Log.d(kTag, "isFreshNotification: 通知已过期 ${age / 1000}s，忽略")
            return false
        }
        return true
    }

    /**
     * 处理远程指令
     */
    private fun handleRemoteCommand(pkg: String, notice: String) {
        if (pkg !in auxiliaryApp) return

        Log.d(kTag, "handleRemoteCommand: notice = $notice")
        val prefixIndex = notice.lastIndexOf(Constant.COMMAND_PREFIX)
        if (prefixIndex < 0) {
            Log.d(kTag, "handleRemoteCommand: 未检测到 DT# 指令前缀")
            return
        }

        // 截取 DT# 之后的纯指令内容（去除 DT# 前缀及前后空格，并截取第一个单词作为指令）
        val rawCommand = notice.substring(prefixIndex + Constant.COMMAND_PREFIX.length).trim()
        val command = rawCommand.split("[\n ]".toRegex()).firstOrNull() ?: rawCommand
        Log.d(kTag, "handleRemoteCommand: parsed command = $command")

        val customClockInKey = SaveKeyValues.loadString(Constant.REMOTE_COMMAND_KEY, "打卡")

        when {
            command == "执行任务" -> emitMonitorEvent(MonitorEvent.StartTaskCommand)

            command == "终止任务" -> emitMonitorEvent(MonitorEvent.StopTaskCommand)

            command == "开启循环" -> {
                SaveKeyValues.saveBoolean(Constant.TASK_AUTO_RECYCLE_KEY, true)
                MessageDispatcher.sendMessage("循环任务状态通知", "循环任务状态已更新为：开启")
            }

            command == "关闭循环" -> {
                SaveKeyValues.saveBoolean(Constant.TASK_AUTO_RECYCLE_KEY, false)
                MessageDispatcher.sendMessage("循环任务状态通知", "循环任务状态已更新为：关闭")
            }

            command == "息屏" -> emitMonitorEvent(MonitorEvent.ShowMaskCommand)

            command == "亮屏" -> emitMonitorEvent(MonitorEvent.HideMaskCommand)

            command == "考勤记录" -> {
                serviceScope.launch {
                    val notices = try {
                        DatabaseWrapper.loadCurrentDayNotice()
                    } catch (e: Exception) {
                        Log.e(kTag, "Load notices failed", e)
                        emptyList()
                    }

                    val record = buildString {
                        var index = 1
                        notices.filter {
                            it.noticeMessage.contains("考勤打卡")
                        }.forEach {
                            append("【第${index}次】${it.noticeMessage}，时间：${it.postTime}\r\n")
                            index++
                        }
                    }

                    withContext(Dispatchers.Main) {
                        MessageDispatcher.sendMessage("当天考勤记录通知", record)
                    }
                }
            }

            command == "状态查询" -> {
                val type = SaveKeyValues.loadInt(Constant.MSG_CHANNEL_KEY, Constant.DEFAULT_INDEX)
                val content = buildString {
                    appendLine("任务状态：${if (TaskScheduler.isRunning()) "运行中" else "已停止"}")
                    appendLine("悬浮权限：${if (Settings.canDrawOverlays(this@NotificationMonitorService)) "已获取" else "被拒绝"}")
                    appendLine("通知监听：${if (listenerConnected) "正常" else "断开"}")
                    appendLine("截图服务：${if (ProjectionSession.isStateActive()) "正常" else "断开"}")
                    append("消息渠道：${if (type == 0) "QQ邮箱" else "企业微信"}")
                }
                MessageDispatcher.sendMessage("状态查询通知", content)
            }

            command == "截屏" -> {
                if (ProjectionSession.isStateActive()) {
                    openApplication { emitMonitorEvent(MonitorEvent.AppOpenedForScreenshot) }
                } else {
                    MessageDispatcher.sendMessage("截屏状态通知", "截屏服务已断开，截屏失败")
                }
            }

            command == customClockInKey -> {
                val timeoutSeconds = SaveKeyValues.loadInt(
                    Constant.STAY_OVERTIME_KEY, Constant.DEFAULT_OVER_TIME
                )
                val returnScreenshot = SaveKeyValues.loadBoolean(
                    Constant.REMOTE_CLOCK_IN_CAPTURE_KEY, false
                )
                openApplication {
                    emitMonitorEvent(
                        MonitorEvent.AppOpenedForRemoteClockIn(
                            timeoutSeconds, returnScreenshot
                        )
                    )
                }
            }

            else -> {
                Log.d(kTag, "handleRemoteCommand: 未知指令 '$command'，已忽略")
            }
        }
    }

    /**
     * 当有通知移除时会回调
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification) {}

    override fun onListenerDisconnected() {
        listenerConnected = false
        emitListenerState(false)
        // 主动请求系统重新绑定监听服务
        requestRebind(ComponentName(this, NotificationMonitorService::class.java))
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
