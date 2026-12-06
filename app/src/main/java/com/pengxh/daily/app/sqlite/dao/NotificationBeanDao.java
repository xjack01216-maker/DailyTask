package com.pengxh.daily.app.sqlite.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;

import com.pengxh.daily.app.sqlite.bean.NotificationBean;

import java.util.List;

@Dao
public interface NotificationBeanDao {
    @Query("SELECT * FROM notice_record_table WHERE postTime LIKE :date || '%'")
    List<NotificationBean> loadCurrentDayNotice(String date);

    @Insert
    void insert(NotificationBean bean);

    @Query("DELETE FROM notice_record_table WHERE id NOT IN (SELECT id FROM notice_record_table ORDER BY id DESC LIMIT 500)")
    void clearOldNotices();
}
