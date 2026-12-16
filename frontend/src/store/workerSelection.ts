/**
 * ⭐ 全局 Worker 选择 Store — 在仪表板配置,DiscussionPage 只读
 *
 * 状态:
 *  - models: 全部模型选项(本地 Ollama + 云端)
 *  - leaderConfigId: 当前选定的 Leader 云端配置 id
 *  - selectedValues: 已选的 Worker model value 数组
 *
 * 持久化: localStorage(key='worker-selection'),刷新不丢
 */
import { defineStore } from 'pinia'
import { ref, computed, watch } from 'vue'
import { ollamaHealth, getLocalModels } from '@/api/index'

export interface LocalModel { name: string }

export interface CloudConfig {
    id: number
    provider: 'openai' | 'anthropic' | 'minimax'
    model: string
}

export interface ModelOption {
    label: string
    value: string
    source: 'local' | 'cloud'
    name: string
    cloudConfig?: CloudConfig
    disabled: boolean
}

const STORAGE_KEY = 'worker-selection'

interface Persisted {
    leaderConfigId: number | null
    selectedValues: string[]
}

function loadPersisted(): Persisted {
    try {
        const raw = localStorage.getItem(STORAGE_KEY)
        if (raw) return JSON.parse(raw)
    } catch { /* ignore */ }
    return { leaderConfigId: null, selectedValues: [] }
}

function savePersisted(p: Persisted) {
    try {
        localStorage.setItem(STORAGE_KEY, JSON.stringify(p))
    } catch { /* ignore */ }
}

export const useWorkerSelectionStore = defineStore('worker-selection', () => {
    // ========== 原始数据 ==========
    const localModels = ref<LocalModel[]>([])
    const cloudConfigs = ref<CloudConfig[]>([])
    const ollamaRunning = ref(false)

    // ========== 持久化的用户选择 ==========
    const persisted = loadPersisted()
    const leaderConfigId = ref<number | null>(persisted.leaderConfigId)
    const selectedValues = ref<string[]>(persisted.selectedValues)

    // 持久化到 localStorage
    watch([leaderConfigId, selectedValues], () => {
        savePersisted({
            leaderConfigId: leaderConfigId.value,
            selectedValues: selectedValues.value,
        })
    })

    // ========== 派生 ==========
    const modelOptions = computed<ModelOption[]>(() => {
        const opts: ModelOption[] = []
        // 本地模型
        for (const m of localModels.value) {
            opts.push({
                label: `🟢 本地 · ${m.name}`,
                value: `local:${m.name}`,
                source: 'local',
                name: m.name,
                disabled: false,
            })
        }
        // 云端模型
        for (const c of cloudConfigs.value) {
            const value = `cloud:${c.id}:${c.model}`
            // ⭐ 如果这个 cloud 是当前 Leader,标记 disabled
            const isLeader = leaderConfigId.value === c.id
            opts.push({
                label: `☁️ 云端 · ${c.model} (${c.provider})`,
                value,
                source: 'cloud',
                name: c.model,
                cloudConfig: c,
                disabled: isLeader,
            })
        }
        return opts
    })

    /** 可作 Leader 的选项(只 cloud) */
    const leaderOptions = computed(() =>
        modelOptions.value.filter(o => o.source === 'cloud')
    )

    /** 当前 Leader 选项 */
    const currentLeaderOpt = computed(() =>
        leaderConfigId.value
            ? modelOptions.value.find(o =>
                o.source === 'cloud' && Number(o.value.split(':')[1]) === leaderConfigId.value)
            : null
    )

    /** 当前选中的 Worker 模型列表(已过滤 disabled) */
    const selectedModels = computed(() =>
        modelOptions.value.filter(o =>
            selectedValues.value.includes(o.value) && !o.disabled
        )
    )

    const hasLeader = computed(() => currentLeaderOpt.value != null)
    const hasWorkers = computed(() => selectedModels.value.length > 0)
    const ready = computed(() => hasLeader.value && hasWorkers.value)

    // ========== Actions ==========
    async function refresh() {
        try {
            // 1. 检查 Ollama（axios 返回 AxiosResponse，业务数据在 res.data.data）
            const health: any = await ollamaHealth()
            ollamaRunning.value = !!health?.data?.data?.running
        } catch {
            ollamaRunning.value = false
        }
        // 2. 本地模型
        if (ollamaRunning.value) {
            try {
                const list: any = await getLocalModels()
                const names: string[] = list?.data?.data || []
                localModels.value = names.map((name) => ({ name }))
            } catch {
                localModels.value = []
            }
        } else {
            localModels.value = []
        }
        // 3. 云端配置(从 localStorage,后端没有云端表的 GET 接口)
        try {
            const raw = localStorage.getItem('app-config')
            if (raw) {
                const cfg = JSON.parse(raw)
                cloudConfigs.value = cfg.cloudConfigs || []
            } else {
                cloudConfigs.value = []
            }
        } catch {
            cloudConfigs.value = []
        }
    }

    /**
     * ⭐ 设置 Leader,自动清理已选 Worker 里跟 Leader 同 (provider, model) 的项
     */
    function setLeader(id: number | null) {
        leaderConfigId.value = id
        if (id == null) return
        const newLeader = modelOptions.value.find(
            o => o.source === 'cloud' && Number(o.value.split(':')[1]) === id
        )
        if (!newLeader?.cloudConfig) return
        const leaderKey = `${newLeader.cloudConfig.provider}|${newLeader.name}`
        selectedValues.value = selectedValues.value.filter(v => {
            const opt = modelOptions.value.find(o => o.value === v)
            if (!opt?.cloudConfig) return true
            return `${opt.cloudConfig.provider}|${opt.name}` !== leaderKey
        })
    }

    function setSelected(values: string[]) {
        selectedValues.value = values
    }

    return {
        // state
        localModels,
        cloudConfigs,
        ollamaRunning,
        leaderConfigId,
        selectedValues,
        // computed
        modelOptions,
        leaderOptions,
        currentLeaderOpt,
        selectedModels,
        hasLeader,
        hasWorkers,
        ready,
        // actions
        refresh,
        setLeader,
        setSelected,
    }
})
