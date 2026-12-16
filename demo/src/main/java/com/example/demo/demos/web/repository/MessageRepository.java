package com.example.demo.demos.web.repository;

import com.example.demo.demos.web.pojo.Message;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * ⭐ Message Mapper(对话历史持久化)
 * 一次讨论的所有 SSE 事件全部入库,支持回看/重放/导出
 */
@Mapper
public interface MessageRepository {
    /** 插入一条消息,返回自增 id(通过 @Param 注解让 caller 能拿到) */
    int insert(Message msg);

    /** 列出某次讨论的所有消息(按 id 升序 = 事件发生顺序) */
    List<Message> listByDiscussion(String discussionId);
}
