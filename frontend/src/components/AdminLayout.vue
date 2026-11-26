<script setup>
import { computed, reactive } from 'vue'
import TopNavbar from '@/components/TopNavbar.vue'
import { featureFlags } from '@/config/features'

defineProps({
  userName: { type: String, default: 'admin' },
})

const emit = defineEmits(['open-change-password'])

/** 菜单配置：二级菜单用 children 表示 */
const menuItems = [
  { key: 'dashboard', label: '总体情况', icon: 'M3 12l9-8 9 8M5 10v10h5v-6h4v6h5V10' },
  { key: 'qa', label: '智能问答', icon: 'M21 15a2 2 0 0 1-2 2H8l-5 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2zM8 9h8M8 13h5' },
  { key: 'agent', label: '智能体管理', icon: 'M12 2a3 3 0 0 1 3 3v1h1a3 3 0 0 1 3 3v5a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3h1V5a3 3 0 0 1 3-3ZM9 12h.01M15 12h.01M9.5 15.5h5' },
  { key: 'knowledge', label: '知识库管理', icon: 'M4 19V5a2 2 0 0 1 2-2h13v18H6a2 2 0 0 1-2-2Zm0 0a2 2 0 0 1 2-2h13' },
  { key: 'graph', label: '知识图谱管理', icon: 'M12 3v6m0 0-4-4m4 4 4-4M5 15l7-4 7 4M5 15l-3 5h20l-3-5M8 20h8' },
  {
    key: 'intent',
    label: '意图管理',
    icon: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z',
    children: [
      { key: 'intent-tree', label: '意图树配置' },
      { key: 'intent-list', label: '意图列表' },
    ],
  },
  { key: 'keyword', label: '关键词映射', icon: 'M11 19a8 8 0 1 1 0-16 8 8 0 0 1 0 16Zm10-4.5L16 16' },
  { key: 'operation', label: '操作记录', icon: 'M3 12h4l3-9 4 18 3-9h4' },
  { key: 'user', label: '用户管理', icon: 'M17 21v-2a4 4 0 0 0-4-4H7a4 4 0 0 0-4 4v2M9.5 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8ZM21 21v-2a4 4 0 0 0-3-3.87M15.5 3.13a4 4 0 0 1 0 7.75' },
]

const visibleMenuItems = computed(() =>
  menuItems.filter((item) => item.key !== 'graph' || featureFlags.knowledgeGraph),
)

const activeMenu = defineModel('activeMenu', { type: String, default: 'dashboard' })

/** 哪些父级菜单当前处于展开状态 */
const expandedKeys = reactive(new Set())

/** 判断某个父菜单是否应该自动展开：如果当前激活的子菜单属于它 */
function shouldExpand(item) {
  if (!item.children) return false
  return item.children.some((c) => c.key === activeMenu.value)
}

/** 点击父菜单：切换展开/折叠 */
function toggleExpand(item) {
  if (!item.children) return
  if (expandedKeys.has(item.key)) {
    expandedKeys.delete(item.key)
  } else {
    expandedKeys.add(item.key)
  }
}

/** 选择叶子菜单（直接点或点子菜单） */
function selectMenu(key) {
  activeMenu.value = key
}

/** 判断某个父菜单是否有子菜单被激活（用于高亮父项） */
const activeParentKey = computed(() => {
  for (const item of menuItems) {
    if (item.children && item.children.some((c) => c.key === activeMenu.value)) {
      return item.key
    }
  }
  return null
})
</script>

<template>
  <div class="admin-layout">
    <!-- ===== 侧边栏 ===== -->
    <aside class="sidebar">
      <div class="side-brand">
        <div class="side-logo">
          <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2a4 4 0 0 1 4 4v1h1a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3v-6a3 3 0 0 1 3-3h1V6a4 4 0 0 1 4-4Z" />
            <circle cx="9" cy="12" r="1" fill="currentColor" stroke="none" />
            <circle cx="15" cy="12" r="1" fill="currentColor" stroke="none" />
            <path d="M9.5 15.5h5" />
          </svg>
        </div>
        <div class="side-title">
          <strong>AI 问答助手</strong>
          <span>Admin Console</span>
        </div>
      </div>

      <nav class="side-nav">
        <template v-for="item in visibleMenuItems" :key="item.key">
          <!-- 一级叶子菜单 -->
          <button
            v-if="!item.children"
            class="nav-item"
            :class="{ active: activeMenu === item.key }"
            @click="selectMenu(item.key)"
          >
            <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path :d="item.icon" />
            </svg>
            <span>{{ item.label }}</span>
            <i v-if="activeMenu === item.key" class="nav-glow"></i>
          </button>

          <!-- 一级父菜单（有 children） -->
          <div v-else class="nav-group">
            <button
              class="nav-item parent"
              :class="{ active: activeParentKey === item.key }"
              @click="toggleExpand(item)"
            >
              <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path :d="item.icon" />
              </svg>
              <span>{{ item.label }}</span>
              <svg class="chev" :class="{ open: expandedKeys.has(item.key) || shouldExpand(item) }" viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="m9 18 6-6-6-6" />
              </svg>
            </button>

            <!-- 二级菜单 -->
            <transition name="sub">
              <div v-if="expandedKeys.has(item.key) || shouldExpand(item)" class="sub-nav">
                <button
                  v-for="child in item.children"
                  :key="child.key"
                  class="nav-item sub"
                  :class="{ active: activeMenu === child.key }"
                  @click="selectMenu(child.key)"
                >
                  <span class="sub-dot"></span>
                  <span>{{ child.label }}</span>
                  <i v-if="activeMenu === child.key" class="nav-glow"></i>
                </button>
              </div>
            </transition>
          </div>
        </template>
      </nav>

      <div class="side-footer">
        <div class="sys-status">
          <span class="pulse-dot"></span>
          <span>系统运行正常</span>
        </div>
        <span class="ver">v1.0.0</span>
      </div>
    </aside>

    <!-- ===== 右侧主区域：顶部导航栏 + 内容 ===== -->
    <div class="main-area">
      <TopNavbar :user-name="userName" @open-change-password="emit('open-change-password')" />
      <main class="content" :class="{ 'content--immersive': activeMenu === 'graph' }">
        <slot />
      </main>
    </div>
  </div>
