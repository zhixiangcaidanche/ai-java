<script setup lang="ts">
import { ref, nextTick, onMounted, onBeforeUnmount, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { getDiscussionHistory, getDiscussionMessages } from '@/api/index'
import type { DiscussionRequest, Discussion, DiscussionMessage } from '@/types/discussion'
import DiscussionFlow from '@/component/DiscussionFlow.vue'
import { useDiscussionStore } from '@/store/discussion'
import type { FlowEvent, ChatMessage } from '@/store/discussion'

// ========== ⭐ 后端 Worker 实体(对应后端 Worker.java) ==========
interface WorkerEntity {
    id: number
    name: string
    systemPrompt: string
    model: string
    provider: 'local' | 'cloud'
    isLeader: number  // 0/1
}

// ========== ⭐ 全局 store(SSE 流/messages/flowEvents 都在这里,切菜单不丢) ==========
const store = useDiscussionStore()

// ========== ⭐ 配置从仪表板读:Leader + Workers(只读) ==========
const leader = ref<WorkerEntity | null>(null)
const workers = ref<WorkerEntity[]>([])
const configLoading = ref(false)
const ready = computed(() => !!leader.value && workers.value.length > 0)

async function loadConfig() {
    configLoading.value = true
    try {
        const [l, w] = await Promise.all([
            fetch('http://localhost:8080/api/workers/leader').then(r => r.json()),
            fetch('http://localhost:8080/api/workers/workers-only').then(r => r.json()),
        ])
        leader.value = l?.data ?? null
        workers.value = w?.data ?? []
    } catch (e) {
        ElMessage.error('读取仪表板配置失败')
        console.error(e)
    } finally {
        configLoading.value = false
    }
}
onMounted(loadConfig)

// 讨论状态 - ⭐ 从 store 取(切菜单不丢)
const messages = computed(() => store.messages)
const isRunning = computed(() => store.isRunning)
const inputMessage = ref('')
const messagesContainer = ref<HTMLElement>()
const flowEvents = computed(() => store.flowEvents)
const flowOpen = ref(false)  // 是否展开可视化

// ⭐ 当前 Leader 模型名(给 DiscussionFlow 显示用,store 里取)
const currentLeaderModel = computed(() => store.currentLeaderModel)

// ========== ⭐ Worker 卡片视图(从 messages 分离出来) ==========
/** 只展示 worker_done 的卡片网格 */
const workerCards = computed(() =>
    messages.value.filter(m => m.kind === 'worker_done')
)
/** 走气泡渲染的其他事件(user/plan/phase/final/done/error) */
const nonWorkerMessages = computed(() =>
    messages.value.filter(m => m.kind !== 'worker_done')
)

// ========== ⭐ 流程图节点详情抽屉 ==========
interface FlowNodeDetail {
    id: string
    label: string
    kind: string
    status: string
    /** 匹配到的消息 */
    message: ChatMessage | null
    /** worker 节点的子任务描述 */
    subtaskDesc?: string
    /** worker 节点用的模型 */
    workerModel?: string
    /** worker 节点对应的 worker 名(结构化字段,跟 message.workerName 一致) */
    workerName?: string
}
const nodeDetailDrawerOpen = ref(false)
const nodeDetail = ref<FlowNodeDetail | null>(null)

/** 点击流程图节点 → 打开抽屉,展示模型名/工作内容/进度 */
const handleFlowNodeClick = (node: any) => {
    const data = node?.data ?? {}
    const id: string = node?.id ?? ''
    const label: string = data?.label ?? id
    const kind: string = data?.kind ?? ''
    const status: string = data?.status ?? ''

    if (id.startsWith('worker-')) {
        // ⭐ Worker 节点:从 data.workerName(结构化字段)取真实名字,再用 model 字段匹配 SSE 消息
        // (workerName 在 Message 里塞在 speakerName 后面,而 Message 没有独立 workerName 字段)
        const workerName: string = (data?.workerName || '').trim()
        // 兜底:用 model 字段匹配(worker_start/worker_done 都有 model)
        const workerModel: string = (data?.sub || '').trim()
        const all = messages.value.filter(m =>
            (m.kind === 'worker_start' || m.kind === 'worker_done') &&
            (
                (m.workerModel || '').trim() === workerModel ||
                // speakerName 里提取 workerName(后端格式:"🤖 Worker · 开始 · qwen2.5:7b" 或 "🤖 Worker · 完成 · qwen2.5:7b")
                ((m.speakerName || '').split('·').pop() || '').trim() === workerName
            )
        )
        // 最新一条 worker_done(若有)
        const lastDone = [...all].reverse().find(m => m.kind === 'worker_done')
        // 所有 worker_start 的 subtask 描述
        const subTasks = all.filter(m => m.kind === 'worker_start').map(m => m.subtaskDesc).filter(Boolean) as string[]

        nodeDetail.value = {
            id, label, kind, status,
            message: lastDone ?? null,
            subtaskDesc: subTasks.join('\n\n---\n\n') || lastDone?.subtaskDesc,
            workerModel: lastDone?.workerModel || workerModel || data?.sub,
            workerName: workerName,
        }
    } else if (id === 'start') {
        // 开始节点:第一条 user 消息
        const matched = messages.value.find(m => m.role === 'user') ?? null
        nodeDetail.value = { id, label, kind, status, message: matched }
    } else if (id === 'leader-plan') {
        const matched = messages.value.find(m => m.kind === 'plan_done') ?? null
        nodeDetail.value = { id, label, kind, status, message: matched }
    } else if (id === 'leader-summary') {
        const matched = messages.value.find(m => m.kind === 'final_answer') ?? null
        nodeDetail.value = { id, label, kind, status, message: matched }
    } else if (id === 'done') {
        // 完成节点:取最后一条
        const matched = messages.value[messages.value.length - 1] ?? null
        nodeDetail.value = { id, label, kind, status, message: matched }
    } else {
        nodeDetail.value = { id, label, kind, status, message: null }
    }
    nodeDetailDrawerOpen.value = true
}

const closeNodeDetail = () => {
    nodeDetailDrawerOpen.value = false
}

// ========== ⭐ 历史抽屉 ==========
const historyDrawerOpen = ref(false)
const historyList = ref<Discussion[]>([])
const historyLoading = ref(false)
/** 当前查看的历史消息(从后端拉的) */
const historyMessages = ref<DiscussionMessage[]>([])
const historyDetailLoading = ref(false)
const currentHistoryId = ref<string | null>(null)

/**
 * ⭐ 历史 Worker 卡片视图(独立于当前 SSE 流)
 * 复用 workerAvatar / workerTagType 渲染逻辑
 */
const historyWorkerCards = computed(() =>
    historyMessages.value.filter(m => m.kind === 'worker_done')
)
const historyNonWorkerMessages = computed(() =>
    historyMessages.value.filter(m => m.kind !== 'worker_done')
)

/**
 * 打开抽屉:拉最近 20 条
 */
async function openHistoryDrawer() {
    historyDrawerOpen.value = true
    historyLoading.value = true
    try {
        const res = await getDiscussionHistory()
        // ⭐ 后端 R.ok() 包装,真实数据在 res.data.data
        historyList.value = (res.data?.data as Discussion[]) || []
    } catch (e) {
        ElMessage.error('拉历史失败')
        console.error(e)
    } finally {
        historyLoading.value = false
    }
}

/**
 * 点击列表条目:拉消息详情
 */
async function loadHistoryDetail(id: string) {
    currentHistoryId.value = id
    historyDetailLoading.value = true
    try {
        const res = await getDiscussionMessages(id)
        historyMessages.value = (res.data?.data as DiscussionMessage[]) || []
    } catch (e) {
        ElMessage.error('拉历史详情失败')
        console.error(e)
    } finally {
        historyDetailLoading.value = false
    }
}

/**
 * 关闭抽屉时清掉详情
 */
function closeHistoryDrawer() {
    historyDrawerOpen.value = false
    historyMessages.value = []
    currentHistoryId.value = null
}

let msgId = 0
const genId = () => `${Date.now()}-${++msgId}`

async function sendMessage() {
    if (!inputMessage.value.trim() || isRunning.value) return
    if (!leader.value) {
        ElMessage.warning('请先在仪表板设置 Leader 模型')
        return
    }
    if (workers.value.length === 0) {
        ElMessage.warning('请先在仪表板添加 Worker 模型')
        return
    }

    const topicText = inputMessage.value
    inputMessage.value = ''
    scrollToBottom()

    // Leader 只传模型名；云端 API Key / Base URL 由服务端统一配置，前端不再持有密钥
    const payload: DiscussionRequest = {
        topic: topicText,
        leaderConfig: {
            provider: 'cloud',
            model: leader.value.model,
        },
        agents: workers.value.map((w) => ({
            workerId: w.id,
            // ⭐ 不传 systemPrompt — Worker 纯靠 Leader 拆任务时的指令工作
            overrideSystemPrompt: '',
            model: w.model,
            provider: w.provider,
        })),
    } as any

    await store.startDiscussion(payload, leader.value.model)
    nextTick(() => scrollToBottom())
}

// ========== SSE 帧格式化 ==========
/**
 * ⭐ 根据 Worker 名称返回头像 emoji
 * 兜底:识别不到的默认 🤖
 */
function workerAvatar(name?: string): string {
    if (!name) return '🤖'
    const n = name.toLowerCase()
    if (n.includes('research') || n.includes('调研') || n.includes('分析')) return '🔬'
    if (n.includes('code') || n.includes('coder') || n.includes('开发')) return '💻'
    if (n.includes('critic') || n.includes('review') || n.includes('reviewer') || n.includes('审核')) return '🧐'
    if (n.includes('writer') || n.includes('写')) return '✍️'
    if (n.includes('summarizer') || n.includes('summary') || n.includes('汇总')) return '📋'
    if (n.includes('plan') || n.includes('规划')) return '🎯'
    if (n.includes('teacher') || n.includes('老师') || n.includes('coach')) return '👨‍🏫'
    if (n.includes('超时') || n.includes('timeout')) return '⏱️'
    if (n.includes('异常') || n.includes('error') || n.includes('fail')) return '❌'
    return '🤖'
}

/**
 * ⭐ 卡片头部模型标签类型:cloud=primary(蓝),local=success(绿)
 */
function workerTagType(provider?: string | null): 'primary' | 'success' | 'info' {
    if (provider === 'cloud') return 'primary'
    if (provider === 'local') return 'success'
    return 'info'
}

/** 节点 status → el-tag 类型 */
function statusTagType(status?: string): 'primary' | 'success' | 'info' | 'warning' | 'danger' {
    switch (status) {
        case 'done': return 'success'
        case 'running': return 'primary'
        case 'error': return 'danger'
        case 'timeout': return 'warning'
        default: return 'info'
    }
}

/** ⭐ 节点 status → 中文标签(给 drawer 显示用) */
function statusLabel(status?: string): string {
    switch (status) {
        case 'done': return '✅ 已完成'
        case 'running': return '🔄 执行中'
        case 'error': return '❌ 失败'
        case 'timeout': return '⚠️ 超时'
        case 'pending': return '⏳ 等待中'
        default: return status || '未知'
    }
}

/** ⭐ Worker 节点 → 进度百分比(给 el-progress 用) */
function workerProgressPercent(status?: string): number {
    switch (status) {
        case 'pending': return 0
        case 'running': return 50
        case 'done': return 100
        case 'error': return 100
        case 'timeout': return 100
        default: return 0
    }
}

/** 时间戳 → HH:mm:ss */
function formatTime(ts: number): string {
    const d = new Date(ts)
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/**
 * ⭐ 从 speakerName 里抠出真实 Worker 名(后端存的是"🤖 Worker · 完成 · Researcher")
 */
function extractWorkerName(speakerName: string): string {
    if (!speakerName) return 'Worker'
    const parts = speakerName.split('·')
    const last = parts[parts.length - 1]
    return (last ?? '').trim()
}

/**
 * ⭐ 历史时间格式化
 */
function formatHistoryTime(ts: number): string {
    const d = new Date(ts)
    const now = new Date()
    const diffMin = Math.floor((now.getTime() - d.getTime()) / 60000)
    if (diffMin < 1) return '刚刚'
    if (diffMin < 60) return `${diffMin}分钟前`
    if (diffMin < 1440) return `${Math.floor(diffMin / 60)}小时前`
    return d.toLocaleDateString() + ' ' + d.toLocaleTimeString()
}

/**
 * ⭐ 把 SSE kind 映射到 emoji(历史详情用)
 */
function avatarForKind(kind: string): string {
    const map: Record<string, string> = {
        start: '🚀', phase: '⚙️', plan_done: '🎯',
        worker_start: '⏳', worker_done: '🤖',
        final_answer: '📋', done: '✅', error: '❌', user: '👤',
    }
    return map[kind] || '📨'
}

function labelForEvent(event: string): string {
    const map: Record<string, string> = {
        start: '🚀 开始',
        phase: '⚙️ 进度',
        plan_done: '🎯 Leader · 任务规划',
        worker_start: '🤖 Worker · 开始',
        worker_done: '🤖 Worker · 完成',
        final_answer: '📋 Leader · 最终汇总',
        done: '✅ 完成',
        error: '❌ 错误',
    }
    return map[event] || event
}
function avatarForEvent(event: string): string {
    const map: Record<string, string> = {
        start: '🚀', phase: '⚙️', plan_done: '🎯',
        worker_start: '⏳', worker_done: '🤖',
        final_answer: '📋', done: '✅', error: '❌',
    }
    return map[event] || '📨'
}
function formatForEvent(event: string, data: any): string {
    if (event === 'plan_done' && Array.isArray(data)) {
        return data.map((t: any) => `**${t.id}** (→ ${t.assignTo}): ${t.desc}`).join('\n')
    }
    if (event === 'worker_done' && typeof data === 'object') {
        return `**任务**: ${data.subtaskDesc || ''}\n\n${data.content || ''}\n\n_模型: ${data.model || '?'}_`
    }
    if (event === 'worker_start' && typeof data === 'object') {
        return `开始执行: ${data.subtask || ''}`
    }
    if (event === 'phase' && typeof data === 'object') {
        return data.msg || JSON.stringify(data)
    }
    if (event === 'final_answer' && typeof data === 'object') {
        return data.content || JSON.stringify(data)
    }
    if (event === 'done' && typeof data === 'object') {
        return `讨论完成,耗时 ${(data.elapsedMs / 1000).toFixed(1)}s`
    }
    if (typeof data === 'object') return JSON.stringify(data, null, 2)
    return String(data)
}

const scrollToBottom = async () => {
    await nextTick()
    if (messagesContainer.value) {
        messagesContainer.value.scrollTop = messagesContainer.value.scrollHeight
    }
}

const clearMessages = () => {
    store.reset()  // ⭐ 调 store,顺带 abort 当前流
}
</script>

<template>
    <div class="discussion">
        <!-- ========== ⭐ 当前配置(从仪表板读,只读) ========== -->
        <div class="config-bar">
            <span class="bar-label">🎯 当前配置:</span>
            <template v-if="configLoading">
                <el-text type="info" size="small">读取中…</el-text>
            </template>
            <template v-else-if="!leader">
                <el-text type="warning" size="small">
                    仪表板未设置 Leader
                </el-text>
                <el-button size="small" type="primary" @click="$router.push('/')" style="margin-left:8px">
                    去仪表板设置
                </el-button>
            </template>
            <template v-else>
                <el-tag type="primary" size="small" effect="dark" round>
                    🎯 {{ leader.model }}
                </el-tag>
                <el-divider direction="vertical" />
                <span class="bar-label">🤖 Worker × {{ workers.length }}:</span>
                <el-tag v-for="w in workers" :key="w.id" :type="w.provider === 'cloud' ? 'primary' : 'success'"
                    size="small" effect="plain" round style="margin-right:4px">
                    {{ w.provider === 'cloud' ? '☁️' : '🟢' }} {{ w.model }}
                </el-tag>
            </template>

            <el-divider direction="vertical" />

            <!-- ⭐ 历史按钮 -->
            <el-button size="small" @click="openHistoryDrawer">
                📜 历史
            </el-button>

            <!-- ⭐ 可视化 DAG 切换 -->
            <el-button size="small" :type="flowOpen ? 'primary' : 'default'" @click="flowOpen = !flowOpen"
                style="margin-left: 4px">
                {{ flowOpen ? '🌳 收起流程图' : '🌳 展开流程图' }}
            </el-button>
        </div>

        <!-- ========== ⭐ 可视化 DAG 区(可折叠) ========== -->
        <div v-if="flowOpen" class="flow-container">
            <DiscussionFlow :events="flowEvents" :leader-model="leader?.model || ''"
                @node-click="handleFlowNodeClick" />
        </div>

        <!-- 消息区 -->
        <div ref="messagesContainer" class="messages">
            <el-empty v-if="messages.length === 0" description="开始一次多 Agent 协同任务吧 ✨" />

            <!-- ========== ⭐ Worker 卡片网格(只渲染 worker_done) ========== -->
            <div v-if="workerCards.length > 0" class="worker-grid">
                <el-card v-for="msg in workerCards" :key="msg.id" class="worker-card" shadow="hover">
                    <template #header>
                        <div class="worker-card-header">
                            <span class="worker-avatar">{{ workerAvatar(msg.workerName) }}</span>
                            <span class="worker-name">{{ msg.workerName || 'Worker' }}</span>
                            <el-tag v-if="msg.workerModel" :type="workerTagType(msg.workerProvider)" size="small"
                                effect="light" round>
                                {{ msg.workerProvider === 'cloud' ? '☁️' : '🟢' }} {{ msg.workerModel }}
                            </el-tag>
                        </div>
                    </template>
                    <div v-if="msg.subtaskDesc" class="worker-subtask">
                        <span class="subtask-label">📌 子任务</span>
                        {{ msg.subtaskDesc }}
                    </div>
                    <div class="worker-content">{{ msg.content }}</div>
                </el-card>
            </div>

            <!-- ========== 其他事件气泡(user/plan/phase/final/done/error) ========== -->
            <div v-for="msg in nonWorkerMessages" :key="msg.id" class="message"
                :class="{ 'message-user': msg.role === 'user' }">
                <div class="avatar">{{ msg.avatar }}</div>
                <div class="bubble">
                    <div class="meta">{{ msg.speakerName }} · {{ new Date(msg.timestamp).toLocaleTimeString() }}</div>
                    <div class="content">{{ msg.content }}</div>
                </div>
            </div>
        </div>

        <!-- 输入区 -->
        <div class="input-area">
            <el-input v-model="inputMessage" type="textarea" :rows="3"
                :placeholder="ready ? '输入任务主题,回车发送' : '请先在仪表板配置 Leader + Worker'" :disabled="isRunning || !ready"
                @keydown.enter.exact.prevent="sendMessage" />
            <div class="actions">
                <el-button @click="clearMessages" :disabled="isRunning">清空</el-button>
                <el-button type="primary" :loading="isRunning" :disabled="!ready" @click="sendMessage">
                    {{ isRunning ? 'Leader 拆任务中…' : '发送' }}
                </el-button>
            </div>
        </div>
    </div>

    <!-- ========== ⭐ 流程图节点详情抽屉 ========== -->
    <el-drawer v-model="nodeDetailDrawerOpen" :title="`节点详情 · ${nodeDetail?.label || ''}`" direction="rtl" size="50%"
        @close="closeNodeDetail">
        <div v-if="nodeDetail" class="node-detail">
            <!-- 基本信息 -->
            <el-descriptions :column="1" border size="small" style="margin-bottom: 16px">
                <el-descriptions-item label="节点 ID">{{ nodeDetail.id }}</el-descriptions-item>
                <el-descriptions-item label="节点类型">{{ nodeDetail.kind || '-' }}</el-descriptions-item>
                <el-descriptions-item label="状态">
                    <el-tag :type="statusTagType(nodeDetail.status)" size="small">
                        {{ statusLabel(nodeDetail.status) }}
                    </el-tag>
                    <!-- ⭐ 进度条:Worker running/done 时显示 -->
                    <el-progress v-if="nodeDetail.id.startsWith('worker-')"
                        :percentage="workerProgressPercent(nodeDetail.status)" :status="nodeDetail.status === 'error' || nodeDetail.status === 'timeout' ? 'exception' :
                            nodeDetail.status === 'done' ? 'success' : undefined" :stroke-width="10"
                        style="margin-top: 6px" />
                </el-descriptions-item>
                <el-descriptions-item v-if="nodeDetail.id.startsWith('worker-')" label="Worker 名称">
                    <span style="font-family: monospace; font-weight: 600">{{ nodeDetail.workerName }}</span>
                </el-descriptions-item>
                <el-descriptions-item v-if="nodeDetail.workerModel" label="使用模型">
                    <el-tag size="small"
                        :type="nodeDetail.workerModel.includes('ollama') || nodeDetail.workerModel.includes('qwen') || nodeDetail.workerModel.includes('llama') ? 'success' : 'warning'">
                        {{ nodeDetail.workerModel }}
                    </el-tag>
                </el-descriptions-item>
                <el-descriptions-item v-if="nodeDetail.subtaskDesc" label="子任务">
                    <div style="white-space: pre-wrap; line-height: 1.5">{{ nodeDetail.subtaskDesc }}</div>
                </el-descriptions-item>
            </el-descriptions>

            <!-- 关联消息内容 -->
            <div v-if="nodeDetail.message" class="detail-section">
                <div class="detail-section-title">💬 Worker 输出内容</div>
                <div class="detail-meta">
                    <span>{{ nodeDetail.message.speakerName }}</span>
                    <span>·</span>
                    <span>{{ formatTime(nodeDetail.message.timestamp) }}</span>
                </div>
                <div class="detail-content">{{ nodeDetail.message.content }}</div>
            </div>

            <!-- 没匹配到消息的兜底 -->
            <el-empty v-else description="暂无关联消息" :image-size="80" />

            <!-- 关闭按钮 -->
            <div style="margin-top: 16px; text-align: right">
                <el-button @click="closeNodeDetail">关闭</el-button>
            </div>
        </div>
    </el-drawer>

    <!-- ========== ⭐ 历史抽屉 ========== -->
    <el-drawer v-model="historyDrawerOpen" title="📜 历史讨论" direction="rtl" size="80%" @close="closeHistoryDrawer"
        :destroy-on-close="false">
        <div class="history-layout">
            <!-- 左:历史列表 -->
            <div class="history-list">
                <div v-if="historyLoading" class="history-loading">
                    <el-icon class="is-loading"><el-icon-loading /></el-icon> 加载中…
                </div>
                <el-empty v-else-if="historyList.length === 0" description="还没有历史" :image-size="80" />
                <div v-else class="history-items">
                    <div v-for="item in historyList" :key="item.id" class="history-item"
                        :class="{ active: currentHistoryId === item.id }" @click="loadHistoryDetail(item.id)">
                        <div class="history-item-topic">{{ item.topic }}</div>
                        <div class="history-item-meta">
                            <el-tag
                                :type="item.status === 'done' ? 'success' : item.status === 'error' ? 'danger' : 'info'"
                                size="small" effect="plain">
                                {{ item.status }}
                            </el-tag>
                            <span class="history-item-leader">☁️ {{ item.leaderModel }}</span>
                            <span class="history-item-time">{{ formatHistoryTime(item.createdAt) }}</span>
                        </div>
                    </div>
                </div>
            </div>

            <!-- 右:详情 -->
            <div class="history-detail">
                <el-empty v-if="!currentHistoryId" description="← 选一条历史查看" :image-size="100" />
                <div v-else-if="historyDetailLoading" class="history-loading">
                    <el-icon class="is-loading"><el-icon-loading /></el-icon> 加载详情中…
                </div>
                <template v-else-if="historyMessages.length > 0">
                    <!-- Worker 卡片(复用视图) -->
                    <div v-if="historyWorkerCards.length > 0" class="worker-grid">
                        <el-card v-for="msg in historyWorkerCards" :key="msg.id" class="worker-card" shadow="hover">
                            <template #header>
                                <div class="worker-card-header">
                                    <span class="worker-avatar">{{ workerAvatar(extractWorkerName(msg.speakerName))
                                        }}</span>
                                    <span class="worker-name">{{ extractWorkerName(msg.speakerName) }}</span>
                                    <el-tag v-if="msg.workerModel" :type="workerTagType(msg.workerProvider)"
                                        size="small" effect="light" round>
                                        {{ msg.workerProvider === 'cloud' ? '☁️' : '🟢' }} {{ msg.workerModel }}
                                    </el-tag>
                                </div>
                            </template>
                            <div v-if="msg.subtaskDesc" class="worker-subtask">
                                <span class="subtask-label">📌 子任务</span>
                                {{ msg.subtaskDesc }}
                            </div>
                            <div class="worker-content">{{ msg.content }}</div>
                        </el-card>
                    </div>
                    <!-- 其他气泡 -->
                    <div v-for="msg in historyNonWorkerMessages" :key="msg.id" class="message"
                        :class="{ 'message-user': msg.role === 'user' }">
                        <div class="avatar">{{ avatarForKind(msg.kind) }}</div>
                        <div class="bubble">
                            <div class="meta">{{ msg.speakerName }} · {{ new Date(msg.timestamp).toLocaleTimeString() }}
                            </div>
                            <div class="content">{{ msg.content }}</div>
                        </div>
                    </div>
                </template>
            </div>
        </div>
    </el-drawer>
</template>

<style scoped>
.discussion {
    display: flex;
    flex-direction: column;
    height: calc(100vh - 120px);
    background: #fff;
    border-radius: 8px;
    overflow: hidden;
}

/* ⭐ 可视化 DAG 容器 */
.flow-container {
    flex-shrink: 0;
    height: 400px;
    border-bottom: 1px solid #ebeef5;
    background: #fafbfc;
}

.config-bar {
    padding: 12px 16px;
    border-bottom: 1px solid #ebeef5;
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
    background: #f5f7fa;
}

.bar-label {
    font-size: 13px;
    color: #909399;
    font-weight: 500;
    white-space: nowrap;
}

.messages {
    flex: 1;
    overflow-y: auto;
    padding: 16px;
    background: #fafafa;
}

.message {
    display: flex;
    gap: 12px;
    margin-bottom: 16px;
}

.message-user {
    flex-direction: row-reverse;
}

.avatar {
    width: 40px;
    height: 40px;
    border-radius: 50%;
    background: #fff;
    border: 1px solid #ebeef5;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 22px;
    flex-shrink: 0;
}

.bubble {
    max-width: 75%;
    background: #fff;
    border: 1px solid #ebeef5;
    border-radius: 8px;
    padding: 10px 14px;
}

.message-user .bubble {
    background: #ecf5ff;
}

.meta {
    font-size: 12px;
    color: #909399;
    margin-bottom: 4px;
}

.content {
    font-size: 14px;
    line-height: 1.6;
    white-space: pre-wrap;
}

.input-area {
    padding: 16px;
    border-top: 1px solid #ebeef5;
    background: #fff;
}

.actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 8px;
}

/* ========== ⭐ Worker 卡片网格 ========== */
.worker-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
    gap: 12px;
    margin-bottom: 16px;
}

