<template>
    <div class="model-state-page">
        <!-- ⭐ Leader 配置卡片 -->
        <dashboard-card title="🎯 当前 Leader" shadow="hover" class="leader-card">
            <template #actions>
                <el-tag v-if="currentLeader" type="primary" size="small" effect="dark" round>
                    ☁️ {{ currentLeader.model }}
                </el-tag>
                <el-tag v-else type="warning" size="small" effect="plain">
                    未设置
                </el-tag>
            </template>
            <el-descriptions v-if="currentLeader" :column="1" size="small" border>
                <el-descriptions-item label="Worker 名">
                    {{ currentLeader.name }}
                </el-descriptions-item>
                <el-descriptions-item label="绑定模型">
                    <el-tag size="small" type="warning">{{ currentLeader.model }}</el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="系统提示词">
                    <span style="color:#909399; font-size:12px">
                        {{ leaderSystemPromptPreview }}
                    </span>
                </el-descriptions-item>
                <el-descriptions-item label="来源">
                    ☁️ 云端 API(强制)
                </el-descriptions-item>
            </el-descriptions>
            <el-empty v-else description="还没设 Leader,去下面的模型列表点 '设为 Leader' (仅云端模型可作 Leader)"
                :image-size="80" />
        </dashboard-card>

        <!-- 上半部分：Ollama 状态 + 本地模型列表 -->
        <div class="top-section">
            <!-- Ollama 状态卡片 -->
            <dashboard-card title="Ollama 状态">
                <template #actions>
                    <el-tag :type="ollamaStatus.running ? 'success' : 'danger'" size="small">
                        {{ ollamaStatus.running ? '运行中' : '未运行' }}
                    </el-tag>
                </template>

                <el-descriptions :column="1" size="small" border>
                    <el-descriptions-item label="服务地址">
                        http://localhost:8080
                    </el-descriptions-item>
                    <el-descriptions-item label="版本">
                        {{ ollamaStatus.version || '—' }}
                    </el-descriptions-item>
                    <el-descriptions-item label="已加载模型数">
                        {{ ollamaStatus.loadedCount }}
                    </el-descriptions-item>
                </el-descriptions>
            </dashboard-card>
            <!-- 本地模型列表卡片 -->
            <dashboard-card title="本地模型列表" :loading="loading">
                <template #actions>
                </template>
                <el-table :data="models" stripe style="width: 100%" empty-text="暂无模型">
                    <el-table-column prop="name" label="名称" min-width="160" />
                    <el-table-column label="操作" width="120">
                        <template #default="{ row }">
                            <el-button type="danger" size="small" link @click="handleRemove(row)">
                                删除
                            </el-button>
                        </template>
                    </el-table-column>
                </el-table>
            </dashboard-card>
            <!-- 在线模型卡片 -->
            <dashboard-card title="在线模型" shadow="hover">
                <template #actions>
                    <el-button type="primary" size="small" @click="handleOnLineAddRole">设置</el-button>
                </template>
                <el-table :data="onlineModels" stripe style="width: 100%" empty-text="暂无模型">
                    <el-table-column prop="model" label="模型名称" min-width="160" />
                    <el-table-column label="操作" width="120">
                        <template #default="{ row }">
                            <span @click.stop="handleRemoveOnlineModel(row)" style="cursor:pointer;color:#f56c6c;">
                                删除
                            </span>
                        </template>
                    </el-table-column>
                </el-table>
            </dashboard-card>
        </div>
        <dashboard-card title="模型列表" shadow="hover" class="role-list-card">
            <template #actions>
                <el-radio-group v-model="providerFilter" size="small">
                    <el-radio-button value="all">全部</el-radio-button>
                    <el-radio-button value="local">本地</el-radio-button>
                    <el-radio-button value="cloud">在线</el-radio-button>
                </el-radio-group>
                <el-button type="primary" size="small" @click="handleAddRole()">新增 Worker</el-button>
            </template>

            <el-table :data="filteredWorkers" stripe>
                <el-table-column prop="name" label="Worker 名称" width="180">
                    <template #default="{ row }">
                        <span style="font-weight: 600">{{ row.name }}</span>
                        <!-- ⭐ 当前 Leader 行加角标 -->
                        <el-tag v-if="row.isLeader === 1" type="danger" size="small" effect="dark" round
                            style="margin-left: 8px">
                            🎯 当前 Leader
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column prop="model" label="绑定模型" width="200">
                    <template #default="{ row }">
                        <el-tag size="small" :type="row.provider === 'local' ? 'success' : 'warning'">
                            {{ row.provider === 'local' ? '本地' : '在线' }} · {{ row.model }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" width="180" fixed="right">
                    <template #default="{ row }">
                        <!-- ⭐ 当前 Leader 行:只显示已选 + 删除 -->
                        <template v-if="row.isLeader === 1">
                            <el-button size="small" link type="primary" disabled>已是 Leader</el-button>
                            <el-button size="small" link type="danger" @click="handleDeleteWorker(row)">
                                删除
                            </el-button>
                        </template>
                        <!-- ⭐ 非 Leader 行:可设为 Leader + 删除 -->
                        <template v-else>
                            <el-button size="small" link type="primary"
                                :disabled="row.provider !== 'cloud'" @click="handleSetLeader(row)">
                                设为 Leader
                            </el-button>
                            <el-button size="small" link type="danger" @click="handleDeleteWorker(row)">
                                删除
                            </el-button>
                        </template>
                    </template>
                </el-table-column>
            </el-table>
        </dashboard-card>

            <!-- 编辑对话框 — ⭐ 暂不开放,保留代码但禁用入口(下面 handleEdit 改成 noop) -->
            <el-dialog v-model="dialogVisible" title="新增 Worker" width="500px">
                <el-form v-if="editingRole" label-width="80px">
                    <el-form-item label="名称">
                        <el-input v-model="editingRole.name" placeholder="如 Researcher / Coder" />
                    </el-form-item>
                    <el-form-item label="模型来源">
                        <el-radio-group v-model="editingRole.provider">
                            <el-radio value="local">本地 Ollama</el-radio>
                            <el-radio value="cloud">在线 云端</el-radio>
                        </el-radio-group>
                    </el-form-item>
                    <el-form-item label="绑定模型">
                        <Popover v-model="editingRole.model" :options="modelOptionsFor(editingRole.provider)"
                            value-key="name" label-key="name" placeholder="选择模型" />
                    </el-form-item>
                    <!-- ⭐ 不再让人配 systemPrompt — 靠 Leader 拆任务时的指令 -->
                    <el-form-item>
                        <el-text type="info" size="small">
                            Worker 人设由 Leader 拆任务时指定,这里无需配置
                        </el-text>
                    </el-form-item>
                </el-form>
                <template #footer>
                    <el-button @click="dialogVisible = false">取消</el-button>
                    <el-button type="primary" @click="handleSave()">保存</el-button>
                </template>
            </el-dialog>
    </div>
</template>

<script lang="ts" setup>
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ollamaHealth, deleteModel } from '@/api/index'
import { listWorkers, createWorker, updateWorker, deleteWorker, getLeader, setLeader as apiSetLeader } from '@/api/worker'
import type { Worker } from '@/types/worker'
import DashboardCard from '@/component/dashboardCard.vue'
import Popover from '@/component/popover.vue'

