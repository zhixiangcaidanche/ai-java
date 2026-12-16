package com.example.demo.demos.web.service;

import com.example.demo.demos.web.pojo.Worker;
import com.example.demo.demos.web.repository.WorkerRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Worker 业务层
 * 演示多 Agent 工作室的 Worker CRUD
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkerService {

    private final WorkerRepository workerRepository;

    public List<Worker> listAll() {
        return workerRepository.listAll();
    }

    public List<Worker> listByProvider(String provider) {
        return workerRepository.listByProvider(provider);
    }

    /**
     * ⭐ 列除 Leader 外的所有 Worker（讨论页加载用）
     */
    public List<Worker> listWorkersOnly() {
        return workerRepository.listWorkersOnly();
    }

    /**
     * ⭐ 查当前 Leader
     */
    public Worker findLeader() {
        return workerRepository.findLeader();
    }

    public Worker findById(Integer id) {
        return workerRepository.findById(id);
    }

    public Worker create(Worker worker) {
        long now = System.currentTimeMillis();
        worker.setId(null); // 强制新建
        worker.setCreatedAt(now);
        worker.setUpdatedAt(now);
        // ⭐ 强制 systemPrompt="" — Worker 靠 Leader 拆任务的指令工作,不让人设
        worker.setSystemPrompt("");
        // ⭐ 新建时如果是 Leader,先清掉所有 Leader(单 Leader 约束)
        if (worker.getIsLeader() != null && worker.getIsLeader() == 1) {
            workerRepository.clearLeader(now);
        } else {
            worker.setIsLeader(0);
        }
        workerRepository.insert(worker);
        log.info("新建 Worker: id={}, name={}, isLeader={}",
                worker.getId(), worker.getName(), worker.getIsLeader());
        return worker;
    }

    public Worker update(Integer id, Worker worker) {
        Worker existing = workerRepository.findById(id);
        if (existing == null) {
            throw new IllegalArgumentException("Worker 不存在: id=" + id);
        }
        worker.setId(id);
        worker.setCreatedAt(existing.getCreatedAt());
        worker.setUpdatedAt(System.currentTimeMillis());
        // ⭐ update 不允许改 is_leader,强制保留原值
        worker.setIsLeader(existing.getIsLeader());
        workerRepository.update(worker);
        log.info("更新 Worker: id={}", id);
        return workerRepository.findById(id);
    }

    public void delete(Integer id) {
        workerRepository.deleteById(id);
        log.info("删除 Worker: id={}", id);
    }

    /**
     * ⭐ 把指定 Worker 设为 Leader(全局唯一):
     * 1) 先清掉所有 is_leader=1
     * 2) 再把目标 id 设为 1
     * 用事务保证原子性
     */
    @Transactional
    public Worker setLeader(Integer id) {
        Worker target = workerRepository.findById(id);
        if (target == null) {
            throw new IllegalArgumentException("Worker 不存在: id=" + id);
        }
        long now = System.currentTimeMillis();
        workerRepository.clearLeader(now);
        workerRepository.setLeader(id, now);
        log.info("设置 Leader: id={}, model={}", id, target.getModel());
        return workerRepository.findById(id);
    }
}
