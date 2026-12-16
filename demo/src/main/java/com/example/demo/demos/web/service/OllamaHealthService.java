package com.example.demo.demos.web.service;

import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.pojo.OllamaHealthInfo;
import com.example.demo.demos.web.pojo.OllamaModel;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;

public interface OllamaHealthService {
    R<OllamaHealthInfo> check() ;

    R<Void> deleteModel(String modelName);

    R<List<OllamaModel>> listRemoteModels();

    void pullModelStream(String name, SseEmitter emitter);
}
