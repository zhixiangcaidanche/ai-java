<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import DashboardCard from "@/component/dashboardCard.vue";
import { ollamaHealth, deleteModel } from "@/api/index";

// 云端模型配置项（密钥由服务端配置，前端仅保存模型名用于下拉选择）
interface CloudConfig {
  id: number;
  provider: "openai" | "anthropic" | "minimax";
  model: string;
  models: { id: string; name: string }[];
}
interface modelName {
  modelName: string;
  modelSize: string;
};
const STORAGE_KEY = "app-config";

const defaultConfig = {
  ollamaBaseUrl: "http://localhost:11434",
};

const defaultCloudConfigs: CloudConfig[] = [
  {
    id: 1,
    provider: "openai",
    model: "",
    models: [],
  },
];

let cardId = 1;

// 从 localStorage 读取初始值
const loadFromStorage = () => {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch (e) {
    console.error("读取本地配置失败", e);
    return null;
  }
};

// 写入 localStorage
const persist = () => {
  localStorage.setItem(
    STORAGE_KEY,
    JSON.stringify({ config: config.value, cloudConfigs: cloudConfigs.value }),
  );
};

const stored = loadFromStorage();

const config = ref({
  ...defaultConfig,
  ...(stored?.config || {}),
});

const cloudConfigs = ref<CloudConfig[]>(
  Array.isArray(stored?.cloudConfigs) && stored.cloudConfigs.length > 0
    ? stored.cloudConfigs.map((c: any) => ({
      id: c.id,
      provider: c.provider || "openai",
      model: c.model || "",
      models: Array.isArray(c.models) ? c.models : [],
    }))
    : defaultCloudConfigs,
);

cardId = cloudConfigs.value.reduce((max, c) => Math.max(max, c.id), cardId);

// 添加卡片
const handleOnLineAddRole = () => {
  cloudConfigs.value.push({
    id: ++cardId,
    provider: "openai",
    model: "",
    models: [],
  });
  persist();
};

// 删除卡片
const handleOnLineRemove = async (id: number) => {
  try {
    await ElMessageBox.confirm("确定删除该云端模型配置？", "提示", {
      type: "warning",
    });
    cloudConfigs.value = cloudConfigs.value.filter((c) => c.id !== id);
    persist();
    ElMessage.success("已删除");
  } catch {
    /* 取消 */
  }
};

const save = () => {
  persist();
  ElMessage.success("配置已保存");
};

const reset = () => {
  cloudConfigs.value = [];
  persist();
  ElMessage.info("已重置");
};
const tableData = ref<{ modelName: string; modelSize: string }[]>([]);

// 搜索 + 弹窗状态
const searchKeyword = ref('')
const localModelDialogVisible = ref(false)
const pullModelName = ref('')

// 过滤后的列表
const filteredTableData = computed(() => {
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw) return tableData.value
  return tableData.value.filter((m) => m.modelName.toLowerCase().includes(kw))
})

// 打开下载本地模型弹窗
const openLocalModelDialog = () => {
  pullModelName.value = ''
  localModelDialogVisible.value = true
}

// 弹窗里点"下载"：校验 → 调拉取接口 → 显示进度
const handlePull = async () => {
  const name = pullModelName.value.trim()
  if (!name) {
    ElMessage.warning('请输入模型名称')
    return
  }
  localModelDialogVisible.value = false
  await pullModel(name)
}

const handleRemove = async (name: modelName) => {
  try {
    console.log(name.modelName + ":" + name.modelSize);
    await deleteModel(name.modelName + ":" + name.modelSize);
    ElMessage.success(`已删除模型 ${name}`);
    getLocalModel();
  } catch (e: any) {
    console.error(e);
    ElMessage.error(e?.message || "删除模型失败");
  }
}

// 把字节转成人类可读格式
function formatSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '-'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let i = 0
  let n = bytes
  while (n >= 1024 && i < units.length - 1) {
    n /= 1024
    i++
  }
  return `${n.toFixed(1)} ${units[i]}`
}
async function getLocalModel() {
  const res = await ollamaHealth();
  if (res.data.code == 200) {
    console.log(res.data.data.models);
    tableData.value = res.data.data.models.map((raw: any) => {
      const name: string = typeof raw === 'string' ? raw : raw.name
      const match = name.match(/^([^:]+):(.+)$/)
      return {
        modelName: match ? match[1] : name,
        modelSize: match ? match[2] : '',
      }
    })
    console.log(tableData.value);
  }
  console.log(res);
}

