<script setup lang="ts">
/**
 * ⭐ 多 Agent 执行可视化 DAG
 *
 * 数据来源:SSE 事件(通过 props.events 传入)
 * 渲染:vue-flow 节点 + 连线
 *
 * 节点状态:
 *   - pending  灰色,等待
 *   - running  蓝色 + pulse 动画
 *   - done     绿色 ✓
 *   - error    红色 ✗
 *   - timeout  黄色 ⚠
 */
import { ref, watch, nextTick } from 'vue'
import { VueFlow, useVueFlow, Position, type Node, type Edge } from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import dagre from '@dagrejs/dagre'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'
import '@vue-flow/controls/dist/style.css'

// 节点状态类型
type NodeStatus = 'pending' | 'running' | 'done' | 'error' | 'timeout'

interface FlowNodeData {
    label: string
    /** ⭐ Worker 节点的原始名(独立字段,不用从 label 字符串抠) */
    workerName?: string
    sub?: string       // 副标题(模型名/状态)
    status: NodeStatus
    kind: string       // 原始 SSE kind
    [key: string]: unknown
}

/** vue-flow 的 Node.data 默认是可选的；本项目节点一定有 data，收窄类型省去到处判空 */
type FlowNode = Node<FlowNodeData> & { data: FlowNodeData }

const props = defineProps<{
    /** SSE 事件流(全量,从 kind=start 到 done) */
    events: Array<{ kind: string; data: any; speakerName?: string; workerName?: string; workerModel?: string; subtaskDesc?: string; timestamp: number }>
    /** 当前 Leader 模型名(显示用) */
    leaderModel?: string
}>()

const emit = defineEmits<{
    /** 节点点击(后续可以弹出详情) */
    (e: 'node-click', node: Node): void
}>()

const { fitView } = useVueFlow()

// ========== ⭐ 节点/边数据(响应式) ==========
const nodes = ref<FlowNode[]>([])
const edges = ref<Edge[]>([])

/**
 * 状态色 + emoji 映射
 */
const STATUS_STYLE: Record<NodeStatus, { bg: string; border: string; emoji: string }> = {
    pending: { bg: '#f5f7fa', border: '#dcdfe6', emoji: '⏳' },
    running: { bg: '#ecf5ff', border: '#409eff', emoji: '🔄' },
    done: { bg: '#f0f9eb', border: '#67c23a', emoji: '✅' },
    error: { bg: '#fef0f0', border: '#f56c6c', emoji: '❌' },
    timeout: { bg: '#fdf6ec', border: '#e6a23c', emoji: '⚠️' },
}

/**
 * ⭐ 核心:把 events 数组增量渲染成 vue-flow 图
 *
 * 算法:
 *   1. 先建好 4 个固定节点(开始 / Leader-拆任务 / Leader-汇总 / 完成)
 *   2. 监听 worker_start 动态加 Worker 节点 + 边
 *   3. 监听 worker_done 改 Worker 状态
 *   4. 监听 final_answer 改 Leader-汇总状态
 *   5. 监听 done 改 完成 状态
 */