const router = useRouter()

/** ⭐ 仪表板 mount 时拉数据(本地模型 + 云端配置) */
onMounted(async () => {
    // 旧 fetchWorkers / loadStatus 仍保留
    await loadStatus()
    await fetchLeader()
    await fetchWorkers()
})

interface CloudConfig {
    id: number
    provider: 'openai' | 'anthropic' | 'minimax'
    model: string
    // 云端密钥由服务端配置，前端只保存模型名用于下拉
}
interface OllamaStatusData {
    running: boolean
    version: string
    loadedCount: number
}

interface LocalModel {
    name: string
}
interface onlineModels {
    id: string
    model: string
}
const loading = ref(false)

const ollamaStatus = reactive<OllamaStatusData>({
    running: false,
    version: '',
    loadedCount: 0,
})

interface WorkerDraft {
    id: number | null
    name: string
    systemPrompt: string
    model: string
    provider: 'local' | 'cloud'
}

// 编辑用的本地 draft,id 用 number|null 跟 Worker 对齐
type EditingDraft = WorkerDraft

const editingRole = ref<EditingDraft | null>(null)
const dialogVisible = ref(false)
const providerFilter = ref<'all' | 'local' | 'cloud'>('all')

/** ⭐ Leader 系统提示词预览(对应后端 LEADER_PLAN_PROMPT,只读不可编辑) */
const leaderSystemPromptPreview = `你是 Leader。用户给了你一个任务,把话题拆成 1-N 个独立子任务,并分配给 Worker。
要求:子任务 assignTo 必须使用 Worker 列表里的完整模型名(如 qwen2.5:7b)。
输出严格 JSON 格式。`

