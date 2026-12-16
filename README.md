# AI Java Multi-Agent Studio

> 一个可运行的多智能体协作原型：云端大模型作为 **Leader** 拆解任务，多个 **Worker**（本地 Ollama 或云端模型）并行执行，再由 Leader 汇总。全流程 SSE 实时推送、SQLite 落库、前端把执行过程渲染成流程图。

**30 秒版本**：这是我从零设计并实现的多智能体编排系统。核心不是"调几个大模型 API"，而是解决三件事——**任务怎么拆、多个 Worker 怎么并发且互不阻塞、每一步怎么可观测可回放**。

## 我解决的核心问题

| 问题 | 做法 |
| --- | --- |
| 多 Worker 并发时，慢的那一个拖垮整体 | `CompletableFuture` 并发执行，任一完成即刻推送结果；单任务 5 分钟超时兜底，异常不阻塞其他 Worker |
| 大模型输出格式不稳定 | Leader 返回的 JSON 解析失败时降级为单任务；汇总失败时降级为结果拼接，讨论不会因模型抖动而中断 |
| 执行过程黑盒、事后无法复盘 | 每个 SSE 事件同步写入 `messages` 表，讨论结束可回看完整消息流；前端用 Vue Flow 把事件渲染成 DAG |
| 云端模型贵、本地模型弱 | 混合编排：云端 Leader 负责规划与汇总，Worker 可选本地 Ollama（零成本、离线可用）或云端模型 |
| 密钥泄露风险 | API Key 只在服务端配置，前端不持有、不传输 |

## 技术栈

| 层 | 技术 |
| --- | --- |
| 后端 | Java 17、Spring Boot 2.6.13、MyBatis、SQLite（sqlite-jdbc）、Apache HttpClient |
| 前端 | Vue 3.5、TypeScript、Vite、Pinia、Element Plus、@vue-flow、Axios |
| 通信 | SSE（`text/event-stream`，前端 `fetch + ReadableStream` 手动解析） |
| 本地推理 | Ollama（默认 `http://localhost:11434`） |

## 架构与演示材料

- `business-flow-v2.html` —— 业务流程图，浏览器直接打开
- `er-diagram.html` —— 数据库 ER 图，浏览器直接打开
- `INTERVIEW.md` —— 面试讲解稿：30 秒介绍、技术展开、常见追问、现场演示脚本

## 快速启动

### 前置
- JDK 17、Maven 3.8+、Node.js 20.19+ / 22.12+
- 可选：本地安装并运行 [Ollama](https://ollama.com)，已拉取至少一个模型

### 1. 配置云端密钥（服务端）

云端 Leader / Worker 的 Key **只在服务端配置**，二选一：

```bash
# 方式 A：环境变量（推荐，不落盘）
export CLOUD_API_KEY="sk-your-key"
export CLOUD_BASE_URL="https://api.openai.com"   # 可选，默认即此值
```

或在 `demo/src/main/resources/` 下创建本地未跟踪文件 `application-local.properties`：

```properties
app.cloud.api-key=sk-your-key
app.cloud.base-url=https://api.openai.com
```

后端按 OpenAI 兼容协议（`/v1/chat/completions`）调用。未配置密钥时云端调用会明确报错，本地 Ollama Worker 不受影响。

### 2. 启动

```bash
# 后端 → http://localhost:8080
cd demo && mvn spring-boot:run

# 前端 → http://localhost:5173
cd frontend && npm install && npm run dev
```

SQLite 数据库自动初始化在 `demo/data/ai-java.db`。

### 3. 使用流程
1. **模型设置**：确认本地 Ollama 状态、下载本地模型，云端卡片填模型名（密钥在服务端）
2. **仪表板**：设定云端 Leader，勾选参与讨论的 Worker
3. **讨论主页**：输入话题，观察流式输出与执行流程图
4. 历史讨论可在侧栏回看

## 目录结构

```
.
├── demo/                          # Spring Boot 后端
│   └── src/main/java/com/example/demo/demos/web/
│       ├── controller/            # REST / SSE 接口
│       ├── service/
│       │   ├── discussion/LeaderWorkerEngine.java   # 核心：三阶段编排
│       │   ├── llm/                                  # LlmClient / Ollama / Cloud
│       │   └── imp/OllamaHealthServiceImpl.java
│       ├── repository/            # MyBatis Mapper
│       ├── pojo/                  # 实体与 DTO
│       └── config/                # 数据源 / CORS / 云端配置
├── frontend/                      # Vue 3 前端
│   └── src/
│       ├── views/                 # 仪表板 / 讨论 / 设置 / demo
│       ├── component/             # DiscussionFlow.vue（DAG）、卡片、Popover
│       ├── store/                 # Pinia：SSE 解析、Worker 选择
│       └── api/                   # 后端接口封装
├── idea/                          # 独立实验，不在主链路
│   ├── wm_tool/                   # Python/CV 批量去水印工具
│   └── keyboard-configurator/     # 客制化键盘配置器（submodule）
├── business-flow-v2.html
├── er-diagram.html
└── INTERVIEW.md
```

## 核心机制

`LeaderWorkerEngine` 是一次讨论的编排核心，五个阶段：

1. **拆任务**：把 Worker 列表与话题填入 Prompt，要求 Leader 返回严格 JSON `{"subtasks":[...]}`；解析失败降级为单任务派给第一个 Worker
2. **分配**：每个 Worker 至少领一个任务；未被点名的补一个「综合视角」任务
3. **并发执行**：`CompletableFuture` 并发调用，任一完成即 `worker_done` 推送并落库；5 分钟超时、异常兜底
4. **汇总**：Leader 整合所有 Worker 输出，失败时降级为简单拼接
5. **落库**：每个 SSE 事件同步写入 `messages`，`discussions.status` 结束时更新

校验规则：Leader 必须是云端模型；云端 Worker 不得与 Leader 同模型（本地 Worker 不受限）。

## 已知边界

单实例本地运行；前端 API 地址硬编码 `localhost:8080`；云端协议按 OpenAI 兼容实现；`chatWithHistory` 暂未做结构化多轮；无登录鉴权，不适合直接暴露公网。`idea/` 下两个项目是独立实验。

## License

MIT
