package com.pengxh.memo.app.utils

object DailyTask {
    init {
        System.loadLibrary("daily_task")
    }

    external fun getWatermarkText(): String
}