function rebuildFromEvents() {
    const newNodes: FlowNode[] = []
    const newEdges: Edge[] = []

    // === 固定 4 节点 ===
    newNodes.push({
        id: 'start',
        type: 'default',
        position: { x: 0, y: 0 },
        data: { label: '🚀 开始', sub: props.leaderModel || '', status: 'done', kind: 'start' },
        sourcePosition: Position.Bottom,
        targetPosition: Position.Top,
    })

    newNodes.push({
        id: 'leader-plan',
        type: 'default',
        position: { x: 0, y: 0 },
        data: { label: '🎯 Leader 拆任务', sub: props.leaderModel || '云端模型', status: 'pending', kind: 'plan_done' },
        sourcePosition: Position.Bottom,
        targetPosition: Position.Top,
    })

    newNodes.push({
        id: 'leader-summary',
        type: 'default',
        position: { x: 0, y: 0 },
        data: { label: '📋 Leader 汇总', sub: props.leaderModel || '云端模型', status: 'pending', kind: 'final_answer' },
        sourcePosition: Position.Bottom,
        targetPosition: Position.Top,
    })

    newNodes.push({
        id: 'done',
        type: 'default',
        position: { x: 0, y: 0 },
        data: { label: '🏁 完成', sub: '', status: 'pending', kind: 'done' },
        sourcePosition: Position.Bottom,
        targetPosition: Position.Top,
    })

    // === 固定 4 条边(连线) ===
    newEdges.push({ id: 'e-start-plan', source: 'start', target: 'leader-plan', animated: false })
    newEdges.push({ id: 'e-plan-summary', source: 'leader-plan', target: 'leader-summary', animated: false })
    newEdges.push({ id: 'e-summary-done', source: 'leader-summary', target: 'done', animated: false })

    // === 累计 worker 节点(根据 worker_start 动态加) ===
    const workerIds: string[] = []
    let planDone = false
    let workerCounter = 0  // ⭐ 自增 id 后缀,避免同 timestamp 冲突

    for (const ev of props.events) {
        switch (ev.kind) {
            case 'plan_done': {
                planDone = true
                const planNode = newNodes.find(n => n.id === 'leader-plan')
                if (planNode) planNode.data.status = 'done'
                const edge = newEdges.find(e => e.id === 'e-start-plan')
                if (edge) edge.animated = false
                break
            }
            case 'worker_start': {
                if (!planDone) break
                // ⭐ 改用自增计数器 — Date.now() 毫秒级,3 个 worker 几乎同 timestamp 会撞 id
                const workerId = `worker-${++workerCounter}`
                if (workerIds.includes(workerId)) break
                workerIds.push(workerId)
                newNodes.push({
                    id: workerId,
                    type: 'default',
                    position: { x: 0, y: 0 },
                    data: {
                        label: `${ev.workerName || 'Worker'} ${STATUS_STYLE.running.emoji}`,
                        workerName: ev.workerName || 'Worker',  // ⭐ 独立字段
                        sub: ev.workerModel || '',
                        status: 'running',
                        kind: 'worker_start',
                    },
                    sourcePosition: Position.Bottom,
                    targetPosition: Position.Top,
                })
                newEdges.push({
                    id: `e-plan-${workerId}`,
                    source: 'leader-plan',
                    target: workerId,
                    animated: true,
                })
                newEdges.push({
                    id: `e-${workerId}-summary`,
                    source: workerId,
                    target: 'leader-summary',
                    animated: false,
                })
                break
            }
            case 'worker_done': {
                // ⭐ 找同名 Worker 节点更新状态(用独立 workerName 字段匹配,不再抠 label 字符串)
                const name = ev.workerName || ev.data?.workerName
                const targetWorker = [...newNodes].reverse().find(n =>
                    n.id.startsWith('worker-') && n.data.workerName === name
                )
                if (targetWorker) {
                    const content = ev.data?.content || ''
                    if (content.includes('[Worker 执行超时')) targetWorker.data.status = 'timeout'
                    else if (content.includes('[Worker 失败') || content.includes('[Worker 异常')) targetWorker.data.status = 'error'
                    else targetWorker.data.status = 'done'
                    targetWorker.data.label = `${name || 'Worker'} ${STATUS_STYLE[targetWorker.data.status].emoji}`
                }
                break
            }
            case 'final_answer': {
                const sumNode = newNodes.find(n => n.id === 'leader-summary')
                if (sumNode) sumNode.data.status = 'done'
                const edge = newEdges.find(e => e.id === 'e-summary-done')
                if (edge) edge.animated = true
                break
            }
            case 'done': {
                const doneNode = newNodes.find(n => n.id === 'done')
                if (doneNode) {
                    doneNode.data.status = 'done'
                    doneNode.data.sub = ev.data?.elapsedMs
                        ? `${(ev.data.elapsedMs / 1000).toFixed(1)}s` : ''
                }
                const edge = newEdges.find(e => e.id === 'e-summary-done')
                if (edge) edge.animated = false
                break
            }
            case 'error': {
                // ⭐ 顶层错误:start/plan 阶段挂了
                const startNode = newNodes.find(n => n.id === 'start')
                const planNode = newNodes.find(n => n.id === 'leader-plan')
                if (planNode?.data.status === 'pending') planNode.data.status = 'error'
                else if (startNode?.data.status === 'done') {
                    const doneNode = newNodes.find(n => n.id === 'done')
                    if (doneNode) doneNode.data.status = 'error'
                }
                break
            }
        }
    }

    // 如果 plan_done 还没来,Leader-plan 标 running
    if (!planDone && props.events.length > 0) {
        const planNode = newNodes.find(n => n.id === 'leader-plan')
        if (planNode && props.events.some(e => e.kind === 'phase' || e.kind === 'start')) {
            planNode.data.status = 'running'
            const edge = newEdges.find(e => e.id === 'e-start-plan')
            if (edge) edge.animated = true
        }
    }

    // ⭐ 应用样式 + 初始 position(避免初始 0,0 堆叠)
    // 4 个固定节点的初始位置:dagre 算之前先放个粗略位置
    const fixedLayout = {
        start: { x: 400, y: 0 },
        'leader-plan': { x: 400, y: 100 },
        'leader-summary': { x: 400, y: 300 },
        done: { x: 400, y: 400 },
    }
    let workerY = 200
    let workerX = 100
    newNodes.forEach(n => {
        const style = STATUS_STYLE[n.data.status]
        const isFixed = ['start', 'leader-plan', 'leader-summary', 'done'].includes(n.id)
        n.style = {
            background: style.bg,
            border: `2px solid ${style.border}`,
            borderRadius: '8px',
            padding: '10px 16px',
            fontSize: '13px',
            fontWeight: isFixed ? 600 : 500,
            minWidth: '140px',
            textAlign: 'center' as const,
            boxShadow: isFixed
                ? `0 2px 8px rgba(0,0,0,0.15), inset 0 0 0 1px ${style.border}30`
                : (n.data.status === 'running'
                    ? `0 0 0 4px ${style.border}40`
                    : '0 1px 3px rgba(0,0,0,0.1)'),
            transition: 'all 0.3s',
        }
        // 自定义 label(支持 sub 副标题)
        n.label = n.data.sub
            ? `${n.data.label}\n${n.data.sub}`
            : n.data.label
        // ⭐ 初始 position:固定节点用 fixedLayout,worker 节点先横铺,dagre 后会覆盖
        if (isFixed) {
            n.position = fixedLayout[n.id as keyof typeof fixedLayout] || { x: 0, y: 0 }
        } else {
            n.position = { x: workerX, y: workerY }
            workerX += 200
        }
    })

    nodes.value = newNodes
    edges.value = newEdges

    // ⭐ 自动布局(dagre) + 适应视图
    // 不用嵌套 setTimeout,VueFlow 在 mounted/update 后会自动响应
    nextTick(() => {
        layoutWithDagre()
        try {
            fitView({ padding: 0.2, duration: 300, includeHiddenNodes: true })
        } catch (e) {
            console.warn('[DiscussionFlow] fitView failed:', e)
        }
    })
}

