/**
 * ⭐ 全局讨论 Store — 把 SSE 流/messages/flowEvents 提升到全局,
 * 切菜单不会丢,切回来继续 push。
 *
 * 设计原则:
 * - 流式拉取逻辑(start/stop/read SSE)放 store
 * - DiscussionPage 只负责渲染
 * - 流未 stop 时,即便组件卸载,后台仍继续读
 */
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'

/** 消息(对应 messages 表一行 + 前端展示所需) */
export interface ChatMessage {
    id: string
    role: 'user' | 'assistant' | 'system'
    speakerName: string
    avatar?: string
    content: string
    timestamp: number
    /** SSE 事件名 + 'user' */
    kind: string
    workerName?: string
    workerModel?: string
    workerProvider?: string
    subtaskDesc?: string
}

/** flowEvents 一帧(给 DiscussionFlow.vue 用) */
export interface FlowEvent {
    kind: string
    data: any
    speakerName?: string
    workerName?: string
    workerModel?: string
    workerProvider?: string
    subtaskDesc?: string
    timestamp: number
}

let _msgId = 0
const genMsgId = () => `m-${Date.now()}-${++_msgId}`

export const useDiscussionStore = defineStore('discussion', () => {
    // ========== 状态 ==========
    const discussionId = ref<string | null>(null)
    const isRunning = ref(false)
    const messages = ref<ChatMessage[]>([])
    const flowEvents = ref<FlowEvent[]>([])
    const currentLeaderModel = ref<string>('')
    const topic = ref<string>('')

    // ========== SSE 控制器 ==========
    let controller: AbortController | null = null
    let activeTopic = ''

    // ========== 计算 ==========
    const hasMessages = computed(() => messages.value.length > 0)
    const lastMessage = computed(() => messages.value[messages.value.length - 1] || null)

    // ========== Actions ==========
    function reset() {
        stopStream()  // 先停掉旧的
        discussionId.value = null
        messages.value = []
        flowEvents.value = []
        currentLeaderModel.value = ''
        topic.value = ''
    }

    function appendMessage(m: ChatMessage) {
        messages.value.push(m)
    }

    function appendFlowEvent(ev: FlowEvent) {
        flowEvents.value.push(ev)
    }

    /**
     * ⭐ 启动一次讨论(SSE 流拉到全局 store)
     *
     * @param payload 发送给后端的 DiscussionRequest
     * @param leaderModelName 显示用的 Leader 模型名(空字符串=没选)
     */
    async function startDiscussion(payload: {
        topic: string
        leaderConfig: any
        agents: any[]
    }, leaderModelName: string) {
        // 1. 停掉旧的(如果有)
        stopStream()

        // 2. 重置(开始新讨论)
        activeTopic = payload.topic
        topic.value = payload.topic
        currentLeaderModel.value = leaderModelName
        isRunning.value = true

        // 3. 加 user 消息
        const userMsg: ChatMessage = {
            id: genMsgId(),
            role: 'user',
            speakerName: '我',
            avatar: '🧑',
            content: payload.topic,
            timestamp: Date.now(),
            kind: 'user',
        }
        appendMessage(userMsg)

        // 4. 创建 AbortController(切菜单/停止时取消)
        controller = new AbortController()

        try {
            const res = await fetch('http://localhost:8080/api/discussion/start', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload),
                signal: controller.signal,
            })
            if (!res.ok || !res.body) throw new Error(`HTTP ${res.status}`)

            // 5. 记录 discussion id(从 start 帧取)
            const reader = res.body.getReader()
            const decoder = new TextDecoder()
            let buffer = ''

            while (true) {
                const { done, value } = await reader.read()
                if (done) break
                buffer += decoder.decode(value, { stream: true })

                // SSE 帧以 \n\n 分隔
                const frames = buffer.split('\n\n')
                buffer = frames.pop() || ''

                for (const frame of frames) {
                    if (!frame.trim()) continue
                    let eventName = 'message'
                    let dataLine = ''
                    for (const line of frame.split('\n')) {
                        if (line.startsWith('event:')) eventName = line.slice(6).trim()
                        else if (line.startsWith('data:')) dataLine += line.slice(5).trim()
                    }
                    if (!dataLine) continue

                    let parsed: any
                    try { parsed = JSON.parse(dataLine) } catch { parsed = dataLine }

                    // 第一次 start 帧拿 discussionId
                    if (eventName === 'start' && parsed?.id) {
                        discussionId.value = parsed.id
                    }

                    // 推 message + flowEvent
                    handleSseEvent(eventName, parsed)
                }
            }
        } catch (err: any) {
            if (err?.name === 'AbortError') {
                console.log('[discussion] SSE stream aborted')
            } else {
                console.error('[discussion] SSE error:', err)
                appendMessage({
                    id: genMsgId(),
                    role: 'system',
                    speakerName: '❌ 错误',
                    avatar: '⚠️',
                    content: `[SSE 连接异常] ${err?.message || err}`,
                    timestamp: Date.now(),
                    kind: 'error',
                })
            }
        } finally {
            isRunning.value = false
            controller = null
        }
    }

    /**
     * 处理单个 SSE 事件 → 推到 messages + flowEvents
     * 抽出来复用,这样 SSE 帧处理逻辑跟 DiscussionPage 解耦
     */
    function handleSseEvent(eventName: string, parsed: any) {
        const now = Date.now()

        // 1. 流事件本身(给 flowEvents)
        appendFlowEvent({
            kind: eventName,
            data: parsed,
            speakerName: labelForEvent(eventName),
            workerName: typeof parsed?.workerName === 'string' ? parsed.workerName :
                (typeof parsed?.name === 'string' ? parsed.name : undefined),
            workerModel: typeof parsed?.model === 'string' ? parsed.model : undefined,
            workerProvider: typeof parsed?.provider === 'string' ? parsed.provider : undefined,
            subtaskDesc: typeof parsed?.subtaskDesc === 'string' ? parsed.subtaskDesc :
                (typeof parsed?.subtask === 'string' ? parsed.subtask : undefined),
            timestamp: now,
        })

        // 2. 推到 messages(展示用,有些事件如 'phase' 也展示)
        appendMessage({
            id: genMsgId(),
            role: eventName === 'user' ? 'user' : (eventName === 'phase' || eventName === 'start' || eventName === 'done' || eventName === 'error') ? 'system' : 'assistant',
            speakerName: labelForEvent(eventName),
            avatar: avatarForEvent(eventName),
            content: formatForEvent(eventName, parsed),
            timestamp: now,
            kind: eventName,
            workerName: typeof parsed?.workerName === 'string' ? parsed.workerName :
                (typeof parsed?.name === 'string' ? parsed.name : undefined),
            workerModel: typeof parsed?.model === 'string' ? parsed.model : undefined,
            workerProvider: typeof parsed?.provider === 'string' ? parsed.provider : undefined,
            subtaskDesc: typeof parsed?.subtaskDesc === 'string' ? parsed.subtaskDesc :
                (typeof parsed?.subtask === 'string' ? parsed.subtask : undefined),
        })
    }

    function stopStream() {
        if (controller) {
            try { controller.abort() } catch { /* ignore */ }
            controller = null
        }
        isRunning.value = false
    }

    return {
        // state
        discussionId,
        isRunning,
        messages,
        flowEvents,
        currentLeaderModel,
        topic,
        // computed
        hasMessages,
        lastMessage,
        // actions
        reset,
        startDiscussion,
        stopStream,
        appendMessage,
        appendFlowEvent,
        handleSseEvent,
    }
})