// ⭐ 暂不开放编辑入口(用户决定先不暴露),保留函数不调用即可
const handleEdit = (_role: Worker) => {
    ElMessage.info('系统提示词编辑暂未开放,所有 Worker 使用统一的 Leader 风格')
    /* 原逻辑保留 — 以后想开放时恢复:
    editingRole.value = { ... }
    dialogVisible.value = true
    */
}
const models = ref<LocalModel[]>([])

async function loadStatus() {
    try {
        const res = await ollamaHealth()
        const ollamaData = res.data.data
        ollamaStatus.version = ollamaData.version
        ollamaStatus.loadedCount = ollamaData.loadedCount
        ollamaStatus.running = ollamaData.running
        models.value = ollamaData.models.map((m: LocalModel) => ({ name: m }))
        console.log(res)
    } catch (e: any) {
        ElMessage.error(e?.message || '获取Ollama状态失败')
    }
}


// ⭐ Worker 列表 - 从后端 SQLite 拉,不再用 localStorage
const roles = ref<Worker[]>([])

// ⭐ 当前 Leader(全局唯一,从后端读)
const currentLeader = ref<Worker | null>(null)

async function fetchLeader() {
    try {
        const res = await getLeader()
        currentLeader.value = res.data?.data ?? null
    } catch (e) {
        console.error('拉取 Leader 失败', e)
        currentLeader.value = null
    }
}

async function handleSetLeader(row: Worker) {
    if (row.id == null) return
    if (row.provider !== 'cloud') {
        ElMessage.warning('Leader 必须是云端模型(强制云端以保证任务规划质量)')
        return
    }
    try {
        await ElMessageBox.confirm(
            `确定将 "${row.name} (${row.model})" 设为 Leader？`,
            '切换 Leader',
            { type: 'warning' }
        )
        await apiSetLeader(row.id)
        ElMessage.success(`已切换 Leader 为 ${row.name}`)
        // 刷新两个数据源
        await Promise.all([fetchLeader(), fetchWorkers()])
    } catch (e: any) {
        if (e !== 'cancel') {
            console.error('切换 Leader 失败', e)
            ElMessage.error(e?.message || '切换 Leader 失败')
        }
    }
}

async function fetchWorkers() {
    try {
        const res = await listWorkers()
        roles.value = res.data.data || []
    } catch (e: any) {
        console.error('拉取 Worker 列表失败', e)
        ElMessage.error(e?.message || '拉取 Worker 列表失败')
    }
}

async function handleSave() {
    if (!editingRole.value) return
    const draft = editingRole.value
    // 校验
    if (!draft.name?.trim()) {
        ElMessage.error('请填写 Worker 名称')
        return
    }
    if (!draft.model?.trim()) {
        ElMessage.error('请选择绑定模型')
        return
    }
    // ⭐ 不校验 systemPrompt — Worker 人设由 Leader 拆任务时指定
    try {
        // ⭐ systemPrompt 不让用户配 — Worker 靠 Leader 拆任务时的指令工作
        const payload = {
            name: draft.name,
            systemPrompt: '',
            model: draft.model,
            provider: draft.provider,
        }
        if (draft.id == null) {
            const res = await createWorker(payload)
            roles.value.push(res.data.data)
            ElMessage.success(`已新增 ${draft.name}`)
        } else {
            const res = await updateWorker(draft.id, payload)
            const i = roles.value.findIndex(r => r.id === draft.id)
            if (i >= 0) roles.value[i] = res.data.data
            ElMessage.success(`已更新 ${draft.name}`)
        }
        dialogVisible.value = false
    } catch (e: any) {
        console.error('保存 Worker 失败', e)
        ElMessage.error(e?.message || '保存 Worker 失败')
    }
}

async function handleDeleteWorker(role: Worker) {
    if (role.id == null) return
    try {
        await ElMessageBox.confirm(
            `确定删除 Worker ${role.name}？`,
            '提示',
            { type: 'warning' }
        )
        await deleteWorker(role.id)
        roles.value = roles.value.filter(r => r.id !== role.id)
        ElMessage.success(`已删除 ${role.name}`)
    } catch (e: any) {
        if (e !== 'cancel') {
            console.error(e)
            ElMessage.error(e?.message || '删除 Worker 失败')
        }
    }
}