// ============== 流式拉取模型（SSE） ==============
const pulling = ref(false)
const pullProgress = ref('')
const pullPct = ref(0) // 进度条百分比 0-100
const pullLog = ref<string[]>([])
const pullDialogVisible = ref(false)
const pullingModelName = ref('')

/** 把字节数格式化成可读字符串 */
function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

/** 从进度文案里抠出百分比数字 */
function extractPct(text: string): number {
  const m = text.match(/(\d+)%/)
  return m ? Number(m[1]) : 0
}

/** 流式拉取模型：调后端 SSE 接口，逐行解析事件 */
async function pullModel(name: string) {
  pulling.value = true
  pullingModelName.value = name
  pullProgress.value = '🚀 准备拉取...'
  pullPct.value = 0
  pullLog.value = []
  pullDialogVisible.value = true

  try {
    const response = await fetch(
      `http://localhost:8080/ollama/api/ollama/pull?name=${encodeURIComponent(name)}`,
      {
        method: 'GET',
        headers: { Accept: 'text/event-stream' },
      }
    )

    if (!response.ok) {
      throw new Error(`HTTP ${response.status}: ${response.statusText}`)
    }

    const reader = response.body!.getReader()
    const decoder = new TextDecoder()
    let buffer = '' // 跨 chunk 的残留数据

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      // SSE 事件以空行 (\n\n) 结束，按 \n\n 切；如果只有 \n 也兼容
      const parts = buffer.split(/\r?\n/)
      buffer = parts.pop() || '' // 最后一段可能不完整，留给下次

      for (const line of parts) {
        const trimmed = line.trim()
        if (!trimmed) continue
        if (!trimmed.startsWith('data:')) continue
        const jsonStr = trimmed.slice(5).trim()
        if (!jsonStr) continue

        pullLog.value.push(jsonStr)

        try {
          const evt = JSON.parse(jsonStr)
          const status: string = evt.status || ''

          if (status === 'success') {
            pullPct.value = 100
            pullProgress.value = '✅ 拉取成功！'
          } else if (status.includes('pulling manifest')) {
            pullProgress.value = '📋 拉取清单...'
          } else if (status.startsWith('pulling ') && typeof evt.total === 'number') {
            // 真正的下载进度：{ status: "pulling <digest>", total, completed }
            const total = evt.total || 0
            const completed = evt.completed || 0
            const pct = total > 0 ? Math.round((completed / total) * 100) : 0
            pullPct.value = pct
            pullProgress.value = `⬇️ 下载中 ${pct}% (${formatBytes(completed)}/${formatBytes(total)})`
          } else if (status.includes('verifying')) {
            pullProgress.value = '🔍 验证 sha256...'
          } else if (status.includes('writing manifest')) {
            pullProgress.value = '📝 写入清单...'
          } else if (status.includes('removing')) {
            pullProgress.value = '🧹 清理临时层...'
          } else if (evt.error) {
            pullProgress.value = '❌ 错误：' + evt.error
          } else {
            pullProgress.value = status || '处理中...'
          }
        } catch (parseErr) {
          console.warn('JSON解析失败:', jsonStr)
        }
      }
    }
    // 成功后刷新本地模型列表
    ElMessage.success(`${name} 拉取完成`)
    await getLocalModel()
  } catch (err: any) {
    pullProgress.value = '❌ ' + err.message
    ElMessage.error('拉取失败：' + err.message)
    console.error('拉取失败:', err)
  } finally {
    pulling.value = false
  }
}

onMounted(() => {
  getLocalModel();
});
</script>

