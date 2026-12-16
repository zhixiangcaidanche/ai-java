package com.example.demo.demos.web.service.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 本地 Ollama LLM 客户端
 * 复用 OllamaHealthService 的 /api/chat 协议
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OllamaLlmClient implements LlmClient {

    @Value("${app.ollama.base-url}")
    private String ollamaBaseUrl;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String chat(String model, String systemPrompt, String userMessage) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            messages.add(Map.of("role", "system", "content", systemPrompt));
        }
        messages.add(Map.of("role", "user", "content", userMessage));
        return chatWithHistory(model, messages);
    }

    @Override
    public String chatWithHistory(String model, List<Map<String, String>> messages) {
        String url = ollamaBaseUrl + "/api/chat";
        try (CloseableHttpClient httpclient = HttpClients.createDefault()) {
            HttpPost post = new HttpPost(url);
            String body = MAPPER.writeValueAsString(Map.of(
                    "model", model,
                    "stream", false,
                    "messages", messages
            ));
            post.setEntity(new StringEntity(body, ContentType.APPLICATION_JSON));

            try (CloseableHttpResponse response = httpclient.execute(post)) {
                String json = EntityUtils.toString(response.getEntity());
                Map<String, Object> resp = MAPPER.readValue(json, Map.class);

                // ⭐ 防御性:模型不存在或出错时 Ollama 返回 {"error":"..."},没 message 字段
                if (resp.containsKey("error")) {
                    return "[Ollama 错误: " + resp.get("error") + "]";
                }
                Object msgObj = resp.get("message");
                if (msgObj == null) {
                    return "[Ollama 返回无 message 字段,响应:" + json.substring(0, Math.min(200, json.length())) + "]";
                }
                Map<String, Object> msg = (Map<String, Object>) msgObj;
                Object content = msg.get("content");
                return content != null ? content.toString() : "[Ollama 返回 content 为空]";
            }
        } catch (Exception e) {
            log.warn("Ollama chat 失败 model={}", model, e);
            return "[Ollama 调用失败: " + e.getMessage() + "]";
        }
    }
}