package com.example.demo.demos.web.config;

import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.File;

/**
 * 手动配置 SQLite 数据源
 * ⭐ 关键：先确保父目录存在,SQLite JDBC 不会自动建目录
 * (必须在 Hikari 初始化之前执行,所以不能用 ApplicationRunner)
 */
@Configuration
public class DataSourceConfig {

    @Bean
    public DataSource dataSource() {
        String dbPath = System.getProperty("user.dir") + "/data/ai-java.db";
        File dbFile = new File(dbPath);
        // ⭐ 关键：先建父目录
        File parentDir = dbFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            boolean created = parentDir.mkdirs();
            System.out.println("[DataSourceConfig] 创建目录 " + parentDir.getAbsolutePath() + " : " + created);
        }
        return DataSourceBuilder.create()
                .driverClassName("org.sqlite.JDBC")
                .url("jdbc:sqlite:" + dbPath)
                .build();
    }
}