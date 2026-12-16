package com.example.demo.demos.web.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ⭐ 一条 SSE 事件 = 一条 messages 表记录
 *
 * 对应 SSE 事件:
 *   start        → role=system,    content=topic
 *   phase        → role=system,    content=phase msg
 *   plan_done    → role=assistant, content=JSON 化的 Subtask 列表
 *   worker_start → role=assistant, content=subtaskDesc
 *   worker_done  → role=assistant, content=Worker 输出,带 workerModel/Provider/SubtaskDesc
 *   final_answer → role=assistant, content=Leader 汇总
 *   done         → role=system,    content=elapsedMs JSON
 *   error        → role=system,    content=error msg
 *   user         → role=user,      content=用户原始输入
 *
 * 设计要点:
 *  - kind 决定事件语义(8 种 SSE 事件 + user),渲染时按 kind 分支
 *  - speakerName 是给人看的名字(Worker-1 / Leader / 我)
 *  - Worker 专属字段(workerModel/provider/subtaskDesc)只在 worker_done 时填
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Message {
    private Long id;                  // DB 自增
    private String discussionId;      // 关联 discussions.id
    private String kind;              // SSE 事件名 + 'user'
    private String speakerName;
    private String role;              // user/assistant/system
    private String content;
    private String workerModel;       // 可空
    private String workerProvider;    // 可空:local/cloud
    private String subtaskDesc;       // 可空
    private Long timestamp;
}
