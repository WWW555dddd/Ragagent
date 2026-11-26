<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import {
  ChevronLeft,
  ChevronRight,
  KeyRound,
  Loader2,
  Pencil,
  Search,
  Trash2,
  UserPlus,
  Users,
} from 'lucide-vue-next'
import {
  createUserApi,
  deleteUserApi,
  getUserPageApi,
  resetUserPasswordApi,
  updateUserApi,
} from '@/api/user'

const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const notice = ref('')
const page = ref({ records: [], current: 1, size: 20, total: 0, pages: 0 })
const keyword = ref('')
const roleFilter = ref('')
const currentUsername = ref(localStorage.getItem('ai-admin-user') || '')

const editor = reactive({
  open: false,
  mode: 'create',
  id: '',
  username: '',
  password: '',
  role: 'viewer',
  avatar: '',
  error: '',
})

const passwordDialog = reactive({
  open: false,
  id: '',
  username: '',
  password: '',
  confirm: '',
  error: '',
})

const deleteDialog = reactive({
  open: false,
  id: '',
  username: '',
})

const roleOptions = [
  { value: 'admin', label: '管理员' },
  { value: 'operator', label: '操作员' },
  { value: 'viewer', label: '只读用户' },
]

const summary = computed(() => {
  const records = page.value.records || []
  return {
    total: Number(page.value.total || 0),
    admins: records.filter((item) => item.role === 'admin').length,
    visible: records.length,
  }
})

function roleLabel(role) {
  return roleOptions.find((item) => item.value === role)?.label || role || '未设置'
}

function canGoPrev() {
  return Number(page.value.current || 1) > 1
}

function canGoNext() {
  return Number(page.value.current || 1) < Number(page.value.pages || 1)
}

async function loadUsers(targetPage = page.value.current || 1) {
  loading.value = true
  error.value = ''
  try {
    const data = await getUserPageApi({
      current: targetPage,
      size: page.value.size || 20,
      keyword: keyword.value.trim() || undefined,
      role: roleFilter.value || undefined,
    })
    page.value = {
      records: data?.records || [],
      current: Number(data?.current || 1),
      size: Number(data?.size || 20),
      total: Number(data?.total || 0),
      pages: Number(data?.pages || 0),
    }
  } catch (e) {
    error.value = e.message || '用户列表加载失败'
  } finally {
    loading.value = false
  }
}

function search() {
  loadUsers(1)
}

function resetFilters() {
  keyword.value = ''
  roleFilter.value = ''
  loadUsers(1)
}

function openCreate() {
  Object.assign(editor, {
    open: true,
    mode: 'create',
    id: '',
    username: '',
    password: '',
    role: 'viewer',
    avatar: '',
    error: '',
  })
}

function openEdit(user) {
  Object.assign(editor, {
    open: true,
    mode: 'edit',
    id: user.id,
    username: user.username,
    password: '',
    role: user.role || 'viewer',
    avatar: user.avatar || '',
    error: '',
  })
}

async function submitEditor() {
  editor.error = ''
  if (!editor.username.trim()) {
    editor.error = '请输入用户名'
    return
  }
  if (editor.mode === 'create' && (!editor.password || editor.password.length < 6)) {
    editor.error = '初始密码至少需要 6 位'
    return
  }
  submitting.value = true
  try {
    if (editor.mode === 'create') {
      await createUserApi({
        username: editor.username.trim(),
        password: editor.password,
        role: editor.role,
        avatar: editor.avatar.trim(),
      })
      showNotice('用户创建成功')
    } else {
      await updateUserApi(editor.id, {
        username: editor.username.trim(),
        role: editor.role,
        avatar: editor.avatar.trim(),
      })
      showNotice('用户资料已更新')
    }
    editor.open = false
    await loadUsers(editor.mode === 'create' ? 1 : page.value.current)
  } catch (e) {
    editor.error = e.message || '保存失败'
  } finally {
    submitting.value = false
  }
}

