package com.example.demo.demos.web.pojo;

import lombok.Data;
import java.util.List;

/**
 * 讨论请求 - Leader-Worker 多 Agent 工作室
 *
 * topic          用户输入的题目
 * leaderConfig   Leader 配置（只支持云端 provider=cloud）
 * agents         参与执行的 Worker 列表(从数据库 workers 表选出来)
 */
@Data
public class DiscussionRequest {
    private String topic;
    private LeaderConfig leaderConfig;
    private List<AgentRef> agents;

    /** Leader 配置 - 固定走云端 */
    @Data
    public static class LeaderConfig {
        /** 必须 = "cloud" */
        private String provider;
        private String model;       // 如 gpt-4o-mini
        private String apiKey;
        private String baseUrl;     // 如 https://api.openai.com/v1
    }

    /** 引用一个 Worker(用 id 反查完整配置) */
    @Data
    public static class AgentRef {
        /** 对应 workers 表的主键 id */
        private Integer workerId;
        /** 可选:覆盖 worker 的 systemPrompt(让用户在讨论时临时改人设) */
        private String overrideSystemPrompt;
        // ⭐ 显式声明 - 前端 workerId=-1(临时 worker)时必填,
        // 后端校验 leader vs worker 冲突 用这两个字段
        /** 模型名,如 qwen3:0.6b / gpt-4o-mini */
        private String model;
        /** local=本地 Ollama, cloud=云端 */
        private String provider;
    }
}