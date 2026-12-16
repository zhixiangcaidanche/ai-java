# AI Java Multi-Agent Studio

一个「云端 Leader + 多 Worker」协作讨论工作室的原型：用户提出话题，云端大模型作为 **Leader** 拆解任务并分派给多个 **Worker**（本地 Ollama 模型或云端模型）并行执行，最后再由 Leader 汇总成最终答案。全程 SSE 流式推送，消息落库到 SQLite，支持历史回看与执行流程 DAG 可视化。

主要功能：

- 三阶段编排：Leader 拆任务 → Worker 并发执行 → Leader 汇总
- SSE 实时推送每个阶段与每个 Worker 的产出（`start / phase / plan_done / worker_start / worker_done / final_answer / done`）
- 每场讨论分配 UUID，所有事件同步写入 SQLite，可查看历史与重放消息流
- Worker 管理（增删改查、设定 Leader）、本地 Ollama 模型下载与健康检查
- 前端用 `@vue-flow` 将执行过程渲染成流程图

## 技术栈

| 层 | 技术 |
| --- | --- |
| 后端 | Java 17、Spring Boot 2.6.13、MyBatis、SQLite（sqlite-jdbc）、Apache HttpClient |
| 前端 | Vue 3.5、TypeScript、Vite、Pinia、Element Plus、@vue-flow、Axios |
| 通信 | SSE（`text/event-stream`，前端用 `fetch + ReadableStream` 手动解析） |
| 本地推理 | Ollama（默认 `http://localhost:11434`） |

## 快速启动

### 前置条件

- JDK 17（项目 `pom.xml` 指定 Java 17）
- Maven 3.8+
- Node.js 20.19+ 或 22.12+
- 可选：本地安装并运行 [Ollama](https://ollama.com)，且已拉取至少一个模型

### 1. 配置云端密钥（服务端）

云端 Leader 与云端 Worker 的 API Key **只在服务端配置**，前端不持有、也不传输密钥。二选一：

```bash
# 方式 A：环境变量（推荐，不落盘）
export CLOUD_API_KEY="sk-your-key"
export CLOUD_BASE_URL="https://api.openai.com"   # 可选，默认即此值
```

或在 `demo/src/main/resources/application.properties` 同目录创建本地未跟踪文件 `application-local.properties`：

```properties
app.cloud.api-key=sk-your-key
app.cloud.base-url=https://api.openai.com
```

后端会自动按配置调用 OpenAI 兼容协议（`/v1/chat/completions`）。未配置密钥时，云端调用会返回明确提示，本地 Ollama Worker 不受影响。

> 安全提示：不要把真实密钥提交到 Git。`.gitignore` 已排除 `.env`、`application-local.properties` 等本地配置。

### 2. 启动后端

```bash
cd demo
mvn spring-boot:run
```

服务默认监听 `http://localhost:8080`，SQLite 数据库自动初始化在 `demo/data/ai-java.db`。

### 3. 启动前端

```bash
cd frontend
npm install
npm run dev
```

打开 Vite 输出的本地地址（默认 `http://localhost:5173`）。

### 4. 使用流程

1. **模型设置**页：确认本地 Ollama 状态、下载需要的本地模型；在云端模型卡片填写模型名（密钥在服务端配）
2. **仪表板**：设定云端 Leader，添加并勾选参与讨论的 Worker
3. **讨论主页**：输入话题开始，观察流式输出与执行流程图
4. 历史讨论可在讨论主页侧栏回看

## 目录结构

```
.
├── demo/                          # Spring Boot 后端
│   └── src/main/java/com/example/demo/demos/web/
│       ├── controller/            # REST / SSE 接口
│       │   ├── DiscussionController.java
│       │   ├── WorkerController.java
│       │   └── OllamaHealthController.java
│       ├── service/
│       │   ├── discussion/LeaderWorkerEngine.java   # 核心三阶段编排
│       │   ├── llm/                                  # LlmClient / Ollama / Cloud
│       │   └── imp/OllamaHealthServiceImpl.java
│       ├── repository/            # MyBatis Mapper
│       ├── pojo/                  # 实体与请求/响应 DTO
│       ├── config/                # 数据源 / CORS / 云端配置
│       └── resources/
│           ├── application.properties
│           ├── schema-sqlite.sql
│           └── mybatis/*.xml
├── frontend/                      # Vue 3 前端
│   └── src/
│       ├── views/                 # 页面：仪表板 / 讨论 / 设置 / demo
│       ├── component/             # 流程图、卡片等组件
│       ├── store/                 # Pinia：SSE 解析、Worker 选择
│       ├── api/                   # 后端接口封装
│       └── types/                 # 与后端对齐的 TypeScript 类型
├── idea/                          # 独立实验项目（与主程序无依赖）
│   ├── wm_tool/                   # Python/CV 批量去水印工具
│   └── keyboard-configurator/     # 客制化键盘配置器（3D 预览 + BOM 报价）
├── business-flow-v2.html          # 业务流程图（静态 HTML）
└── er-diagram.html                # 数据库 ER 图（静态 HTML）
```

## 核心机制说明

`LeaderWorkerEngine` 是一次讨论的编排核心：

1. **拆任务**：把 Worker 列表与话题填入 Prompt，调用 Leader，要求返回严格 JSON `{"subtasks":[...]}`。解析失败时降级为单个任务派给第一个 Worker。
2. **分配**：按 Worker 遍历分配任务，确保每个 Worker 至少领到一个；未被点名的 Worker 会补一个「综合视角」任务。
3. **并发执行**：每个 Worker 用 `CompletableFuture` 并发调用，任一完成即刻 `worker_done` 推送并落库；单任务超时 5 分钟，异常也有兜底结果，不阻塞其他 Worker。
4. **汇总**：Leader 整合所有 Worker 输出，失败时降级为简单拼接。
5. **落库**：每个 SSE 事件同步写入 `messages` 表，`discussions.status` 在结束时更新为 `done` / `error`。

校验：Leader 必须是云端模型；云端 Worker 不得与 Leader 同模型（本地 Worker 不受限）。

## 已知限制

- 单实例、本地运行定位；前端 API 地址硬编码为 `localhost:8080`
- 云端协议按 OpenAI 兼容实现（Anthropic / MiniMax 需走兼容端点）
- `chatWithHistory` 目前将多轮消息拼接成单条 user 消息，未做 system/user 结构化多轮
- 无登录鉴权，不适合直接暴露到公网
- `idea/` 下的两个项目是独立实验，不在主程序运行链路内

## License

MIT
