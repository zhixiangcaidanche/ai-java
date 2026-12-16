package com.example.demo.demos.web.service.llm;

import com.example.demo.demos.web.config.CloudProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpHeaders;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 云端 LLM 客户端(OpenAI 兼容协议)
 * 支持: OpenAI / Anthropic(经代理) / minimax / 各种国产模型
 *
 * 配置文件格式(未来从 DiscussionRequest 拿):
 *   baseUrl: https://api.openai.com/v1  (或 https://api.minimaxi.com/v1)
 *   apiKey:  sk-xxx
 *   model:   gpt-4o-mini
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CloudLlmClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 服务端全局云端配置 —— 密钥不经过前端 */
    private final CloudProperties props;

    @Override
    public String chat(String model, String systemPrompt, String userMessage) {
        return chatWithConfig(props.getBaseUrl(), props.getApiKey(),
                model, systemPrompt, userMessage);
    }

    @Override
    public String chatWithHistory(String model, List<Map<String, String>> messages) {
        // 简化:不做 system/user 拆分,直接把所有 messages 拼成 user 消息
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> m : messages) {
            sb.append("[").append(m.get("role")).append("]\n")
              .append(m.get("content")).append("\n\n");
        }
        return chat(model, null, sb.toString());
    }

    /**
     * 业务调用统一入口:模型名由请求指定,baseUrl/apiKey 一律取服务端配置。
     * Leader 和云端 Worker 都走这里 —— 前端无法再注入自己的密钥。
     */
    public String chatForModel(String model, String systemPrompt, String userMessage) {
        if (!props.isConfigured()) {
            return "[云端未配置:请在服务端 application.properties 或环境变量设置 app.cloud.api-key]";
        }
        return chat(model, systemPrompt, userMessage);
    }

    /**
     * 实际调云端 API - 支持从请求里动态拿 baseUrl/apiKey
     * @param baseUrl 可选,不传走默认 OpenAI
     * @param apiKey  可选
     */
    public String chatWithConfig(String baseUrl, String apiKey,
                                  String model, String systemPrompt, String userMessage) {
        // ⭐ 智能处理 baseUrl:去末尾斜杠,没 /v1 自动补(OpenAI/Anthropic/MiniMax 几乎都走 /v1)
        String normalized = baseUrl == null ? "https://api.openai.com" : baseUrl.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        if (!normalized.endsWith("/v1") && !normalized.endsWith("/v2")) {
            normalized = normalized + "/v1";
        }
        String url = normalized + "/chat/completions";
        String key = apiKey == null ? "" : apiKey;

        try (CloseableHttpClient httpclient = HttpClients.createDefault()) {
            HttpPost post = new HttpPost(url);
            post.setHeader(HttpHeaders.AUTHORIZATION, "Bearer " + key);
            post.setHeader(HttpHeaders.CONTENT_TYPE, "application/json");

            Map<String, Object> body = new HashMap<>();
            body.put("model", model);

            List<Map<String, String>> msgs = new java.util.ArrayList<>();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                msgs.add(Map.of("role", "system", "content", systemPrompt));
            }
            msgs.add(Map.of("role", "user", "content", userMessage));
            body.put("messages", msgs);

            post.setEntity(new StringEntity(MAPPER.writeValueAsString(body), ContentType.APPLICATION_JSON));

            try (CloseableHttpResponse response = httpclient.execute(post)) {
                String json = EntityUtils.toString(response.getEntity());
                Map<String, Object> resp = MAPPER.readValue(json, Map.class);
                List<Map<String, Object>> choices = (List<Map<String, Object>>) resp.get("choices");
                if (choices == null || choices.isEmpty()) {
                    return "[云端返回无 choices: " + json + "]";
                }
                Map<String, Object> msg = (Map<String, Object>) choices.get(0).get("message");
                return (String) msg.get("content");
            }
        } catch (Exception e) {
            log.warn("Cloud chat 失败 model={} url={}", model, url, e);
            return "[云端调用失败: " + e.getMessage() + "]";
        }
    }
}