package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import org.apache.ibatis.annotations.*;

public interface LoginWindowMapper {
    @Select(
            "INSERT INTO cx_login_window(id,window_start,attempts,expires_at)"
                + " VALUES(#{hash},#{window},1,to_timestamp(#{window}+60)) ON CONFLICT(id) DO"
                + " UPDATE SET attempts=CASE WHEN"
                + " cx_login_window.window_start=excluded.window_start THEN"
                + " LEAST(cx_login_window.attempts+1,#{limit}+1) ELSE 1"
                + " END,window_start=excluded.window_start,expires_at=excluded.expires_at RETURNING"
                + " attempts")
    int acquire(
            @Param("hash") String hash, @Param("window") long window, @Param("limit") int limit);
}
