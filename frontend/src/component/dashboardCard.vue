<template>
    <el-card class="dashboard-card" :shadow="shadow">
        <!-- 卡片头部：左侧标题，右侧插槽（可放刷新等按钮） -->
        <template #header>
            <div class="card-header">
                <span class="card-title">{{ title }}</span>
                <div class="card-actions">
                    <slot name="actions" />
                </div>
            </div>
        </template>

        <!-- 卡片正文：默认插槽，外部写表格/表单等内容 -->
        <div v-loading="loading" class="card-body">
            <slot />
        </div>
    </el-card>
</template>

<script setup lang="ts">
// 父组件传进来的属性
withDefaults(defineProps<{
    /** 卡片标题 */
    title?: string
    /** 阴影模式 */
    shadow?: 'always' | 'hover' | 'never'
    /** 加载状态 */
    loading?: boolean
}>(), {
    title: '',
    shadow: 'hover',
    loading: false,
})
</script>

<style scoped>
.dashboard-card {
    width: 100%;
    margin-bottom: 10px;
}

.card-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
}

.card-title {
    font-size: 16px;
    font-weight: 600;
}

.card-actions {
    display: flex;
    gap: 8px;
}

.card-body {
    min-height: 60px;
}
</style>