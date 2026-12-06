package com.pengxh.memo.app.sqlite;

import androidx.room.Database;
import androidx.room.RoomDatabase;

import com.pengxh.memo.app.sqlite.bean.DailyTaskBean;
import com.pengxh.memo.app.sqlite.bean.NotificationBean;
import com.pengxh.memo.app.sqlite.dao.DailyTaskBeanDao;
import com.pengxh.memo.app.sqlite.dao.NotificationBeanDao;

@Database(entities = {DailyTaskBean.class, NotificationBean.class}, version = 1)
public abstract class DailyTaskDataBase extends RoomDatabase {
    public abstract DailyTaskBeanDao dailyTaskDao();

    public abstract NotificationBeanDao noticeDao();
}
