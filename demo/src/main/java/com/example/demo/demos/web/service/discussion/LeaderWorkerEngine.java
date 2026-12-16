package com.example.demo.demos.web.service.discussion;

import com.example.demo.demos.web.pojo.DiscussionRequest;
import com.example.demo.demos.web.pojo.DiscussionResponse;
import com.example.demo.demos.web.pojo.Worker;
import com.example.demo.demos.web.pojo.Message;
import com.example.demo.demos.web.common.BusinessException;
import com.example.demo.demos.web.repository.MessageRepository;
import com.example.demo.demos.web.repository.DiscussionRepository;
import com.example.demo.demos.web.repository.WorkerRepository;
import com.example.demo.demos.web.service.llm.CloudLlmClient;
import com.example.demo.demos.web.service.llm.OllamaLlmClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ⭐ Leader-Worker 多 Agent 引擎(SSE 流式版本)
 *
 * 三阶段:
 *  1. Leader (云端) 拆任务 - emit("plan_done")
 *  2. Worker (本地 Ollama) 并发执行 - 每个 Worker 完成 emit("worker_done")
 *  3. Leader (云端) 汇总 - emit("final_answer")
 *
 * 简化策略:
 *  - 拆任务失败/JSON 解析失败 → 降级:整个 topic 当作单个 t1,派给第一个 Worker
 *  - 汇总失败 → 简单拼接 Worker 输出
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeaderWorkerEngine {

    private final WorkerRepository workerRepository;
    private final MessageRepository messageRepository;        // ⭐ 历史入库
    private final DiscussionRepository discussionRepository;  // ⭐ 状态更新
    private final CloudLlmClient cloud;
    private final OllamaLlmClient ollama;
    private static final ObjectMapper MAPPER = new ObjectMapper();  // ⭐ 工具类共用

    /** 从 systemPrompt 里抠出"Worker N"当名字 */
    private static String extractWorkerName(String prompt) {
        int idx = prompt.indexOf("Worker");
        if (idx < 0) return "Worker-" + System.currentTimeMillis() % 1000;
        int end = Math.min(idx + 20, prompt.length());
        String tail = prompt.substring(idx, end);
        StringBuilder sb = new StringBuilder();
        for (char ch : tail.toCharArray()) {
            if (Character.isLetterOrDigit(ch) || ch == ' ') sb.append(ch);
            else break;
        }
        return sb.length() > 0 ? sb.toString() : "Worker";
    }

    /** Leader 拆任务的 prompt */
    private static final String LEADER_PLAN_PROMPT = """
            你是 Leader。用户给了你一个任务,你有以下 Worker 可以分配:
            %s

            你的任务:把用户的话题拆分成 1-%d 个独立的子任务,分配给最合适的 Worker。
            要求:
            1. 子任务之间尽量独立,可以并行执行
            2. 每个子任务明确指定 assignTo 字段 — ⚠️ 必须严格使用上面 Worker 列表里的「完整模型名」(如 qwen2.5:7b),不要省略、不要加前缀、不要写 "Worker(...)" 包装
            3. 如果 Worker 数量 ≥ 任务话题所需的角度数,允许 assignTo 重复(让强模型处理多个角度);如果 Worker 数量少,可以多个 Worker 协作
            4. 输出严格 JSON,不要任何解释文字,不要 markdown 代码块

            输出格式:
            {"subtasks":[{"id":"t1","desc":"...","assignTo":"qwen2.5:7b"},{"id":"t2","desc":"...","assignTo":"qwen3-vl:2b"}]}

            用户话题:%s
            """;

    /** Leader 汇总的 prompt */
    private static final String LEADER_SUMMARY_PROMPT = """
            你是 Leader,擅长把多位 Worker 的工作成果整合成清晰的最终答案。
            用户原问题:%s

            以下是 Workers 的执行结果:
            %s

            请综合以上结果,给用户一个清晰、有条理的最终答复。
            """;

    /**
     * 主入口:SSE 流式版 — 每阶段立刻推给前端 + ⭐ 同步落库
     *
     * @param discussionId  Controller 生成的 uuid,作为本场讨论的关联键
     */
    public void runStream(DiscussionRequest req, SseEmitter emitter, String discussionId) {
        long t0 = System.currentTimeMillis();
        boolean errored = false;
        String errorMsg = null;
        try {
            log.info("讨论开始: topic={}, agents={}", req.getTopic(),
                    req.getAgents() == null ? 0 : req.getAgents().size());

            // ========== ⭐ 入参校验:Leader vs Worker 模型冲突防御 ==========
            validateLeaderWorkerConflict(req);

            emit(emitter, discussionId, "start",
                    "{\"id\":\"" + discussionId + "\",\"topic\":\"" + escape(req.getTopic()) + "\"}");

            // 准备 Worker
            List<Worker> workers = buildWorkers(req);
            if (workers.isEmpty()) {
                emit(emitter, discussionId, "error", "{\"msg\":\"没有有效的 Worker\"}");
                emitter.complete();
                errored = true;
                errorMsg = "没有有效的 Worker";
                return;
            }

            // ========== 阶段 1: Leader 拆任务 ==========
            emit(emitter, discussionId, "phase", "{\"phase\":\"planning\",\"msg\":\"Leader 拆任务中…\"}");
            List<DiscussionResponse.Subtask> plan = planTasks(req, workers);
            emit(emitter, discussionId, "plan_done", toJson(plan));
            log.info("[Leader] 拆任务完成,共 {} 个", plan.size());

            // ========== 阶段 2: Worker 并发执行(实时推送) ==========
            emit(emitter, discussionId, "phase", "{\"phase\":\"executing\",\"msg\":\"" + plan.size() + " 个 Worker 并发执行中…\"}");
            List<DiscussionResponse.WorkerResult> results = executeWorkers(plan, workers, req, emitter, discussionId);
            log.info("[Workers] 全部完成,共 {} 个", results.size());

            // ========== 阶段 3: Leader 汇总 ==========
            emit(emitter, discussionId, "phase", "{\"phase\":\"summarizing\",\"msg\":\"Leader 汇总中…\"}");
            String summary = summarize(req, results);
            emit(emitter, discussionId, "final_answer", "{\"content\":\"" + escape(summary) + "\"}");

            // 完成
            emit(emitter, discussionId, "done", "{\"elapsedMs\":" + (System.currentTimeMillis() - t0) + "}");
            emitter.complete();
        } catch (Exception e) {
            errored = true;
            errorMsg = e.getMessage();
            log.error("讨论流程异常", e);
            try {
                emit(emitter, discussionId, "error", "{\"msg\":\"" + escape(errorMsg) + "\"}");
            } catch (Exception ignored) {}
            emitter.completeWithError(e);
        } finally {
            // ⭐ 无论成功/失败,都更新 discussions.status
            try {
                if (errored) {
                    discussionRepository.markError(discussionId, System.currentTimeMillis(), errorMsg);
                } else {
                    discussionRepository.markDone(discussionId, System.currentTimeMillis());
                }
            } catch (Exception ex) {
                log.error("更新 discussion 状态失败: {}", discussionId, ex);
            }
        }
    }

    /**
     * 准备 Worker 列表
     */
    private List<Worker> buildWorkers(DiscussionRequest req) {
        List<Worker> workers = new ArrayList<>();
        for (DiscussionRequest.AgentRef ref : req.getAgents()) {
            if (ref.getWorkerId() == null || ref.getWorkerId() == -1) {
                Worker w = new Worker();
                w.setId(-1);
                // ⭐ 优先用前端显式传的 model/provider 字段,不要再从 systemPrompt 字符串抠
                if (ref.getModel() != null && !ref.getModel().isEmpty()) {
                    w.setModel(ref.getModel());
                } else if (ref.getOverrideSystemPrompt() != null && ref.getOverrideSystemPrompt().contains("模型:")) {
                    // 兜底:从 systemPrompt 抠(老逻辑,新前端不走这条)
                    String sys = ref.getOverrideSystemPrompt();
                    String m = sys.substring(sys.indexOf("模型:") + 3);
                    int end = m.indexOf(",");
                    w.setModel(end > 0 ? m.substring(0, end).trim() : m.trim());
                }
                if (ref.getProvider() != null && !ref.getProvider().isEmpty()) {
                    w.setProvider(ref.getProvider());
                } else if (ref.getOverrideSystemPrompt() != null && ref.getOverrideSystemPrompt().contains("来源:")) {
                    String sys = ref.getOverrideSystemPrompt();
                    String s = sys.substring(sys.indexOf("来源:") + 3);
                    int end = s.indexOf("。");
                    w.setProvider(end > 0 ? s.substring(0, end).trim() : s.trim());
                }
                // ⭐ Worker name 直接用模型名(用户提议):保证唯一性,Leader prompt 里列的也是模型名,byName 能直接匹配
                if (ref.getModel() != null && !ref.getModel().isEmpty()) {
                    w.setName(ref.getModel());
                } else {
                    w.setName(ref.getOverrideSystemPrompt() != null && !ref.getOverrideSystemPrompt().isEmpty()
                            ? extractWorkerName(ref.getOverrideSystemPrompt())
                            : "Worker-" + (workers.size() + 1));
                }
                w.setSystemPrompt(ref.getOverrideSystemPrompt() != null ? ref.getOverrideSystemPrompt() : "");
                workers.add(w);
            } else {
                Worker w = workerRepository.findById(ref.getWorkerId());
                if (w != null) {
                    if (ref.getOverrideSystemPrompt() != null && !ref.getOverrideSystemPrompt().isEmpty()) {
                        w.setSystemPrompt(ref.getOverrideSystemPrompt());
                    }
                    workers.add(w);
                }
            }
        }
        return workers;
    }

    /**
     * 阶段 1: Leader 拆任务
     */
    private List<DiscussionResponse.Subtask> planTasks(DiscussionRequest req, List<Worker> workers) {
        String workerList = buildWorkerListDescription(workers);
        // ⭐ prompt 第 2 个占位符是 worker 数,Leader 可以按 worker 数拆任务,避免超过可用数
        String prompt = String.format(LEADER_PLAN_PROMPT, workerList, workers.size(), req.getTopic());

        DiscussionRequest.LeaderConfig lc = req.getLeaderConfig();
        String raw;
        try {
            raw = cloud.chatForModel(lc.getModel(), null, prompt);
            log.debug("Leader plan 原文: {}", raw);
        } catch (Exception e) {
            log.warn("Leader 拆任务异常,降级", e);
            raw = "[调云端失败]";
        }

        List<DiscussionResponse.Subtask> parsed = tryParsePlan(raw);
        if (parsed != null) {
            for (DiscussionResponse.Subtask t : parsed) {
                if (workers.stream().noneMatch(w -> w.getName().equals(t.getAssignTo()))) {
                    t.setAssignTo(workers.get(0).getName());
                }
            }
            return parsed;
        }

        log.warn("Leader 拆任务失败,降级为单任务");
        DiscussionResponse.Subtask fallback = new DiscussionResponse.Subtask();
        fallback.setId("t1");
        fallback.setDesc(req.getTopic());
        fallback.setAssignTo(workers.get(0).getName());
        return List.of(fallback);
    }

    /**
     * 阶段 2: Workers 并发 - ⭐ 每个完成立刻推 worker_done 给前端
     */
    private List<DiscussionResponse.WorkerResult> executeWorkers(
            List<DiscussionResponse.Subtask> plan,
            List<Worker> workers,
            DiscussionRequest req,
            SseEmitter emitter,
            String discussionId) {

        final String originalTopic = req.getTopic();
        List<CompletableFuture<DiscussionResponse.WorkerResult>> futures = new ArrayList<>();

        // ⭐ 预构建 name → Worker 索引
        java.util.Map<String, Worker> byName = new java.util.HashMap<>();
        for (Worker w : workers) byName.put(w.getName(), w);

        // ⭐ 关键思路:不再按 plan 遍历,而是按 Worker 遍历,确保每个 Worker 都至少被分配一个任务
        // - plan 里指定了名字 → 用指定名字的 Worker
        // - plan 里 assignTo 匹配不到 → 轮询分配给还没领到任务的 Worker
        // - Worker 数量 > plan 数量 → 没被点名的 Worker 自动领个"综合视角"补充任务
        java.util.Set<String> takenNames = new java.util.HashSet<>();
        List<SubtaskAssignment> assignments = new ArrayList<>();

        // 第一轮:plan 里能匹配的优先
        for (int i = 0; i < plan.size(); i++) {
            DiscussionResponse.Subtask task = plan.get(i);
            Worker assigned = byName.get(task.getAssignTo());
            if (assigned == null) {
                // 名字匹配不到,找一个还没领任务的 Worker
                Worker free = workers.stream()
                        .filter(w -> !takenNames.contains(w.getName()))
                        .findFirst()
                        .orElse(workers.get(i % workers.size()));  // 全被领过,轮询
                log.warn("[Plan→Worker] assignTo='{}' 未匹配,分配给 {}",
                        task.getAssignTo(), free.getName());
                assigned = free;
            }
            assignments.add(new SubtaskAssignment(assigned, task));
            takenNames.add(assigned.getName());
        }

        // 第二轮:没被领过的 Worker 补一个"综合视角"任务(用它们自己的 systemPrompt)
        for (Worker w : workers) {
            if (!takenNames.contains(w.getName())) {
                log.info("[Plan→Worker] Worker {} 没被 plan 点名,补一个综合任务", w.getName());
                DiscussionResponse.Subtask supplement = new DiscussionResponse.Subtask();
                supplement.setId("sup-" + w.getName());
                supplement.setAssignTo(w.getName());
                supplement.setDesc("请基于你的专长(模型 " + w.getModel() + ")," +
                        "对原话题「" + originalTopic + "」给出独立视角的分析,不必重复其他 Worker 已覆盖的角度");
                assignments.add(new SubtaskAssignment(w, supplement));
            }
        }

        log.info("任务分配完成: {} 个 Worker, {} 个任务", workers.size(), assignments.size());

        // 触发 worker_start / 并发跑任务
        for (SubtaskAssignment a : assignments) {
            final Worker finalAssigned = a.worker;
            final DiscussionResponse.Subtask task = a.task;

            emit(emitter, discussionId, "worker_start",
                    "{\"name\":\"" + escape(finalAssigned.getName())
                            + "\",\"model\":\"" + escape(finalAssigned.getModel() != null ? finalAssigned.getModel() : "")
                            + "\",\"provider\":\"" + escape(finalAssigned.getProvider() != null ? finalAssigned.getProvider() : "")
                            + "\",\"subtask\":\"" + escape(task.getDesc()) + "\"}");

            futures.add(CompletableFuture.supplyAsync(() -> {
                DiscussionResponse.WorkerResult r = new DiscussionResponse.WorkerResult();
                r.setWorkerName(finalAssigned.getName());
                r.setModel(finalAssigned.getModel());
                r.setSubtaskDesc(task.getDesc());

                String content;
                try {
                    long callStart = System.currentTimeMillis();
                    if ("cloud".equals(finalAssigned.getProvider())) {
                        content = cloud.chatForModel(
                                finalAssigned.getModel(),
                                finalAssigned.getSystemPrompt(),
                                "原话题:" + originalTopic + "\n你的子任务:" + task.getDesc());
                    } else {
                        content = ollama.chat(finalAssigned.getModel(),
                                finalAssigned.getSystemPrompt(),
                                "原话题:" + originalTopic + "\n你的子任务:" + task.getDesc());
                    }
                    log.debug("Worker 调用完成: 耗时 {}ms, content 长度={}",
                            System.currentTimeMillis() - callStart,
                            content != null ? content.length() : 0);
                } catch (Exception e) {
                    log.error("Worker 异常", e);
                    content = "[Worker 异常: " + e.getMessage() + "]";
                }
                r.setContent(content);
                log.info("[Worker {} ({})] 完成", finalAssigned.getName(), finalAssigned.getProvider());
                return r;
            }));
        }

        // ⭐ 收集时一个完成就 emit 一个(同时落库),不等全部
        List<DiscussionResponse.WorkerResult> results = new ArrayList<>();
        for (CompletableFuture<DiscussionResponse.WorkerResult> f : futures) {
            try {
                DiscussionResponse.WorkerResult r = f.get(5, TimeUnit.MINUTES);
                results.add(r);
                emit(emitter, discussionId, "worker_done", toJson(r));
            } catch (java.util.concurrent.TimeoutException e) {
                DiscussionResponse.WorkerResult timeout = new DiscussionResponse.WorkerResult();
                timeout.setWorkerName("(超时)");
                timeout.setModel("?");
                timeout.setSubtaskDesc("(未完成)");
                timeout.setContent("[Worker 执行超时 5 分钟,已跳过]");
                results.add(timeout);
                emit(emitter, discussionId, "worker_done", toJson(timeout));
            } catch (Exception e) {
                DiscussionResponse.WorkerResult err = new DiscussionResponse.WorkerResult();
                err.setWorkerName("(异常)");
                err.setModel("?");
                err.setSubtaskDesc("(失败)");
                err.setContent("[Worker 失败: " + e.getMessage() + "]");
                results.add(err);
                emit(emitter, discussionId, "worker_done", toJson(err));
            }
        }
        return results;
    }

    /**
     * 阶段 3: Leader 汇总
     */
    private String summarize(DiscussionRequest req,
                              List<DiscussionResponse.WorkerResult> results) {
        StringBuilder workerOutput = new StringBuilder();
        for (DiscussionResponse.WorkerResult r : results) {
            workerOutput.append("【").append(r.getWorkerName()).append(" - ")
                    .append(r.getSubtaskDesc()).append("】\n")
                    .append(r.getContent()).append("\n\n");
        }

        DiscussionRequest.LeaderConfig lc = req.getLeaderConfig();
        String prompt = String.format(LEADER_SUMMARY_PROMPT, req.getTopic(), workerOutput);

        try {
            return cloud.chatForModel(lc.getModel(), null, prompt);
        } catch (Exception e) {
            log.warn("Leader 汇总失败,降级拼接", e);
            return "## 讨论结果汇总\n\n" + workerOutput;
        }
    }

    // ========== 工具方法 ==========

    /**
     * ⭐ 统一的 emit 入口:SSE 推送 + 同步落库 messages 表
     *
     * 流程:
     *  1. 发 SSE 给前端(emitter.send)
     *  2. 把事件反解成 Message 实体,insert messages 表
     *
     * 设计:落库失败只 log,不影响 SSE 推送(避免历史写库失败导致用户看不到结果)
     */
    private void emit(SseEmitter emitter, String discussionId, String event, String json) {
        // 1. 推 SSE
        try {
            emitter.send(SseEmitter.event().name(event).data(json, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            log.warn("SSE 推送失败 event={}: {}", event, e.getMessage());
        }
        // 2. 落库(任何异常都不抛,只 log)
        try {
            persistMessage(discussionId, event, json);
        } catch (Exception e) {
            log.warn("落库失败 event={}: {}", event, e.getMessage());
        }
    }

    /**
     * ⭐ 把 SSE 事件转成 Message 实体入库
     *
     * 设计要点:
     *  - kind = event(SSE 事件名 + 'user')
     *  - role:
     *      user        → user
     *      其他 SSE    → assistant(worker_done 也算 assistant,前端按 kind 区分)
     *  - speakerName:按 kind 给个默认值,worker_done 时优先用 json 里的 workerName
     *  - workerModel/Provider/SubtaskDesc:只在 worker_done 时从 json 取
     */
    private void persistMessage(String discussionId, String event, String json) {
        Message m = new Message();
        m.setDiscussionId(discussionId);
        m.setKind(event);
        m.setContent(json);
        m.setTimestamp(System.currentTimeMillis());

        // default role/speakerName 按事件类型
        switch (event) {
            case "start":
                m.setRole("system"); m.setSpeakerName("🚀 开始"); break;
            case "phase":
                m.setRole("system"); m.setSpeakerName("⚙️ 进度"); break;
            case "plan_done":
                m.setRole("assistant"); m.setSpeakerName("🎯 Leader · 任务规划"); break;
            case "worker_start":
                m.setRole("assistant"); m.setSpeakerName("🤖 Worker · 开始");
                // ⭐ 也存 worker 专属字段,这样节点点击能拿到模型信息(在 worker_done 之前)
                try {
                    JsonNode node = MAPPER.readTree(json);
                    m.setWorkerModel(node.path("model").asText(null));
                    m.setWorkerProvider(node.path("provider").asText(null));
                    m.setSubtaskDesc(node.path("subtask").asText(null));
                    // workerName 暂时存在 speakerName 后面,用 · 分隔便于提取
                    String name = node.path("name").asText("Worker");
                    m.setSpeakerName("🤖 Worker · 开始 · " + name);
                } catch (Exception ignored) {}
                break;
            case "final_answer":
                m.setRole("assistant"); m.setSpeakerName("📋 Leader · 最终汇总"); break;
            case "done":
                m.setRole("system"); m.setSpeakerName("✅ 完成"); break;
            case "error":
                m.setRole("system"); m.setSpeakerName("❌ 错误"); break;
            case "user":
                m.setRole("user"); m.setSpeakerName("我"); break;
            case "worker_done":
                // ⭐ Worker 专属字段
                m.setRole("assistant");
                try {
                    JsonNode node = MAPPER.readTree(json);
                    m.setSpeakerName(node.path("workerName").asText("Worker"));
                    m.setWorkerModel(node.path("model").asText(null));
                    m.setWorkerProvider(node.path("provider").asText(null));
                    m.setSubtaskDesc(node.path("subtaskDesc").asText(null));
                    // content 提纯 - 把 Worker 输出当成主内容,而不是整个 JSON
                    m.setContent(node.path("content").asText(json));
                    m.setSpeakerName("🤖 Worker · 完成 · " + m.getSpeakerName());
                } catch (Exception e) {
                    m.setSpeakerName("🤖 Worker · 完成");
                }
                break;
            default:
                m.setRole("assistant"); m.setSpeakerName(event); break;
        }

        messageRepository.insert(m);
    }

    /**
     * JSON 序列化的简单封装
     */
    private String toJson(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            log.warn("序列化失败", e);
            return "{}";
        }
    }

    /** 转义 JSON 字符串里的特殊字符 */
    private String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private String buildWorkerListDescription(List<Worker> workers) {
        StringBuilder sb = new StringBuilder();
        for (Worker w : workers) {
            sb.append("- ").append(w.getName())
              .append("(模型:").append(w.getModel())
              .append(")\n");
        }
        return sb.toString();
    }

    private List<DiscussionResponse.Subtask> tryParsePlan(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            Pattern p = Pattern.compile("\\{[\\s\\S]*\"subtasks\"\\s*:\\s*\\[[\\s\\S]*?\\][\\s\\S]*?\\}");
            Matcher m = p.matcher(raw);
            if (!m.find()) return null;
            String json = m.group();

            Map<String, Object> map = MAPPER.readValue(json, new TypeReference<>() {});
            List<Map<String, Object>> rawSubs = (List<Map<String, Object>>) map.get("subtasks");
            List<DiscussionResponse.Subtask> result = new ArrayList<>();
            for (Map<String, Object> s : rawSubs) {
                DiscussionResponse.Subtask t = new DiscussionResponse.Subtask();
                t.setId((String) s.getOrDefault("id", "t" + (result.size() + 1)));
                t.setDesc((String) s.getOrDefault("desc", ""));
                t.setAssignTo((String) s.getOrDefault("assignTo", ""));
                result.add(t);
            }
            return result;
        } catch (Exception e) {
            log.warn("解析 Leader JSON 失败 raw={}", raw, e);
            return null;
        }
    }

    /**
     * ⭐ 校验:Leader 和 Worker 不能用同一个模型(防御前端 UI 被绕过)
     *
     * 规则:
     *  1. Leader 必须是 cloud(provider=cloud)
     *  2. 任意 Worker 如果 provider=cloud 且 model 等于 Leader.model → 拒绝
     *  3. 本地 Worker 不受此限制(本地模型不可能是 Leader,Leader 强制云端)
     */
    private void validateLeaderWorkerConflict(DiscussionRequest req) {
        // 业务校验统一用 400(请求参数错误)
        final int BAD_REQUEST = 400;
        DiscussionRequest.LeaderConfig lc = req.getLeaderConfig();
        if (lc == null) {
            throw new BusinessException(BAD_REQUEST, "缺少 Leader 配置");
        }
        // ⭐ 规则 1:Leader 强制 cloud
        if (!"cloud".equalsIgnoreCase(lc.getProvider())) {
            throw new BusinessException(BAD_REQUEST,
                "Leader 必须使用云端模型,当前 provider=" + lc.getProvider());
        }
        if (lc.getModel() == null || lc.getModel().isBlank()) {
            throw new BusinessException(BAD_REQUEST, "Leader 模型名为空");
        }

        // ⭐ 规则 2:云端 Worker 不能和 Leader 同 model
        if (req.getAgents() != null) {
            for (DiscussionRequest.AgentRef ref : req.getAgents()) {
                if (!"cloud".equalsIgnoreCase(ref.getProvider())) continue; // 本地不过滤
                if (lc.getModel().equalsIgnoreCase(ref.getModel())) {
                    throw new BusinessException(BAD_REQUEST,
                        "Worker 模型与 Leader 冲突:model=" + ref.getModel()
                            + "(同一个模型既做调度又做执行会丧失多 Agent 协同价值)");
                }
            }
        }
    }

    /** ⭐ 内部类:Worker + 子任务配对(让没被 plan 点名的 Worker 自动领补充任务) */
    private static class SubtaskAssignment {
        final Worker worker;
        final DiscussionResponse.Subtask task;
        SubtaskAssignment(Worker w, DiscussionResponse.Subtask t) {
            this.worker = w;
            this.task = t;
        }
    }
}