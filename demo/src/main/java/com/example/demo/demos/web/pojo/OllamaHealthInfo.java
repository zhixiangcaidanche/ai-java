package com.example.demo.demos.web.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
@AllArgsConstructor
public class OllamaHealthInfo {
    private boolean running;
    private String version;
    private List<String> models; // 已下载的模型
    private int loadedCount;     // 当前已加载到内存的模型数
}
