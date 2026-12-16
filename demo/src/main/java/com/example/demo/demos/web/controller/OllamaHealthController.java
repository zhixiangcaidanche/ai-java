package com.example.demo.demos.web.controller;

import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.pojo.OllamaHealthInfo;
import com.example.demo.demos.web.pojo.OllamaModel;
import com.example.demo.demos.web.service.imp.OllamaHealthServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.List;

@RestController
@RequestMapping("/ollama")
public class OllamaHealthController {
    @Autowired
    public OllamaHealthServiceImpl ollamaHealthService;
    @GetMapping("/health")
    public R<OllamaHealthInfo> ollamaHeath(){
        try {
            return ollamaHealthService.check();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    @PostMapping("/deleteModel")
    public R<Void>deleteModel(@RequestParam String modelName) {
        return ollamaHealthService.deleteModel(modelName);
    }
    @GetMapping("/library")
    public R<List<OllamaModel>> library() {
        return ollamaHealthService.listRemoteModels();
    }
    /**
     * ⭐ 真正本地已装的模型（不是 Ollama Hub 全网列表）
     * 调本地 /api/tags,前端用来填充 Worker 下拉
     */
    @GetMapping("/localModels")
    public R<List<String>> localModels() {
        return ollamaHealthService.listLocalModelNames();
    }
    @GetMapping(value = "/api/ollama/pull", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter pullModel(@RequestParam String name) {
        SseEmitter emitter = new SseEmitter(0L); // 0=永不超时

        new Thread(() -> {
            try {
                ollamaHealthService.pullModelStream(name, emitter);
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        }).start();

        return emitter;
    }
}
