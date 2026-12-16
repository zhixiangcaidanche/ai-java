import axios from 'axios'
import type { Worker } from '@/types/worker'

const BASE = 'http://localhost:8080/api/workers'

/** 列出所有 Worker,可按 provider 过滤 */
export const listWorkers = (provider?: 'local' | 'cloud') =>
    axios.get(BASE, { params: provider ? { provider } : {} })

/** 查单个 */
export const getWorker = (id: number) =>
    axios.get(`${BASE}/${id}`)

/** 新建 (id/createdAt/updatedAt 由后端生成,不送) */
export const createWorker = (worker: Omit<Worker, 'id' | 'createdAt' | 'updatedAt'>) =>
    axios.post(BASE, worker)

/** 更新 */
export const updateWorker = (id: number, worker: Omit<Worker, 'id' | 'createdAt' | 'updatedAt'>) =>
    axios.put(`${BASE}/${id}`, worker)

/** 删除 */
export const deleteWorker = (id: number) =>
    axios.delete(`${BASE}/${id}`)

/** ⭐ 查当前 Leader(全局唯一) */
export const getLeader = () =>
    axios.get(`${BASE}/leader`)

/** ⭐ 列除 Leader 外的 Worker */
export const listWorkersOnly = () =>
    axios.get(`${BASE}/workers-only`)

/** ⭐ 设该 Worker 为 Leader(全局唯一,会清掉原 Leader) */
export const setLeader = (id: number) =>
    axios.post(`${BASE}/${id}/leader`)
