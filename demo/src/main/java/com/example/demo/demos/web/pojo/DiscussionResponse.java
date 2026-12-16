package com.example.demo.demos.web.pojo;

import lombok.Data;
import java.util.List;

/**
 * 一次性返回的讨论结果(非流式,简化版)
 * 等你 Leader-Worker 真跑通了,可以换成 SSE 流式推
 */
@Data
public class DiscussionResponse {
    /** Leader 拆出的子任务 */
    private List<Subtask> plan;
    /** 每个 Worker 的执行结果 */
    private List<WorkerResult> workerResults;
    /** Leader 汇总的最终答案 */
    private String finalAnswer;
    /** 总耗时(毫秒) */
    private long elapsedMs;

    @Data
    public static class Subtask {
        private String id;          // t1/t2/t3
        private String desc;        // 子任务描述
        private String assignTo;    // 分配的 Worker 名称
    }

    @Data
    public static class WorkerResult {
        private String workerName;
        private String model;
        private String subtaskDesc;
        private String content;     // Worker 的回复
    }
}