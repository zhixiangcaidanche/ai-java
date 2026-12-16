package com.example.demo.demos.web.pojo;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;
import java.util.Map;

@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true) // ← 加这行：未知字段不报错
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OllamaModel {
        private String name;
        private String model;
        private String modifiedAt; // JSON 字段 modified_at → 自动映射到这
        private Long size;
        private String digest;
        private Map<String, Object> details;

        // Ollama Hub 字段（library 接口用）
        private String description;
        private List<String> tags;
        private String lastUpdated;
        private Long pulls;
}
