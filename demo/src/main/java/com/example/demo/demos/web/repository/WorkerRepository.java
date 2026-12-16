package com.example.demo.demos.web.repository;

import com.example.demo.demos.web.pojo.Worker;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Worker Mapper（MyBatis SQL 在 WorkerRepository.xml）
 */
@Mapper
public interface WorkerRepository {
    List<Worker> listAll();
    List<Worker> listByProvider(String provider);
    Worker findById(Integer id);

    /**
     * 查当前 Leader（最多 1 行，由 uniq_workers_leader 部分索引保证唯一）
     */
    Worker findLeader();

    /**
     * 列出除 Leader 外的所有 Worker（讨论页加载用）
     */
    List<Worker> listWorkersOnly();

    int insert(Worker worker);
    int update(Worker worker);
    int deleteById(Integer id);

    /**
     * 把所有 is_leader 清零
     */
    int clearLeader(@Param("now") long now);

    /**
     * 设定某 id 为 Leader
     */
    int setLeader(@Param("id") Integer id, @Param("now") long now);
}