const handleAddRole = async () => {
    try {
        editingRole.value = {
            id: null,
            name: '',
            systemPrompt: '',
            model: '',
            provider: 'local', // 默认本地
        }
        dialogVisible.value = true
    } catch (e: any) {
        console.error(e)
        ElMessage.error(e?.message || '打开新增 Worker 失败')
    }
}
const handleOnLineAddRole = () => {
    router.push({ name: 'settings' })
}

// 删除在线模型：弹窗确认 → 同步删 localStorage（云端只是配置，不调后端接口）
const handleRemoveOnlineModel = async (row: onlineModels) => {
    try {
        await ElMessageBox.confirm(
            `确定删除在线模型 ${row.model}？`,
            '提示',
            { type: 'warning' }
        )
        // 从内存里移除
        onlineModels.value = onlineModels.value.filter((m) => m.id !== row.id)
        // 同步写回 localStorage（去掉这一条 cloudConfig）
        try {
            const raw = localStorage.getItem('app-config')
            if (raw) {
                const appConfig = JSON.parse(raw)
                if (Array.isArray(appConfig.cloudConfigs)) {
                    appConfig.cloudConfigs = appConfig.cloudConfigs.filter(
                        (c: CloudConfig) => c.id !== Number(row.id)
                    )
                    localStorage.setItem('app-config', JSON.stringify(appConfig))
                }
            }
        } catch (e) {
            console.error('同步 localStorage 失败', e)
        }
        ElMessage.success(`已删除 ${row.model}`)
    } catch {
        /* 用户取消 */
    }
}

// 删除本地模型：弹窗确认 → 调 deleteModel 接口 → 刷新本地列表
const handleRemove = async (row: LocalModel) => {
    try {
        await ElMessageBox.confirm(
            `确定删除本地模型 ${row.name}？`,
            '提示',
            { type: 'warning' }
        )
        await deleteModel(row.name)
        ElMessage.success(`已删除 ${row.name}`)
        await loadStatus() // 重新拉一次 Ollama 状态/模型列表
    } catch (e: any) {
        if (e !== 'cancel') {
            console.error(e)
            ElMessage.error(e?.message || '删除本地模型失败')
        }
    }
}
const onlineModels = ref<onlineModels[]>([])
const getOnlineModels = () => {
    const stored = localStorage.getItem('app-config') || '{}';
    const appConfig = JSON.parse(stored);
    console.log(appConfig)
    onlineModels.value = (appConfig.cloudConfigs || []).map((m: CloudConfig) => ({ id: m.id, model: m.model }))
    console.log(onlineModels.value)
}

// 编辑 Worker 时根据 provider 过滤模型列表
function modelOptionsFor(provider: 'local' | 'cloud') {
    if (provider === 'local') {
        return (models.value || [])
            .filter(m => m.name)
            .map(m => ({ name: m.name }))
    }
    return (onlineModels.value || [])
        .filter(m => m.model)
        .map(m => ({ name: m.model }))
}

// 按 providerFilter 过滤后的 Worker 列表
const filteredWorkers = computed(() => {
    if (providerFilter.value === 'all') return roles.value
    return roles.value.filter(r => r.provider === providerFilter.value)
})

onMounted(() => {
    getOnlineModels()
    loadStatus()
    fetchWorkers()
})


</script>

<style scoped>
.model-state-page {
    padding: 16px;
    display: flex;
    flex-direction: column;
    gap: 16px;
}

.top-section {
    display: flex;
    gap: 16px;
    align-items: stretch;
}



.page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 16px;
}

h2 {
    margin: 0;
    font-size: 18px;
}

.model-select-popover {
    max-height: 240px;
    overflow-y: auto;
}

.model-select-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 12px;
    cursor: pointer;
    border-radius: 4px;
    font-size: 14px;
    color: #606266;
    transition: background-color 0.15s;
}

.model-select-item:hover {
    background-color: #f5f7fa;
}

.model-select-item.is-selected {
    color: #409eff;
    background-color: #ecf5ff;
}

.model-select-item .check-icon {
    font-size: 14px;
    color: #409eff;
}

:deep(.el-form-item__label) {
    box-sizing: content-box;
}
</style>