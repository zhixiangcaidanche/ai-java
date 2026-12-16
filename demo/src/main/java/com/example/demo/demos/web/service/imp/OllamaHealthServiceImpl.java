package com.example.demo.demos.web.service.imp;
import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.pojo.HttpDeleteWithBody;
import com.example.demo.demos.web.pojo.OllamaHealthInfo;
import com.example.demo.demos.web.pojo.OllamaModel;
import com.example.demo.demos.web.service.OllamaHealthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.lang.System.out;

@Slf4j
@Service
public class OllamaHealthServiceImpl implements OllamaHealthService {

    @Value("${app.ollama.base-url}")
    private String ollamaBaseUrl;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 发起 GET 请求，返回响应体字符串
     */
    private String httpGet(String path) throws IOException {
        String url = ollamaBaseUrl + path;
        try (CloseableHttpClient httpclient = HttpClients.createDefault();
             CloseableHttpResponse response = httpclient.execute(new HttpGet(url))) {
            HttpEntity entity = response.getEntity();
            String result = EntityUtils.toString(entity);
            EntityUtils.consume(entity);
            return result;
        }
    }

    /**
     * 解析 /api/version 响应 {"version":"0.x.x"}
     */
    private String parseVersion(String json) throws IOException {
        Map<String, Object> map = MAPPER.readValue(json, Map.class);
        return (String) map.get("version");
    }

    /**
     * 解析 /api/tags 响应，提取 models[].name 数组
     */
    private List<String> parseModels(String json) throws IOException {
        Map<String, Object> map = MAPPER.readValue(json, Map.class);
        List<Map<String, Object>> raw = (List<Map<String, Object>>) map.get("models");
        List<String> names = new ArrayList<>();
        for (Map<String, Object> m : raw) {
            names.add((String) m.get("name"));
        }
        return names;
    }

    /**
     * 解析 /api/ps 响应，返回当前已加载模型数量
     */
    private int parseLoadedCount(String json) throws IOException {
        Map<String, Object> map = MAPPER.readValue(json, Map.class);
        List<?> raw = (List<?>) map.get("models");
        return raw == null ? 0 : raw.size();
    }

    /**
     * 发起 delete 请求，返回响应体字符串
     */
    private String httpDeleteWithBody(String path, String modelName) throws IOException {
        String url = ollamaBaseUrl + path;
        // 构造 JSON body
        String body = "{\"model\":\""
                + modelName.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\"}";
        HttpDeleteWithBody httpDelete = new HttpDeleteWithBody(url);
        httpDelete.setHeader("Content-Type", "application/json");
        httpDelete.setEntity(new StringEntity(body, StandardCharsets.UTF_8));
        try (CloseableHttpClient httpclient = HttpClients.createDefault();
             CloseableHttpResponse response = httpclient.execute(httpDelete)) {
            HttpEntity entity = response.getEntity();
            String result = EntityUtils.toString(entity, StandardCharsets.UTF_8);
            EntityUtils.consume(entity);
            return result;
        }
    }
    @Override
    public R<OllamaHealthInfo> check() {
        String version = null;
        List<String> models = new ArrayList<>();
        int loadedCount = 0;

        // 第1 次：version
        try {
            String json = httpGet("/api/version");
            version = parseVersion(json);
        } catch (Exception e) {
            log.warn("获取 Ollama version 失败", e);
        }

        // 第 2 次：tags（已下载模型列表）
        try {
            String json = httpGet("/api/tags");
            models = parseModels(json);
        } catch (Exception e) {
            log.warn("获取 Ollama models 失败", e);
        }

        // 第3 次：ps（已加载到内存的模型）
        try {
            String json = httpGet("/api/ps");
            loadedCount = parseLoadedCount(json);
        } catch (Exception e) {
            log.warn("获取 Ollama loadedCount 失败", e);
        }

        // version 拿到了就算 running
        boolean running = version != null;
        return R.ok(new OllamaHealthInfo(running, version, models, loadedCount));
    }

