package com.example.demo.demos.web.service.llm;

import java.util.List;
import java.util.Map;

/**
 * 统一 LLM 调用接口 - 不管是 Ollama 还是云端,都走这个
 * 实现类:OllamaLlmClient / CloudLlmClient
 */
public interface LlmClient {
    /**
     * 调一次 LLM
     * @param model       模型名
     * @param systemPrompt 角色人设
     * @param userMessage  用户/上游输入
     * @return 回复文本
     */
    String chat(String model, String systemPrompt, String userMessage);

    /**
     * 带消息历史的对话(支持多轮)
     * @param model       模型名
     * @param messages    消息列表,每条 {role, content}
     * @return 回复文本
     */
    String chatWithHistory(String model, List<Map<String, String>> messages);
}