/**
 * ⭐ dagre 自动布局 — 节点按层级摆好
 */
function layoutWithDagre() {
    if (!nodes.value.length) return
    const g = new dagre.graphlib.Graph()
    g.setDefaultEdgeLabel(() => ({}))
    g.setGraph({ rankdir: 'TB', nodesep: 60, ranksep: 80 })

    nodes.value.forEach(n => g.setNode(n.id, { width: 180, height: 70 }))
    edges.value.forEach(e => g.setEdge(e.source, e.target))

    try {
        dagre.layout(g)
    } catch (e) {
        console.warn('[DiscussionFlow] dagre 布局失败,用手动布局兜底', e)
        manualLayout()
        return
    }

    nodes.value.forEach(n => {
        const pos = g.node(n.id)
        if (pos) {
            n.position = {
                x: pos.x - 90,
                y: pos.y - 35,
            }
        } else {
            // 兜底:节点没在 dagre 图里(可能没边连上),随便放个位置
            n.position = { x: 0, y: 0 }
        }
    })
}

/**
 * ⭐ 兜底:手动固定布局 (dagre 不可用时)
 */
function manualLayout() {
    const layers: Record<string, number> = {
        start: 0,
        'leader-plan': 1,
        'leader-summary': 3,
        done: 4,
    }
    const ys = [0, 100, 200, 300, 400]
    nodes.value.forEach((n, idx) => {
        const layer = layers[n.id] ?? 2
        const xOffset = n.id.startsWith('worker-')
            ? (idx % 3 - 1) * 220
            : 0
        n.position = { x: 200 + xOffset, y: ys[layer] || (200 + idx * 100) }
    })
}

