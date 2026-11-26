<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { logoutApi } from '@/api/auth'

const props = defineProps({
  userName: { type: String, default: 'admin' },
})
const emit = defineEmits(['open-change-password'])

const router = useRouter()
const menuOpen = ref(false)
const dropdownRef = ref(null)

const avatarChar = computed(() => props.userName.charAt(0).toUpperCase())

function clearLocal() {
  localStorage.removeItem('ai-admin-auth')
  localStorage.removeItem('ai-admin-token')
  localStorage.removeItem('ai-admin-user')
  localStorage.removeItem('ai-admin-avatar')
}

async function handleLogout() {
  menuOpen.value = false
  try {
    await logoutApi()
  } catch {
    // 后端异常（网络断开/服务未启动）也照样清理本地态并回登录页
  }
  clearLocal()
  router.push({ name: 'login' })
}

function openChangePassword() {
  menuOpen.value = false
  emit('open-change-password')
}

function onDocClick(e) {
  if (dropdownRef.value && !dropdownRef.value.contains(e.target)) menuOpen.value = false
}
onMounted(() => document.addEventListener('click', onDocClick))
onBeforeUnmount(() => document.removeEventListener('click', onDocClick))
</script>

<template>
  <header class="topbar">
    <!-- 左侧：搜索框 -->
    <div class="search-box">
      <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
        <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
      </svg>
      <input class="search-input" type="text" placeholder="搜索功能、文档、对话记录…" />
      <span class="search-kbd">Ctrl K</span>
    </div>

    <!-- 右侧：修改密码 / 退出登录 -->
    <div ref="dropdownRef" class="user-area">
      <button class="icon-btn" title="通知">
        <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" /><path d="M13.7 21a2 2 0 0 1-3.4 0" />
        </svg>
        <span class="badge-dot"></span>
      </button>

      <div class="avatar" :title="userName">{{ avatarChar }}</div>

      <button class="user-trigger" @click="menuOpen = !menuOpen">
        <span class="user-name">{{ userName }}</span>
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
          :style="{ transform: menuOpen ? 'rotate(180deg)' : 'none' }">
          <path d="m6 9 6 6 6-6" />
        </svg>
      </button>

      <transition name="drop">
        <div v-if="menuOpen" class="dropdown">
          <button class="dropdown-item" @click="openChangePassword">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <rect x="4" y="10" width="16" height="10" rx="2" /><path d="M8 10V7a4 4 0 0 1 8 0v3" /><path d="M12 14v2.5" />
            </svg>
            修改密码
          </button>
          <div class="dropdown-divider"></div>
          <button class="dropdown-item danger" @click="handleLogout">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" /><path d="m16 17 5-5-5-5" /><path d="M21 12H9" />
            </svg>
            退出登录
          </button>
        </div>
      </transition>
    </div>
  </header>
</template>

<style scoped>
.topbar {
  height: var(--topbar-h);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 0 24px;
  background: rgba(10, 15, 30, 0.82);
  border-bottom: 1px solid var(--border);
  backdrop-filter: blur(12px);
  position: sticky;
  top: 0;
  z-index: 20;
}

/* 左侧搜索框 */
.search-box {
  position: relative;
  width: 340px;
  max-width: 42vw;
  display: flex;
  align-items: center;
  color: var(--text-3);
}
.search-box > svg {
  position: absolute;
  left: 13px;
  pointer-events: none;
}
.search-input {
  width: 100%;
  height: 38px;
  padding: 0 74px 0 38px;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-1);
  font-size: 13px;
  outline: none;
  transition: border-color 0.25s, box-shadow 0.25s;
}
.search-input::placeholder {
  color: var(--text-3);
}
.search-input:focus {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 3px rgba(34, 211, 238, 0.1), var(--glow-cyan);
}
.search-kbd {
  position: absolute;
  right: 10px;
  padding: 2px 7px;
  font-size: 10px;
  letter-spacing: 1px;
  color: var(--text-3);
  border: 1px solid var(--border);
  border-radius: 6px;
  background: rgba(148, 163, 184, 0.08);
  pointer-events: none;
}

/* 右侧用户区 */
.user-area {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
}
.icon-btn {
  position: relative;
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
  transition: color 0.2s, border-color 0.2s, box-shadow 0.2s;
}
.icon-btn:hover {
  color: var(--primary);
  border-color: var(--border-strong);
  box-shadow: var(--glow-cyan);
}
.badge-dot {
  position: absolute;
  top: 8px;
  right: 9px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--danger);
  box-shadow: 0 0 6px var(--danger);
}

.avatar {
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--gradient-primary);
  color: #fff;
  font-size: 15px;
  font-weight: 700;
  box-shadow: var(--glow-cyan);
}
.user-trigger {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  border: none;
  background: transparent;
  color: var(--text-1);
  font-size: 14px;
  cursor: pointer;
  border-radius: 8px;
  transition: background 0.2s;
}
.user-trigger:hover {
  background: var(--bg-hover);
}
.user-trigger svg {
  color: var(--text-3);
  transition: transform 0.2s;
}

/* 下拉菜单 */
.dropdown {
  position: absolute;
  top: calc(100% + 10px);
  right: 0;
  min-width: 160px;
  padding: 6px;
  background: var(--bg-panel-2);
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.5), var(--glow-soft);
  z-index: 30;
}
.dropdown-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-1);
  font-size: 13.5px;
  cursor: pointer;
  transition: background 0.2s, color 0.2s;
}
.dropdown-item:hover {
  background: var(--bg-hover);
  color: var(--primary);
}
.dropdown-item.danger:hover {
  background: rgba(248, 113, 113, 0.12);
  color: var(--danger);
}
.dropdown-divider {
  height: 1px;
  margin: 5px 8px;
  background: var(--border);
}

.drop-enter-active,
.drop-leave-active {
  transition: opacity 0.18s, transform 0.18s;
}
.drop-enter-from,
.drop-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}
</style>
