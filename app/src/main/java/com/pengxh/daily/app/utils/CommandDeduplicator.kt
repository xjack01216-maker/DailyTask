package com.pengxh.daily.app.utils

object CommandDeduplicator {
    private var lastCommand = ""
    private var lastExecutionTime = 0L

    @Synchronized
    fun shouldExecute(command: String): Boolean {
        val now = System.currentTimeMillis()
        // 30秒内相同指令防重机制，避免 IMAP 轮询与通知监听双通道并发触发
        if (command == lastCommand && now - lastExecutionTime < 30_000L) {
            return false
        }
        lastCommand = command
        lastExecutionTime = now
        return true
    }
}