/**
 * 监听 events 变化 → 重建图
 */
watch(() => props.events, () => {
    rebuildFromEvents()
}, { deep: true, immediate: true })

/** 节点点击 - 当前只是 emit,后续可以接详情弹窗 */
function onNodeClick(event: any) {
    const node: Node | undefined = event?.node || event
    if (node) emit('node-click', node)
}

// 暴露 fitView 给外部
defineExpose({ fitView })
</script>

<template>
    <div class="discussion-flow">
        <VueFlow :nodes="nodes" :edges="edges" :min-zoom="0.3" :max-zoom="2" :nodes-draggable="false"
            :nodes-connectable="false" :elements-selectable="true" @node-click="onNodeClick">
            <Background pattern-color="#e4e7ed" :gap="20" />
            <Controls />
        </VueFlow>

        <!-- ⭐ 图例 -->
        <div class="flow-legend">
            <div class="legend-title">节点状态</div>
            <div v-for="(s, k) in STATUS_STYLE" :key="k" class="legend-item">
                <span class="legend-dot" :style="{ background: s.bg, borderColor: s.border }"></span>
                <span class="legend-label">{{ s.emoji }} {{ k }}</span>
            </div>
        </div>

        <!-- 节点状态统计 -->
        <div class="flow-stats">
            <div class="stat">
                <span class="stat-label">Worker 总数</span>
                <span class="stat-value">{{nodes.filter(n => n.id.startsWith('worker-')).length}}</span>
            </div>
            <div class="stat">
                <span class="stat-label">已完成</span>
                <span class="stat-value success">{{nodes.filter(n => n.id.startsWith('worker-') && n.data.status ===
                    'done').length}}</span>
            </div>
            <div class="stat">
                <span class="stat-label">失败</span>
                <span class="stat-value error">{{nodes.filter(n => n.id.startsWith('worker-') && n.data.status ===
                    'error').length}}</span>
            </div>
        </div>
    </div>
</template>

<style scoped>
.discussion-flow {
    width: 100%;
    height: 100%;
    position: relative;
    background: #fafbfc;
    border-radius: 6px;
}

.discussion-flow :deep(.vue-flow__node) {
    /* 节点基础样式 */
}

.discussion-flow :deep(.vue-flow__node-default) {
    /* 让节点显示多行(label + sub) */
    white-space: pre-line;
    line-height: 1.4;
}

.discussion-flow :deep(.vue-flow__edge-path) {
    stroke-width: 2;
}

.discussion-flow :deep(.vue-flow__edge.selected .vue-flow__edge-path) {
    stroke: #409eff;
}

/* ========== ⭐ 图例 ========== */
.flow-legend {
    position: absolute;
    top: 12px;
    right: 12px;
    background: #fff;
    border: 1px solid #ebeef5;
    border-radius: 6px;
    padding: 10px 12px;
    font-size: 12px;
    z-index: 10;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.06);
}

.legend-title {
    font-weight: 600;
    color: #303133;
    margin-bottom: 6px;
}

.legend-item {
    display: flex;
    align-items: center;
    gap: 6px;
    margin: 3px 0;
    color: #606266;
}

.legend-dot {
    width: 14px;
    height: 14px;
    border-radius: 4px;
    border: 2px solid;
}

/* ========== ⭐ 统计卡片 ========== */
.flow-stats {
    position: absolute;
    top: 12px;
    left: 12px;
    display: flex;
    gap: 8px;
    z-index: 10;
}

.stat {
    background: #fff;
    border: 1px solid #ebeef5;
    border-radius: 6px;
    padding: 8px 12px;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.06);
    min-width: 80px;
}

.stat-label {
    display: block;
    font-size: 11px;
    color: #909399;
    margin-bottom: 2px;
}

.stat-value {
    display: block;
    font-size: 18px;
    font-weight: 600;
    color: #303133;
}

.stat-value.success {
    color: #67c23a;
}

.stat-value.error {
    color: #f56c6c;
}

/* ⭐ 节点 running 时 pulse 动画 - 改用 style 内联 box-shadow 实现 */
@keyframes pulse {

    0%,
    100% {
        transform: scale(1);
    }

    50% {
        transform: scale(1.03);
    }
}
</style>
