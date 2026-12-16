package com.example.demo.demos.web.repository;

import com.example.demo.demos.web.pojo.Discussion;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * ⭐ Discussion Mapper(讨论元信息持久化)
 */
@Mapper
public interface DiscussionRepository {

    /** 创建一条讨论记录,status=pending,created_at=now */
    int create(@Param("id") String id,
               @Param("topic") String topic,
               @Param("leaderProvider") String leaderProvider,
               @Param("leaderModel") String leaderModel);

    /** 把状态改成 done,记录 finished_at */
    int markDone(@Param("id") String id, @Param("finishedAt") long finishedAt);

    /** 把状态改成 error,记录 finished_at + error_msg */
    int markError(@Param("id") String id,
                  @Param("finishedAt") long finishedAt,
                  @Param("errorMsg") String errorMsg);

    /** 按 id 查 */
    Discussion findById(@Param("id") String id);

    /** 历史列表(按 created_at 倒序) */
    List<Discussion> listRecent(int limit);
}