</template>

<style scoped>
.admin-layout {
  display: flex;
  height: 100vh;
  background:
    radial-gradient(ellipse at 85% 0%, rgba(59, 130, 246, 0.08) 0%, transparent 50%),
    radial-gradient(ellipse at 0% 100%, rgba(139, 92, 246, 0.06) 0%, transparent 45%),
    var(--bg-base);
}

/* ===== 侧边栏 ===== */
.sidebar {
  width: var(--sidebar-w);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  padding: 20px 14px;
  background: linear-gradient(180deg, rgba(14, 22, 40, 0.95), rgba(8, 12, 24, 0.95));
  border-right: 1px solid var(--border);
}

.side-brand {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 4px 8px 20px;
  border-bottom: 1px solid var(--border);
}
.side-logo {
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 12px;
  color: #fff;
  background: var(--gradient-primary);
  box-shadow: var(--glow-cyan);
  flex-shrink: 0;
}
.side-title {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}
.side-title strong {
  font-size: 15px;
  letter-spacing: 0.5px;
}
.side-title span {
  font-size: 10px;
  letter-spacing: 2px;
  color: var(--text-3);
}

.side-nav {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 16px;
}
.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: none;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--text-2);
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  transition: background 0.22s, color 0.22s, box-shadow 0.22s;
}
.nav-item:hover {
  background: var(--bg-hover);
  color: var(--text-1);
}
.nav-item.active {
  background: linear-gradient(90deg, rgba(34, 211, 238, 0.14), rgba(59, 130, 246, 0.08));
  color: var(--primary);
  box-shadow: inset 0 0 0 1px rgba(56, 189, 248, 0.22), var(--glow-soft);
}
.nav-item.active svg {
  filter: drop-shadow(0 0 6px rgba(34, 211, 238, 0.6));
}
.nav-glow {
  position: absolute;
  left: 0;
  top: 22%;
  width: 3px;
  height: 56%;
  border-radius: 3px;
  background: var(--gradient-primary);
  box-shadow: 0 0 10px rgba(34, 211, 238, 0.8);
}

/* ===== 二级菜单 ===== */
.nav-group {
  display: flex;
  flex-direction: column;
}
.nav-item.parent .chev {
  margin-left: auto;
  color: var(--text-3);
  transition: transform 0.25s, color 0.25s;
}
.nav-item.parent .chev.open {
  transform: rotate(90deg);
  color: var(--primary);
}

.sub-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 2px 0 4px 10px;
  padding-left: 14px;
  border-left: 1px dashed rgba(148, 163, 184, 0.22);
}
.nav-item.sub {
  padding: 9px 12px;
  font-size: 13px;
  gap: 10px;
  color: var(--text-3);
}
.nav-item.sub:hover {
  color: var(--text-1);
}
.nav-item.sub.active {
  color: var(--primary);
  background: rgba(34, 211, 238, 0.08);
  box-shadow: inset 0 0 0 1px rgba(56, 189, 248, 0.16);
}
.sub-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--text-3);
  flex-shrink: 0;
  transition: background 0.2s, box-shadow 0.2s;
}
.nav-item.sub.active .sub-dot {
  background: var(--primary);
  box-shadow: 0 0 6px var(--primary);
}
.nav-item.sub:hover .sub-dot {
  background: var(--text-2);
}

/* 二级菜单展开/折叠动画 */
.sub-enter-active,
.sub-leave-active {
  transition: all 0.22s ease;
  overflow: hidden;
}
.sub-enter-from,
.sub-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

.side-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 8px 2px;
  border-top: 1px solid var(--border);
  font-size: 12px;
  color: var(--text-3);
}
.sys-status {
  display: flex;
  align-items: center;
  gap: 7px;
}
.pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--success);
  box-shadow: 0 0 8px var(--success);
  animation: pulse 2s ease-in-out infinite;
}
@keyframes pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.55; transform: scale(0.82); }
}

/* ===== 主区域 ===== */
.main-area {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.content {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px;
}
.content--immersive {
  overflow: hidden;
  padding: 0;
}
</style>
