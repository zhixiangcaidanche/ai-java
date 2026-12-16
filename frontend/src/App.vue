<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()

// 路由表 → 导航项
const navItems = computed(() =>
  router.options.routes.map((r) => ({
    name: r.name as string,
    path: r.path,
    title: (r.meta?.title as string) || (r.name as string),
    icon: (r.meta?.icon as string) || 'Document',
  }))
)

const activePath = computed(() => route.path)
</script>

<template>
  <el-container class="layout">
    <!-- 左侧导航 -->
    <el-aside width="200px" class="aside">
      <div class="logo">Agent</div>
      <el-menu
        :default-active="activePath"
        router
        class="menu"
      >
        <el-menu-item
          v-for="item in navItems"
          :key="item.name"
          :index="item.path"
        >
          <el-icon><component :is="item.icon" /></el-icon>
          <span>{{ item.title }}</span>
        </el-menu-item>
      </el-menu>
    </el-aside>

    <!-- 主内容区 -->
    <el-container>
      <el-header class="header">
        <span class="header-title">{{ route.meta?.title || 'Multi-Agent 讨论平台' }}</span>
      </el-header>
      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.layout {
  height: 100vh;
}
.aside {
  background-color: #001529;
  color: #fff;
}
.logo {
  height: 60px;
  line-height: 60px;
  text-align: center;
  font-size: 18px;
  font-weight: bold;
  color: #fff;
  border-bottom: 1px solid #1f2d3d;
}
.menu {
  border-right: none;
  background-color: #001529;
}
:deep(.el-menu-item) {
  color: #c9d1d9;
}
:deep(.el-menu-item.is-active) {
  background-color: #1890ff !important;
  color: #fff !important;
}
.header {
  background-color: #fff;
  border-bottom: 1px solid #e6e6e6;
  display: flex;
  align-items: center;
}
.header-title {
  font-size: 18px;
  font-weight: 500;
}
.main {
  background-color: #f5f7fa;
  padding: 20px;
}
</style>