// ========== 辅助:label/avatar/format ==========
function labelForEvent(event: string): string {
    switch (event) {
        case 'start': return '🚀 开始'
        case 'phase': return '⚙️ 进度'
        case 'plan_done': return '🎯 Leader · 任务规划'
        case 'worker_start': return '🤖 Worker · 开始'
        case 'worker_done': return '🤖 Worker · 完成'
        case 'final_answer': return '📋 Leader · 最终汇总'
        case 'done': return '✅ 完成'
        case 'error': return '❌ 错误'
        case 'user': return '🧑 我'
        default: return event
    }
}

function avatarForEvent(event: string): string {
    switch (event) {
        case 'worker_start': return '🔄'
        case 'worker_done': return '✅'
        case 'plan_done': return '🎯'
        case 'final_answer': return '📋'
        case 'done': return '🏁'
        case 'error': return '❌'
        case 'phase': return '⚙️'
        case 'start': return '🚀'
        default: return '📨'
    }
}

function formatForEvent(event: string, data: any): string {
    if (data == null) return ''
    if (typeof data === 'string') return data

    switch (event) {
        case 'start':
            return `[任务开始] ${data.topic || ''}`
        case 'phase':
            return data.msg || data.phase || JSON.stringify(data)
        case 'plan_done':
            if (Array.isArray(data)) {
                return data.map((p: any) => `▸ [${p.assignTo || '?'}] ${p.desc || ''}`).join('\n')
            }
            return JSON.stringify(data, null, 2)
        case 'worker_start':
            return `**任务**: ${data.subtask || ''}\n\n⏳ Worker ${data.name || ''} (${data.model || ''}) 开始执行`
        case 'worker_done':
            return `**任务**: ${data.subtaskDesc || ''}\n\n${data.content || data.subtaskDesc || JSON.stringify(data)}`
        case 'final_answer':
            return data.content || JSON.stringify(data)
        case 'done':
            return `总耗时 ${((data.elapsedMs || 0) / 1000).toFixed(1)}s`
        case 'error':
            return data.msg || JSON.stringify(data)
        default:
            return JSON.stringify(data, null, 2)
    }
}