<template>
  <div class="settings">
    <h2>系统设置</h2>

    <!-- 本地 Ollama -->
    <DashboardCard title="本地 Ollama">
      <template #actions>
        <el-input v-model="searchKeyword" placeholder="搜索本地模型" clearable size="small"
          style="width: 200px; margin-right: 8px" />
        <el-button type="primary" size="small" @click="openLocalModelDialog">
          添加本地模型
        </el-button>
      </template>
      <el-form label-width="120px">
        <el-form-item label="Base URL">
          <el-input v-model="config.ollamaBaseUrl" placeholder="http://localhost:11434" />
        </el-form-item>

        <el-form-item label="模型列表">
          <div class="model-table-wrap">
            <el-table :data="filteredTableData" style="width: 100%">
              <el-table-column type="index" width="50" />
              <el-table-column prop="modelName" label="模型名称" />
              <el-table-column prop="modelSize" label="模型大小" />
              <el-table-column fixed="right" label="Operations" min-width="120">
                <template #default="{ row }">
                  <el-button link type="danger" size="small" @click="handleRemove(row)">
                    删除
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-form-item>
      </el-form>
    </DashboardCard>

    <!-- 添加本地模型弹窗 -->
    <el-dialog v-model="localModelDialogVisible" title="下载本地模型" width="500px">
      <el-form label-width="80px">
        <el-form-item label="模型名称">
          <el-input v-model="pullModelName" placeholder="如 qwen3:0.6b / llama3:8b" clearable
            @keydown.enter="handlePull" />
        </el-form-item>
      </el-form>
      <div style="font-size: 12px; color: #909399; margin-top: -8px;">
        输入 Ollama Hub 上的模型标识（含 tag），例如 <code>qwen3:0.6b</code>
      </div>
      <template #footer>
        <el-button @click="localModelDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="pulling" @click="handlePull">
          下载
        </el-button>
      </template>
    </el-dialog>

    <!-- 拉取进度弹窗 -->
    <el-dialog v-model="pullDialogVisible" :title="`正在拉取模型 ${pullingModelName}`" width="520px"
      :close-on-click-modal="false" :close-on-press-escape="false">
      <div class="pull-progress">
        <div class="progress-text">{{ pullProgress }}</div>
        <el-progress :percentage="pullPct" :stroke-width="16"
          :status="pullProgress.startsWith('✅') ? 'success' : (pullProgress.startsWith('❌') ? 'exception' : '')" />
      </div>
      <details v-if="pullLog.length" style="margin-top: 12px">
        <summary>查看完整日志 ({{ pullLog.length }} 条)</summary>
        <pre class="log-box">{{ pullLog.join('\n') }}</pre>
      </details>
      <template #footer>
        <el-button :disabled="pulling" @click="pullDialogVisible = false">
          {{ pulling ? '拉取中...' : '关闭' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 云端模型 -->
    <DashboardCard v-for="item in cloudConfigs" :key="item.id" :title="`云端模型 ${item.id}`" class="cloud-card">
      <template #actions>
        <el-button type="danger" size="small" link @click="handleOnLineRemove(item.id)">
          删除
        </el-button>
      </template>

      <el-form label-width="120px">
        <el-form-item label="服务商">
          <el-select v-model="item.provider">
            <el-option label="OpenAI" value="openai" />
            <el-option label="Anthropic" value="anthropic" />
            <el-option label="MiniMax" value="minimax" />
          </el-select>
        </el-form-item>
        <el-form-item label="模型名">
          <el-input v-model="item.model" placeholder="如 gpt-4o-mini / claude-3.5 / MiniMax-M3" />
        </el-form-item>
      </el-form>
      <div class="cloud-hint">
        云端 API Key 与 Base URL 由服务端统一配置，前端不再保存密钥。
        请在后端 <code>application.properties</code> 或环境变量
        <code>CLOUD_API_KEY</code> / <code>CLOUD_BASE_URL</code> 中设置。
      </div>
    </DashboardCard>

    <div class="add-row">
      <el-button type="primary" plain @click="handleOnLineAddRole">添加云端模型</el-button>
    </div>

    <div class="actions">
      <el-button @click="reset">重置</el-button>
      <el-button type="primary" @click="save">保存配置</el-button>
    </div>
  </div>
</template>

<style scoped>
.settings {
  background: #fff;
  padding: 20px;
  border-radius: 8px;
  max-width: 800px;
  margin: 0 auto;
}

h2 {
  margin: 0 0 16px;
  font-size: 18px;
}

.pull-progress {
  padding: 8px 0;
}

.progress-text {
  font-size: 14px;
  margin-bottom: 12px;
  color: #303133;
}

.log-box {
  background: #f5f7fa;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  padding: 8px;
  max-height: 240px;
  overflow: auto;
  font-size: 12px;
  line-height: 1.5;
  margin: 8px 0 0;
}

.cloud-card {
  margin-top: 16px;
}

.cloud-hint {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
  margin-top: -4px;
}

.cloud-hint code {
  background: #f5f7fa;
  padding: 1px 4px;
  border-radius: 3px;
}

.add-row {
  margin: 16px 0;
  display: flex;
  justify-content: center;
}

.actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 20px;
}

.model-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.model-popover {
  flex: 1 1 auto;
  min-width: 0;
}

.model-table-wrap {
  width: 100%;
}

.model-table-wrap :deep(.el-table) {
  width: 100% !important;
}

.model-table-wrap :deep(.el-table__inner-wrapper) {
  width: 100%;
}

.url-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.url-row .el-input {
  flex: 1 1 auto;
  min-width: 0;
}
</style>
