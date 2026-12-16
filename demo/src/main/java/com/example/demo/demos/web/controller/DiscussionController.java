package com.example.demo.demos.web.controller;

import com.example.demo.demos.web.pojo.DiscussionRequest;
import com.example.demo.demos.web.pojo.Message;
import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.repository.DiscussionRepository;
import com.example.demo.demos.web.repository.MessageRepository;
import com.example.demo.demos.web.service.discussion.LeaderWorkerEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * 多 Agent 工作室入口 - SSE 流式版本
 * Leader(云端)拆任务 → Worker 并发,每完成立刻推前端 → Leader 汇总
 *
 * 事件序列:
 *   start        → {"topic":"..."}
 *   phase        → {"phase":"planning|executing|summarizing","msg":"..."}
 *   plan_done    → [Subtask]
 *   worker_start → {"name":"...","model":"...","subtask":"..."}
 *   worker_done  → WorkerResult
 *   final_answer → {"content":"..."}
 *   done         → {"elapsedMs":1234}
 *   error        → {"msg":"..."}
 *
 * ⭐ 持久化:每次请求生成一个 discussionId(uuid),先插一条 discussions 记录,
 *           再启动 Engine。Engine 在每个 emit 时把 SSE 事件写进 messages 表。
 */
@Slf4j
@RestController
@RequestMapping("/api/discussion")
@CrossOrigin
@RequiredArgsConstructor
public class DiscussionController {

    private final LeaderWorkerEngine engine;
    private final DiscussionRepository discussionRepository;
    private final MessageRepository messageRepository;

    /**
     * 启动一场讨论 - SSE 流式推送
     * 前端用 fetch + ReadableStream 读(因为 EventSource 只支持 GET)
     *
     * ⭐ 同时返回 discussionId 放在响应 header,前端下次回看 / 重放要用
     */
    @PostMapping(value = "/start", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter start(@RequestBody DiscussionRequest req) {
        // ⭐ 生成讨论 ID,作为本次 SSE 流 + DB 关联的纽带
        String discussionId = UUID.randomUUID().toString();
        log.info("讨论开始: id={}, topic={}, agents={}",
                discussionId, req.getTopic(),
                req.getAgents() == null ? 0 : req.getAgents().size());

        // ⭐ 先插一条 discussions 记录(status=pending),后续 Engine 完成后改 done/error
        try {
            discussionRepository.create(
                    discussionId,
                    req.getTopic(),
                    req.getLeaderConfig().getProvider(),
                    req.getLeaderConfig().getModel()
            );
        } catch (Exception e) {
            log.error("插入 discussion 记录失败,但不影响讨论启动", e);
        }

        // ⭐ 用户原始输入也入库 — 这样历史回看才能看到完整的对话流
        try {
            Message userMsg = new Message();
            userMsg.setDiscussionId(discussionId);
            userMsg.setKind("user");
            userMsg.setSpeakerName("我");
            userMsg.setRole("user");
            userMsg.setContent(req.getTopic());
            userMsg.setTimestamp(System.currentTimeMillis());
            messageRepository.insert(userMsg);
        } catch (Exception e) {
            log.warn("插入 user 消息失败", e);
        }

        SseEmitter emitter = new SseEmitter(0L); // 永不超时
        new Thread(() -> engine.runStream(req, emitter, discussionId)).start();

        return emitter;
    }

    /**
     * ⭐ 历史列表 — 最近 20 条讨论(给前端历史侧栏用)
     */
    @GetMapping("/history")
    public R<?> history() {
        return R.ok(discussionRepository.listRecent(20));
    }

    /**
     * ⭐ 单场讨论的所有消息 — 渲染历史详情用
     */
    @GetMapping("/{id}/messages")
    public R<?> messages(@PathVariable String id) {
        return R.ok(messageRepository.listByDiscussion(id));
    }
}