.worker-card {
    border-radius: 8px;
}

.worker-card :deep(.el-card__header) {
    padding: 10px 14px;
    background: #f5f7fa;
}

.worker-card-header {
    display: flex;
    align-items: center;
    gap: 8px;
}

.worker-avatar {
    font-size: 22px;
}

.worker-name {
    font-weight: 600;
    font-size: 14px;
    flex: 1;
}

.worker-tag-local {
    --el-tag-bg-color: #f0f9eb;
    --el-tag-border-color: #e1f3d8;
    --el-tag-text-color: #67c23a;
}

.worker-tag-cloud {
    --el-tag-bg-color: #ecf5ff;
    --el-tag-border-color: #d9ecff;
    --el-tag-text-color: #409eff;
}

.worker-subtask {
    font-size: 12px;
    color: #606266;
    background: #fafafa;
    padding: 8px 12px;
    border-left: 3px solid #409eff;
    margin-bottom: 10px;
    border-radius: 4px;
    line-height: 1.5;
}

.subtask-label {
    display: inline-block;
    font-size: 11px;
    color: #909399;
    background: #fff;
    padding: 1px 6px;
    border-radius: 3px;
    margin-right: 6px;
    border: 1px solid #ebeef5;
}

.worker-content {
    font-size: 14px;
    line-height: 1.6;
    white-space: pre-wrap;
    max-height: 300px;
    overflow-y: auto;
}