    @Override
    public R<Void> deleteModel(String modelName) {
        try {
            String s = httpDeleteWithBody("/api/delete", modelName);
            return new R<>(200, s, null);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * ⭐ 真正本地已装的模型列表（不是 Ollama Hub 全网）
     * 调本地 /api/tags,前端 Worker 下拉专用
     */
    public R<List<String>> listLocalModelNames() {
        try {
            String json = httpGet("/api/tags");
            List<String> names = parseModels(json);
            return R.ok(names);
        } catch (Exception e) {
            log.warn("拉本地模型失败", e);
            return R.fail("本地模型列表拉取失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<OllamaModel>> listRemoteModels() {
            try (CloseableHttpClient client = HttpClients.createDefault()) {
                HttpGet req = new HttpGet("https://ollama.com/api/tags");
                req.setHeader("User-Agent", "Mozilla/5.0");
                req.setHeader("Accept", "application/json");

                try (CloseableHttpResponse resp = client.execute(req)) {
                    int status = resp.getStatusLine().getStatusCode();
                    if (status != 200) {
                        log.warn("拉取 Ollama Hub 失败，HTTP {}", status);
                        return R.fail("远程模型库拉取失败，HTTP " + status);
                    }
                    String body = EntityUtils.toString(resp.getEntity());

                    // 两段式：先解外层 {"models":[...]}，再解 models数组
                    Map<String, Object> wrapper = MAPPER.readValue(body, Map.class);
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> rawModels = (List<Map<String, Object>>) wrapper.get("models");
                    if (rawModels == null) {
                        return R.fail("远程模型库响应格式异常：缺少 models 字段");
                    }

                    String modelsJson = MAPPER.writeValueAsString(rawModels);
                    List<OllamaModel> models = MAPPER.readValue(
                            modelsJson,
                            MAPPER.getTypeFactory().constructCollectionType(List.class, OllamaModel.class)
                    );

                    out.println(models);
                    return R.ok(models);
                }
            } catch (IOException e) {
                log.warn("拉取 Ollama Hub 异常", e);
                return R.fail("远程模型库异常: " + e.getMessage());
            }
        }

    @Override
    public void pullModelStream(String name, SseEmitter emitter) {
        // 推流的 IO/JSON 错误要走 emitter.completeWithError(),否则前端 EventSource 永远等
        try (CloseableHttpClient httpclient = HttpClients.createDefault()) {
            String url = ollamaBaseUrl + "/api/pull";
            HttpPost httpPost = new HttpPost(url);
            httpPost.setEntity(new StringEntity(
                    "{\"name\":\"" + name + "\",\"stream\":true}",
                    ContentType.APPLICATION_JSON));

            try (CloseableHttpResponse response = httpclient.execute(httpPost);
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(response.getEntity().getContent(),
                                 StandardCharsets.UTF_8))) {

                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    // 调试 log(你之前说的"后端 log 一直有进度"就是这个,保留方便排查)
                    log.info("[pull:{}] {}", name, line);
                    try {
                        // ⭐ 核心修复：把每行 JSON 通过 emitter 真正推给前端
                        emitter.send(SseEmitter.event()
                                .name("progress")
                                .data(line, MediaType.APPLICATION_JSON));
                    } catch (IOException e) {
                        log.warn("SSE 推送失败,客户端可能断开: {}", e.getMessage());
                        emitter.completeWithError(e);
                        return;
                    }
                }
                emitter.complete(); // 正常结束
            }
        } catch (Exception e) {
            log.warn("拉取模型 {} 失败", name, e);
            emitter.completeWithError(e);
        }
    }

    /**
     * 单轮对话 - 给状态机的 Speaker 节点用
     * @param model       模型名，如 qwen3:0.6b
     * @param systemPrompt 角色人设
     * @param userMessage  用户/上游节点的输入
     * @return 模型回复文本
     */
    public String chatOnce(String model, String systemPrompt, String userMessage) {
        String url = ollamaBaseUrl + "/api/chat";
        try (CloseableHttpClient httpclient = HttpClients.createDefault()) {
            HttpPost httpPost = new HttpPost(url);
            // ⭐ Ollama /api/chat 支持 system 角色，直接拼消息数组
            String body = MAPPER.writeValueAsString(Map.of(
                    "model", model,
                    "stream", false,
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userMessage)
                    )
            ));
            httpPost.setEntity(new StringEntity(body, ContentType.APPLICATION_JSON));

            try (CloseableHttpResponse response = httpclient.execute(httpPost)) {
                String json = EntityUtils.toString(response.getEntity());
                Map<String, Object> resp = MAPPER.readValue(json, Map.class);
                Map<String, Object> msg = (Map<String, Object>) resp.get("message");
                return (String) msg.get("content");
            }
        } catch (Exception e) {
            log.warn("chat 调用失败 model={}", model, e);
            return "[调用失败: " + e.getMessage() + "]";
        }
    }
}