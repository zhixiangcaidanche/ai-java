/**
 * 讨论请求 / 响应类型
 */

/** 讨论请求 - 跟后端 DiscussionRequest.java 对齐 */
export interface DiscussionRequest {
    topic: string
    leaderConfig: LeaderConfig
    agents: AgentRef[]
}

export interface LeaderConfig {
    /** 固定 'cloud' */
    provider: 'cloud'
    /** 模型名；API Key / Base URL 由服务端配置，前端不再传输密钥 */
    model: string
}

export interface AgentRef {
    /** Worker 的主键 id */
    workerId: number
    /** 可选:临时覆盖 systemPrompt */
    overrideSystemPrompt?: string
}

/** 讨论响应 - 跟后端 DiscussionResponse.java 对齐 */
export interface DiscussionResponse {
    plan: Subtask[]
    workerResults: WorkerResult[]
    finalAnswer: string
    elapsedMs: number
}

export interface Subtask {
    id: string
    desc: string
    assignTo: string
}

export interface WorkerResult {
    workerName: string
    model: string
    subtaskDesc: string
    content: string
}

// ========== ⭐ 历史相关类型(对应后端 Discussion + Message 实体) ==========
export interface Discussion {
    id: string
    topic: string
    leaderProvider: string
    leaderModel: string
    status: 'pending' | 'running' | 'done' | 'error'
    createdAt: number
    finishedAt: number | null
}

export interface DiscussionMessage {
    id: number
    discussionId: string
    /** SSE 事件名 + 'user' */
    kind: 'start' | 'phase' | 'plan_done' | 'worker_start' | 'worker_done' | 'final_answer' | 'done' | 'error' | 'user'
    speakerName: string
    role: 'user' | 'assistant' | 'system'
    content: string
    workerModel: string | null
    workerProvider: 'local' | 'cloud' | null
    subtaskDesc: string | null
    timestamp: number
}