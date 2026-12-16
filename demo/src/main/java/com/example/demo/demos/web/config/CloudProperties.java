package com.example.demo.demos.web.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 云端 LLM 的全局配置。
 *
 * 密钥只存在于服务端（application.properties 或环境变量），
 * 前端不再持有、也不再传输 apiKey —— 避免明文密钥进 localStorage / 浏览器请求。
 *
 * 配置来源优先级：环境变量 > application.properties
 *   CLOUD_BASE_URL   例如 https://api.openai.com
 *   CLOUD_API_KEY    例如 sk-xxx
 */
@Component
public class CloudProperties {

    @Value("${app.cloud.base-url:}")
    private String baseUrl;

    @Value("${app.cloud.api-key:}")
    private String apiKey;

    public String getBaseUrl() {
        return baseUrl == null ? "" : baseUrl.trim();
    }

    public String getApiKey() {
        return apiKey == null ? "" : apiKey.trim();
    }

    /** 后端是否已配置可用的云端密钥 */
    public boolean isConfigured() {
        return !getApiKey().isEmpty();
    }
}
