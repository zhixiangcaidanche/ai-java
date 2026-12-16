<template>
    <el-popover v-model:visible="visible" :placement="placement" :width="width" :trigger="trigger">
        <!-- 触发器：默认显示一个 input，点击弹出列表 -->
        <template #reference>
            <el-input v-model="displayValue" :placeholder="placeholder" readonly style="cursor: pointer">
                <template #suffix>
                    <el-icon>
                        <ArrowDown />
                    </el-icon>
                </template>
            </el-input>
        </template>

        <!-- 下拉列表 -->
        <div class="model-select-popover">
            <div v-for="item in options" :key="getKey(item)" class="model-select-item"
                :class="{ 'is-selected': getKey(item) === modelValue }" @click="select(item)">
                <span>{{ getLabel(item) }}</span>
                <el-icon v-if="getKey(item) === modelValue" class="check-icon">
                    <Check />
                </el-icon>
            </div>
            <el-empty v-if="options.length === 0" :description="emptyText" :image-size="40" />
        </div>
    </el-popover>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { ArrowDown, Check } from '@element-plus/icons-vue'

// 选项可以是 string 或 { label, value, [任意其他字段] }
type Option = string | Record<string, any>

const props = withDefaults(defineProps<{
    /** 双向绑定的值（v-model） */
    modelValue?: string
    /** 选项列表 */
    options?: Option[]
    /** 占位文字 */
    placeholder?: string
    /** 弹层位置 */
    placement?:
    | 'top' | 'top-start' | 'top-end'
    | 'bottom' | 'bottom-start' | 'bottom-end'
    | 'left' | 'left-start' | 'left-end'
    | 'right' | 'right-start' | 'right-end'
    /** 弹层宽度 */
    width?: number | string
    /** 触发方式 */
    trigger?: 'click' | 'hover' | 'focus' | 'manual'
    /** 空状态文字 */
    emptyText?: string
    /** 自定义取值 key（选项是对象时使用） */
    valueKey?: string
    /** 自定义显示 key（选项是对象时使用） */
    labelKey?: string
}>(), {
    modelValue: '',
    options: () => [],
    placeholder: '请选择',
    placement: 'bottom-start',
    width: 260,
    trigger: 'click',
    emptyText: '暂无数据',
    valueKey: 'value',
    labelKey: 'label',
})

const emit = defineEmits<{
    'update:modelValue': [value: string]
}>()

// 弹窗显隐（v-model:visible 也支持双向，写死为 false 即可）
const visible = ref(false)

// 取选项的 value / label
const getKey = (item: Option): string => {
    return typeof item === 'string' ? item : (item[props.valueKey] ?? '')
}
const getLabel = (item: Option): string => {
    return typeof item === 'string' ? item : (item[props.labelKey] ?? getKey(item))
}

// input 显示文字（取当前 modelValue 对应的 label）
const displayValue = computed(() => {
    const found = props.options.find((o) => getKey(o) === props.modelValue)
    return found ? getLabel(found) : props.modelValue
})

// 点击某一项
const select = (item: Option) => {
    emit('update:modelValue', getKey(item))
    visible.value = false
}
</script>

<style scoped>
.model-select-popover {
    max-height: 260px;
    overflow-y: auto;
}

.model-select-item {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 8px 12px;
    cursor: pointer;
    border-radius: 4px;
    transition: background 0.15s;
}

.model-select-item:hover {
    background-color: #f5f7fa;
}

.model-select-item.is-selected {
    color: #409eff;
    font-weight: 500;
}

.check-icon {
    color: #409eff;
}
</style>