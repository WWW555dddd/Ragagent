<script setup>
import { computed, defineAsyncComponent, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import AdminLayout from '@/components/AdminLayout.vue'
import { featureFlags } from '@/config/features'
import DashboardView from '@/views/DashboardView.vue'
import PlaceholderView from '@/views/PlaceholderView.vue'
import KeywordMappingView from '@/views/KeywordMappingView.vue'
import AgentProfileView from '@/views/AgentProfileView.vue'
import KnowledgeRootView from '@/views/KnowledgeRootView.vue'
import QaChatView from '@/views/QaChatView.vue'
import IntentTreeView from '@/views/IntentTreeView.vue'
import IntentGraphView from '@/views/IntentGraphView.vue'
import UserManagementView from '@/views/UserManagementView.vue'
import { changePasswordApi, getCurrentUserApi } from '@/api/auth'
import { clearAuthLocal } from '@/api/request'

const KnowledgeGraphView = defineAsyncComponent(() => import('@/views/KnowledgeGraphView.vue'))

const router = useRouter()

const activeMenu = ref('dashboard')

// 挂载时调 /auth/me 校验 token 有效性；失效由 request.js 的 401 兜底清理并跳登录页
onMounted(async () => {
  try {
    const data = await getCurrentUserApi()
    if (data) localStorage.setItem('ai-admin-avatar', data.avatar || '')
  } catch {
    /* 兜底已在拦截器处理 */
  }
})

/** 菜单 key → 页面元信息映射（仅占位页面，dashboard 用独立组件） */
const pageMap = {
  graph:        { title: '知识图谱管理',   desc: '管理知识图谱节点、关系与可视化',   icon: 'M12 3v6m0 0-4-4m4 4 4-4M5 15l7-4 7 4M5 15l-3 5h20l-3-5M8 20h8' },
  'intent-tree':  { title: '意图树配置',   desc: '可视化配置意图层级树结构',         icon: 'M4 4v6h6M20 20v-6h-6M4 10a10 10 0 0 0 0 10M20 14A10 10 0 0 1 10 14' },
  'intent-list':  { title: '意图列表',     desc: '查看与管理所有意图条目',           icon: 'M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01' },
  keyword:      { title: '关键词映射',     desc: '管理源词到目标词的映射规则',     icon: 'M11 19a8 8 0 1 1 0-16 8 8 0 0 1 0 16Zm10-4.5L16 16' },
  operation:    { title: '操作记录',       desc: '系统操作日志与审计追踪',           icon: 'M3 12h4l3-9 4 18 3-9h4' },
  user:         { title: '用户管理',       desc: '管理系统用户、角色与权限',         icon: 'M17 21v-2a4 4 0 0 0-4-4H7a4 4 0 0 0-4 4v2M9.5 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8ZM21 21v-2a4 4 0 0 0-3-3.87M15.5 3.13a4 4 0 0 1 0 7.75' },
}

/* 修改密码弹窗 */
const pwdDialog = reactive({ open: false, old: '', next: '', confirm: '', error: '' })

function openPwdDialog() {
  pwdDialog.open = true
  pwdDialog.old = pwdDialog.next = pwdDialog.confirm = pwdDialog.error = ''
}

async function submitPwd() {
  if (!pwdDialog.old || !pwdDialog.next || !pwdDialog.confirm) {
    pwdDialog.error = '请填写完整'
    return
  }
  if (pwdDialog.next !== pwdDialog.confirm) {
    pwdDialog.error = '两次输入的新密码不一致'
    return
  }
  if (pwdDialog.next.length < 6) {
    pwdDialog.error = '新密码长度至少 6 位'
    return
  }
  try {
    await changePasswordApi({ oldPassword: pwdDialog.old, newPassword: pwdDialog.next })
    pwdDialog.open = false
    pwdSuccess.value = true
  } catch (e) {
    // 失败不关弹窗，把后端 message（如"原密码错误"）显示出来
    pwdDialog.error = e.message || '修改失败，请稍后重试'
  }
}

/* 修改密码成功弹窗 */
const pwdSuccess = ref(false)

function handlePwdSuccessConfirm() {
  pwdSuccess.value = false
  clearAuthLocal()
  router.push({ name: 'login' })
}

const userName = computed(() => localStorage.getItem('ai-admin-user') || 'admin')
</script>

<template>
  <AdminLayout v-model:active-menu="activeMenu" :user-name="userName" @open-change-password="openPwdDialog">
    <DashboardView v-if="activeMenu === 'dashboard'" />
    <QaChatView v-else-if="activeMenu === 'qa'" />
    <AgentProfileView v-else-if="activeMenu === 'agent'" />
    <KnowledgeRootView v-else-if="activeMenu === 'knowledge'" />
    <KnowledgeGraphView v-else-if="featureFlags.knowledgeGraph && activeMenu === 'graph'" />
    <IntentTreeView v-else-if="activeMenu === 'intent-tree'" />
    <IntentGraphView v-else-if="activeMenu === 'intent-list'" />
    <KeywordMappingView v-else-if="activeMenu === 'keyword'" />
    <UserManagementView v-else-if="activeMenu === 'user'" />
    <PlaceholderView
      v-else
      v-bind="pageMap[activeMenu] || {}"
    />
  </AdminLayout>

  <!-- 修改密码弹窗 -->
  <transition name="modal">
    <div v-if="pwdDialog.open" class="modal-mask" @click.self="pwdDialog.open = false">
      <div class="modal glass-card">
        <h3 class="modal-title">修改密码</h3>
        <div class="modal-body">
          <label class="m-field">
            <span>原密码</span>
            <input v-model="pwdDialog.old" class="tech-input plain" type="password" placeholder="请输入原密码" />
          </label>
          <label class="m-field">
            <span>新密码</span>
            <input v-model="pwdDialog.next" class="tech-input plain" type="password" placeholder="请输入新密码" />
          </label>
          <label class="m-field">
            <span>确认新密码</span>
            <input v-model="pwdDialog.confirm" class="tech-input plain" type="password" placeholder="请再次输入新密码" />
          </label>
          <p v-if="pwdDialog.error" class="m-error">{{ pwdDialog.error }}</p>
        </div>
        <div class="modal-actions">
          <button class="btn-ghost" @click="pwdDialog.open = false">取消</button>
          <button class="btn-primary small" @click="submitPwd">确认修改</button>
        </div>
      </div>
    </div>
  </transition>
  <!-- 修改密码成功弹窗 -->
  <transition name="modal">
    <div v-if="pwdSuccess" class="modal-mask">
      <div class="modal glass-card success-modal">
        <div class="success-icon">
          <svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m5 12.5 4.5 4.5L19 7.5" />
          </svg>
        </div>
        <h3 class="modal-title center">修改成功</h3>
        <p class="success-tip">密码已更新，请使用新密码重新登录</p>
        <div class="modal-actions center">
          <button class="btn-primary small" @click="handlePwdSuccessConfirm">重新登录</button>
        </div>
      </div>
    </div>
  </transition>
</template>

<style scoped>
.modal-mask {
  position: fixed;
  inset: 0;
  z-index: 100;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(3, 6, 14, 0.66);
  backdrop-filter: blur(4px);
}
.modal {
  width: 380px;
  padding: 26px 26px 20px;
  border-radius: 18px;
}
.modal-title {
  font-size: 17px;
  margin-bottom: 18px;
}
.modal-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.m-field {
  display: flex;
  flex-direction: column;
  gap: 7px;
  font-size: 13px;
  color: var(--text-2);
}
.m-field span {
  font-size: 13px;
}
.m-field .tech-input {
  margin-top: 2px;
}
.m-error {
  font-size: 12.5px;
  color: var(--danger);
}
.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 20px;
}
.btn-ghost {
  height: 38px;
  padding: 0 16px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: transparent;
  color: var(--text-2);
  font-size: 13.5px;
  cursor: pointer;
  transition: color 0.2s, border-color 0.2s;
}
.btn-ghost:hover {
  color: var(--text-1);
  border-color: var(--border-strong);
}
.btn-primary.small {
  height: 38px;
  font-size: 13.5px;
  letter-spacing: 1px;
}

.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.2s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}

/* 修改密码成功弹窗 */
.success-modal {
  width: 340px;
  padding: 34px 26px 24px;
  text-align: center;
}
.success-icon {
  width: 62px;
  height: 62px;
  margin: 0 auto 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: #34d399;
  border: 2px solid rgba(52, 211, 153, 0.4);
  background: rgba(52, 211, 153, 0.12);
  box-shadow: 0 0 22px rgba(52, 211, 153, 0.28);
  animation: pop-in 0.32s cubic-bezier(0.22, 1.4, 0.4, 1);
}
@keyframes pop-in {
  from { transform: scale(0.4); opacity: 0; }
  to { transform: scale(1); opacity: 1; }
}
.modal-title.center {
  margin-bottom: 8px;
  text-align: center;
}
.success-tip {
  font-size: 13px;
  color: var(--text-3);
  margin-bottom: 4px;
}
.modal-actions.center {
  justify-content: center;
}
.modal-actions.center .btn-primary.small {
  padding: 0 28px;
}
</style>

<style>
/* 全局：弹窗内输入框去掉左侧图标留白 */
.tech-input.plain {
  padding-left: 14px;
}
</style>
