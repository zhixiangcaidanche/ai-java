package com.example.demo.demos.web.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ⭐ 一次讨论的元信息(对应 discussions 表)
 *
 * 字段说明:
 *  id              uuid 字符串(32 位 + 横线)
 *  topic           用户输入的题目
 *  leaderProvider  Leader 的 provider,固定 'cloud'
 *  leaderModel     Leader 的模型名
 *  status          pending / running / done / error
 *  createdAt       毫秒时间戳
 *  finishedAt      毫秒时间戳,失败/未完成时为 null
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Discussion {
    private String id;
    private String topic;
    private String leaderProvider;
    private String leaderModel;
    private String status;
    private Long createdAt;
    private Long finishedAt;
    private String errorMsg;
}