function openResetPassword(user) {
  Object.assign(passwordDialog, {
    open: true,
    id: user.id,
    username: user.username,
    password: '',
    confirm: '',
    error: '',
  })
}

async function submitResetPassword() {
  passwordDialog.error = ''
  if (!passwordDialog.password || passwordDialog.password.length < 6) {
    passwordDialog.error = '新密码至少需要 6 位'
    return
  }
  if (passwordDialog.password !== passwordDialog.confirm) {
    passwordDialog.error = '两次输入的密码不一致'
    return
  }
  submitting.value = true
  try {
    await resetUserPasswordApi(passwordDialog.id, passwordDialog.password)
    passwordDialog.open = false
    showNotice(`已重置 ${passwordDialog.username} 的密码`)
  } catch (e) {
    passwordDialog.error = e.message || '密码重置失败'
  } finally {
    submitting.value = false
  }
}

function openDelete(user) {
  Object.assign(deleteDialog, {
    open: true,
    id: user.id,
    username: user.username,
  })
}

async function confirmDelete() {
  submitting.value = true
  try {
    await deleteUserApi(deleteDialog.id)
    deleteDialog.open = false
    showNotice(`已删除用户 ${deleteDialog.username}`)
    await loadUsers(page.value.current)
  } catch (e) {
    deleteDialog.open = false
    error.value = e.message || '删除失败'
  } finally {
    submitting.value = false
  }
}

function showNotice(message) {
  notice.value = message
  window.setTimeout(() => {
    if (notice.value === message) notice.value = ''
  }, 2200)
}

function formatDate(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  })
}

onMounted(() => loadUsers(1))
</script>

