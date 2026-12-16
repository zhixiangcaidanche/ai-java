/**
 * Worker 类型 - 对应后端 SQLite workers 表
 * 替代前端 localStorage('app-roles') 的 Role 类型
 */
export interface Worker {
    id: number | null
    name: string
    systemPrompt: string
    model: string
    /** local=本地 Ollama, cloud=云端 API */
    provider: 'local' | 'cloud'
    /** ⭐ 是否是当前 Leader(全局唯一,后端 0/1 字段) */
    isLeader?: number
    createdAt?: number
    updatedAt?: number
}
