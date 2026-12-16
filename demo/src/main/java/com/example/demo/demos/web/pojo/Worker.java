package com.example.demo.demos.web.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Worker 实体（替代前端 localStorage 'app-roles' 的 Role）
 * 由 Leader 调度执行具体子任务
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Worker {
    /** 主键,新建时为 null,DB 自增 */
    private Integer id;
    /** Worker 名称,如 Researcher/Coder */
    private String name;
    /** Worker 人设/职责 */
    private String systemPrompt;
    /** 绑定的模型,如 qwen3:0.6b / gpt-4o-mini */
    private String model;
    /** local=本地 Ollama, cloud=云端 API */
    private String provider;
    /** ⭐ 是否是当前 Leader(全局唯一,0/1) */
    private Integer isLeader;
    /** 创建时间(毫秒时间戳) */
    private Long createdAt;
    /** 更新时间(毫秒时间戳) */
    private Long updatedAt;
}