/* ========== ⭐ 流程图节点详情 ========== */
.node-detail {
    padding: 0 4px;
}

.detail-section-title {
    font-size: 14px;
    font-weight: 600;
    color: #303133;
    margin-bottom: 8px;
}

.detail-meta {
    display: flex;
    gap: 6px;
    font-size: 12px;
    color: #909399;
    margin-bottom: 8px;
}

.detail-content {
    background: #fafafa;
    border: 1px solid #ebeef5;
    border-radius: 6px;
    padding: 12px 14px;
    font-size: 14px;
    line-height: 1.7;
    white-space: pre-wrap;
    word-break: break-word;
    color: #303133;
    max-height: 480px;
    overflow-y: auto;
}

/* ========== ⭐ 历史抽屉 ========== */
.history-layout {
    display: flex;
    height: 100%;
    gap: 16px;
}

.history-list {
    width: 320px;
    flex-shrink: 0;
    border-right: 1px solid #ebeef5;
    overflow-y: auto;
    padding-right: 12px;
}

.history-loading {
    text-align: center;
    color: #909399;
    padding: 40px 0;
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
}

.history-items {
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.history-item {
    padding: 12px;
    border: 1px solid #ebeef5;
    border-radius: 6px;
    cursor: pointer;
    transition: all 0.2s;
    background: #fff;
}

.history-item:hover {
    border-color: #409eff;
    box-shadow: 0 2px 8px rgba(64, 158, 255, 0.1);
}

.history-item.active {
    border-color: #409eff;
    background: #ecf5ff;
}

.history-item-topic {
    font-size: 14px;
    font-weight: 500;
    color: #303133;
    margin-bottom: 6px;
    overflow: hidden;
    text-overflow: ellipsis;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    line-height: 1.4;
}

.history-item-meta {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 12px;
    color: #909399;
    flex-wrap: wrap;
}

.history-item-leader {
    color: #409eff;
}

.history-item-time {
    margin-left: auto;
}

.history-detail {
    flex: 1;
    overflow-y: auto;
    padding: 0 8px;
    background: #fafafa;
    border-radius: 6px;
    padding: 16px;
}

.history-detail :deep(.el-empty) {
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-direction: column;
}
</style>