<template>
  <div class="user-page">
    <header class="page-head fade-up">
      <div>
        <div class="title-row">
          <h2>用户管理</h2>
          <span class="panel-badge">Access Control</span>
        </div>
        <p>管理系统账号、角色和登录凭证，仅管理员可以执行账号变更</p>
      </div>
      <button class="btn-primary small" @click="openCreate">
        <UserPlus :size="15" />
        新增用户
      </button>
    </header>

    <section class="summary-bar fade-up">
      <div><Users :size="15" /><span>用户总数</span><b>{{ summary.total }}</b></div>
      <div><span>当前页管理员</span><b>{{ summary.admins }}</b></div>
      <div><span>当前页记录</span><b>{{ summary.visible }}</b></div>
    </section>

    <div v-if="notice" class="notice success">{{ notice }}</div>
    <div v-if="error" class="notice error">
      <span>{{ error }}</span>
      <button @click="loadUsers(page.current)">重试</button>
    </div>

    <section class="glass-card user-panel fade-up">
      <div class="user-toolbar">
        <label class="search-field">
          <Search :size="16" />
          <input
            v-model="keyword"
            placeholder="搜索用户名..."
            @keydown.enter="search"
          />
        </label>
        <select v-model="roleFilter" class="role-select" @change="search">
          <option value="">全部角色</option>
          <option v-for="role in roleOptions" :key="role.value" :value="role.value">
            {{ role.label }}
          </option>
        </select>
        <button class="filter-button" @click="search">查询</button>
        <button class="filter-button ghost" @click="resetFilters">重置</button>
        <span class="toolbar-spacer"></span>
        <span class="record-count">共 {{ summary.total }} 个账号</span>
      </div>

      <div class="table-wrap">
        <table class="user-table">
          <thead>
            <tr>
              <th>用户</th>
              <th>角色</th>
              <th>创建时间</th>
              <th>更新时间</th>
              <th class="actions-head">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading">
              <td colspan="5" class="table-state">
                <Loader2 :size="20" class="spin-icon" />
                加载中...
              </td>
            </tr>
            <tr v-else-if="!page.records.length">
              <td colspan="5" class="table-state">暂无符合条件的用户</td>
            </tr>
            <template v-else>
              <tr v-for="user in page.records" :key="user.id">
                <td>
                  <div class="user-cell">
                    <span class="avatar">
                      <img v-if="user.avatar" :src="user.avatar" alt="" />
                      <template v-else>{{ user.username.slice(0, 1).toUpperCase() }}</template>
                    </span>
                    <div>
                      <strong>{{ user.username }}</strong>
                      <span v-if="user.username === currentUsername" class="current-tag">当前账号</span>
                      <small>{{ user.id }}</small>
                    </div>
                  </div>
                </td>
                <td>
                  <span class="role-pill" :class="`role-${user.role}`">
                    {{ roleLabel(user.role) }}
                  </span>
                </td>
                <td class="date-cell">{{ formatDate(user.createTime) }}</td>
                <td class="date-cell">{{ formatDate(user.updateTime) }}</td>
                <td>
                  <div class="actions">
                    <button title="编辑用户" @click="openEdit(user)">
                      <Pencil :size="14" />
                    </button>
                    <button title="重置密码" @click="openResetPassword(user)">
                      <KeyRound :size="14" />
                    </button>
                    <button
                      class="danger"
                      title="删除用户"
                      :disabled="user.username === currentUsername"
                      @click="openDelete(user)"
                    >
                      <Trash2 :size="14" />
                    </button>
                  </div>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>

      <footer class="table-footer">
        <span>第 {{ page.current }} / {{ Math.max(page.pages, 1) }} 页</span>
        <div class="pager">
          <button :disabled="loading || !canGoPrev()" @click="loadUsers(page.current - 1)">
            <ChevronLeft :size="15" />
          </button>
          <button :disabled="loading || !canGoNext()" @click="loadUsers(page.current + 1)">
            <ChevronRight :size="15" />
          </button>
        </div>
      </footer>
    </section>

    <transition name="modal">
      <div v-if="editor.open" class="modal-mask" @click.self="editor.open = false">
        <div class="modal glass-card">
          <h3>{{ editor.mode === 'create' ? '新增用户' : '编辑用户' }}</h3>
          <div class="form-grid">
            <label>
              <span>用户名</span>
              <input v-model="editor.username" class="tech-input plain" placeholder="3-64 个字符" />
            </label>
            <label v-if="editor.mode === 'create'">
              <span>初始密码</span>
              <input v-model="editor.password" class="tech-input plain" type="password" placeholder="至少 6 位" />
            </label>
            <label>
              <span>角色</span>
              <select v-model="editor.role" class="tech-input plain">
                <option v-for="role in roleOptions" :key="role.value" :value="role.value">
                  {{ role.label }}
                </option>
              </select>
            </label>
            <label>
              <span>头像地址</span>
              <input v-model="editor.avatar" class="tech-input plain" placeholder="可选，URL" />
            </label>
          </div>
          <p v-if="editor.error" class="form-error">{{ editor.error }}</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="editor.open = false">取消</button>
            <button class="btn-primary small" :disabled="submitting" @click="submitEditor">
              {{ submitting ? '保存中...' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <transition name="modal">
      <div v-if="passwordDialog.open" class="modal-mask" @click.self="passwordDialog.open = false">
        <div class="modal glass-card">
          <h3>重置密码</h3>
          <p class="modal-tip">正在为 <strong>{{ passwordDialog.username }}</strong> 设置新密码</p>
          <div class="form-grid">
            <label>
              <span>新密码</span>
              <input v-model="passwordDialog.password" class="tech-input plain" type="password" placeholder="至少 6 位" />
            </label>
            <label>
              <span>确认密码</span>
              <input v-model="passwordDialog.confirm" class="tech-input plain" type="password" placeholder="再次输入" />
            </label>
          </div>
          <p v-if="passwordDialog.error" class="form-error">{{ passwordDialog.error }}</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="passwordDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="submitting" @click="submitResetPassword">
              {{ submitting ? '提交中...' : '确认重置' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <transition name="modal">
      <div v-if="deleteDialog.open" class="modal-mask" @click.self="deleteDialog.open = false">
        <div class="modal small-modal glass-card">
          <div class="danger-icon"><Trash2 :size="25" /></div>
          <h3>删除用户</h3>
          <p class="modal-tip">确认删除账号 <strong>{{ deleteDialog.username }}</strong>？该操作会将账号逻辑删除。</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="deleteDialog.open = false">取消</button>
            <button class="danger-button" :disabled="submitting" @click="confirmDelete">确认删除</button>
          </div>
        </div>
      </div>
    </transition>
  </div>
</template>

<style scoped>
.user-page {
  display: flex;
  flex-direction: column;
  gap: 17px;
}
.page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 20px;
}
.title-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.page-head h2 {
  font-size: 20px;
}
.page-head p {
  margin-top: 6px;
  color: var(--text-3);
  font-size: 12.5px;
}
.panel-badge {
  padding: 3px 8px;
  border: 1px solid rgba(34, 211, 238, 0.2);
  border-radius: 999px;
  color: var(--primary);
  background: rgba(34, 211, 238, 0.06);
  font-size: 9.5px;
  letter-spacing: 0.7px;
}
.btn-primary.small {
  height: 38px;
  display: inline-flex;
  align-items: center;
  gap: 7px;
}
.summary-bar {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.summary-bar > div {
  min-width: 128px;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 9px 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(15, 25, 45, 0.5);
  color: var(--text-3);
  font-size: 10px;
}
.summary-bar b {
  margin-left: auto;
  color: var(--text-1);
  font: 14px 'Consolas', monospace;
}
.notice {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 9px;
  font-size: 11px;
}
.notice.success {
  border: 1px solid rgba(52, 211, 153, 0.2);
  color: #a7f3d0;
  background: rgba(6, 78, 59, 0.18);
}
.notice.error {
  border: 1px solid rgba(248, 113, 113, 0.22);
  color: #fecaca;
  background: rgba(127, 29, 29, 0.12);
}
.notice.error button {
  margin-left: auto;
  border: 0;
  background: transparent;
  color: #fca5a5;
  cursor: pointer;
}
.user-panel {
  overflow: hidden;
}
.user-toolbar {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 13px;
  border-bottom: 1px solid var(--border);
}
.search-field {
  position: relative;
  width: min(300px, 38vw);
}
.search-field svg {
  position: absolute;
  left: 11px;
  top: 10px;
  color: var(--text-3);
}
.search-field input {
  width: 100%;
  height: 37px;
  padding: 0 12px 0 34px;
  border: 1px solid var(--border);
  border-radius: 9px;
  outline: none;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-1);
  font-size: 12px;
}
.search-field input:focus {
  border-color: var(--border-strong);
}
.role-select {
  height: 37px;
  min-width: 125px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 9px;
  outline: none;
  background: #0a1322;
  color: var(--text-2);
  font-size: 11px;
}
.filter-button {
  height: 37px;
  padding: 0 13px;
  border: 1px solid rgba(34, 211, 238, 0.18);
  border-radius: 9px;
  background: rgba(34, 211, 238, 0.08);
  color: var(--primary);
  cursor: pointer;
}
.filter-button.ghost {
  border-color: var(--border);
  background: transparent;
  color: var(--text-3);
}
.toolbar-spacer {
  flex: 1;
}
.record-count {
  color: var(--text-3);
  font-size: 10px;
}
.table-wrap {
  overflow-x: auto;
}
.user-table {
  width: 100%;
  border-collapse: collapse;
}
.user-table th {
  padding: 11px 14px;
  color: var(--text-3);
  text-align: left;
  font-size: 9.5px;
  font-weight: 500;
  letter-spacing: 0.3px;
}
.user-table td {
  padding: 12px 14px;
  border-top: 1px solid var(--border);
  color: var(--text-2);
  font-size: 11px;
}
.user-table tbody tr:hover {
  background: rgba(148, 163, 184, 0.035);
}
.actions-head {
  text-align: right !important;
}
.user-cell {
  display: flex;
  align-items: center;
  gap: 11px;
}
.avatar {
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  border-radius: 10px;
  background: var(--gradient-primary);
  color: #fff;
  font-size: 14px;
  font-weight: 600;
}
.avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.user-cell > div {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.user-cell strong {
  color: var(--text-1);
  font-size: 12px;
  font-weight: 500;
}
.user-cell small {
  max-width: 170px;
  overflow: hidden;
  color: var(--text-3);
  font: 8.5px 'Consolas', monospace;
  text-overflow: ellipsis;
}
.current-tag {
  width: fit-content;
  padding: 1px 5px;
  border-radius: 4px;
  color: var(--primary);
  background: rgba(34, 211, 238, 0.08);
  font-size: 8px;
}
.role-pill {
  display: inline-flex;
  padding: 3px 7px;
  border: 1px solid var(--border);
  border-radius: 5px;
  font: 9px 'Consolas', monospace;
}
.role-admin {
  border-color: rgba(34, 211, 238, 0.24);
  color: var(--primary);
  background: rgba(34, 211, 238, 0.07);
}
.role-operator {
  border-color: rgba(167, 139, 250, 0.24);
  color: #c4b5fd;
  background: rgba(167, 139, 250, 0.07);
}
.role-viewer {
  border-color: rgba(148, 163, 184, 0.2);
  color: #94a3b8;
}
.date-cell {
  color: var(--text-3) !important;
  font: 9px 'Consolas', monospace;
  white-space: nowrap;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 5px;
}
.actions button {
  width: 29px;
  height: 29px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.actions button:hover:not(:disabled) {
  border-color: var(--border-strong);
  color: var(--primary);
  background: var(--bg-hover);
}
.actions button.danger:hover:not(:disabled) {
  border-color: rgba(248, 113, 113, 0.28);
  color: #fca5a5;
  background: rgba(127, 29, 29, 0.1);
}
.actions button:disabled {
  cursor: not-allowed;
  opacity: 0.3;
}
.table-state {
  height: 220px;
  text-align: center;
  color: var(--text-3) !important;
}
.table-state svg {
  margin-right: 7px;
  vertical-align: middle;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 14px;
  border-top: 1px solid var(--border);
  color: var(--text-3);
  font-size: 9.5px;
}
.pager {
  display: flex;
  gap: 5px;
}
.pager button {
  width: 29px;
  height: 29px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
}
.pager button:hover:not(:disabled) {
  background: var(--bg-hover);
}
.pager button:disabled {
  opacity: 0.3;
  cursor: not-allowed;
}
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
  width: min(440px, calc(100vw - 30px));
  padding: 23px;
}
.modal h3 {
  color: var(--text-1);
  font-size: 17px;
}
.modal-tip {
  margin-top: 9px;
  color: var(--text-3);
  font-size: 11px;
  line-height: 1.6;
}
.modal-tip strong {
  color: var(--text-1);
}
.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 17px;
}
.form-grid label {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.form-grid label span {
  color: var(--text-3);
  font-size: 10px;
}
.form-grid .tech-input {
  height: 38px;
  margin: 0;
}
.form-error {
  margin-top: 11px;
  color: var(--danger);
  font-size: 10.5px;
}
.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 20px;
}
.btn-ghost {
  height: 38px;
  padding: 0 15px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
}
.danger-button {
  height: 38px;
  padding: 0 15px;
  border: 1px solid rgba(248, 113, 113, 0.25);
  border-radius: 9px;
  background: rgba(127, 29, 29, 0.15);
  color: #fca5a5;
  cursor: pointer;
}
.small-modal {
  text-align: center;
}
.small-modal .modal-actions {
  justify-content: center;
}
.danger-icon {
  width: 54px;
  height: 54px;
  margin: 0 auto 13px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid rgba(248, 113, 113, 0.2);
  border-radius: 50%;
  color: #f87171;
  background: rgba(127, 29, 29, 0.12);
}
.spin-icon {
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}
.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.18s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}
@media (max-width: 760px) {
  .page-head {
    align-items: flex-start;
  }
  .user-toolbar {
    flex-wrap: wrap;
  }
  .search-field {
    width: 100%;
  }
  .toolbar-spacer {
    display: none;
  }
  .form-grid {
    grid-template-columns: 1fr;
  }
}
</style>
