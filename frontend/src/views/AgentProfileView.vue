<script setup>
import { onMounted, reactive, ref } from 'vue'
import {
  activateAgentApi,
  createAgentApi,
  defaultPromptApi,
  deleteAgentApi,
  getAgentListApi,
  loadPromptsApi,
  savePromptApi,
  updateAgentApi,
} from '@/api/agent'

/* 列表数据（顶层含 mode / effectiveSlotTotal） */
const listData = ref({
  mode: '',
  effectiveSlotTotal: 0,
  agents: [],
})

const loading = ref(false)

/* 拉取列表 */
async function fetchData() {
  loading.value = true
  try {
    const data = await getAgentListApi()
    if (data) listData.value = data
  } catch (e) {
    /* 拦截器已处理 401 等场景 */
  } finally {
    loading.value = false
  }
}

/* ========== 新增 / 编辑弹窗 ========== */
const editDialog = reactive({
  open: false,
  isEdit: false,
  id: '',
  form: { name: '', description: '', avatar: '' },
  error: '',
  submitting: false,
})

function openCreateDialog() {
  editDialog.open = true
  editDialog.isEdit = false
  editDialog.id = ''
  editDialog.error = ''
  editDialog.form = { name: '', description: '', avatar: '' }
}

function openEditDialog(row) {
  editDialog.open = true
  editDialog.isEdit = true
  editDialog.id = row.id
  editDialog.error = ''
  editDialog.form = {
    name: row.name || '',
    description: row.description || '',
    avatar: row.avatar || '',
  }
}

async function submitEdit() {
  const { form, isEdit } = editDialog
  if (isEdit && !form.name.trim()) {
    // 编辑时名称留空 = 不改名
  } else if (!form.name.trim()) {
    editDialog.error = '请输入智能体名称'
    return
  }
  editDialog.submitting = true
  try {
    if (isEdit) {
      await updateAgentApi(editDialog.id, {
        name: form.name.trim() || null,
        description: form.description.trim() || null,
        avatar: form.avatar.trim() || null,
      })
    } else {
      await createAgentApi({
        name: form.name.trim(),
        description: form.description.trim() || undefined,
        avatar: form.avatar.trim() || undefined,
      })
    }
    editDialog.open = false
    showResult(isEdit ? '修改成功' : '创建成功')
    fetchData()
  } catch (e) {
    editDialog.error = e.message || (isEdit ? '修改失败，请稍后重试' : '创建失败，请稍后重试')
  } finally {
    editDialog.submitting = false
  }
}

/* ========== 激活 ========== */
const activatingId = ref('')

async function handleActivate(row) {
  activatingId.value = row.id
  try {
    await activateAgentApi(row.id)
    showResult(`已激活：${row.name}`)
    fetchData()
  } catch (e) {
    showResult(e.message || '激活失败，请稍后重试')
  } finally {
    activatingId.value = ''
  }
}

/* ========== 删除确认弹窗 ========== */
const deleteDialog = reactive({ open: false, id: '', name: '', error: '', submitting: false })

function openDeleteDialog(row) {
  deleteDialog.open = true
  deleteDialog.id = row.id
  deleteDialog.name = row.name
  deleteDialog.error = ''
}

async function confirmDelete() {
  deleteDialog.submitting = true
  try {
    await deleteAgentApi(deleteDialog.id)
    deleteDialog.open = false
    showResult('删除成功')
    fetchData()
  } catch (e) {
    deleteDialog.error = e.message || '删除失败，请稍后重试'
  } finally {
    deleteDialog.submitting = false
  }
}

/* ========== 提示词槽位配置弹窗 ========== */
const promptDialog = reactive({
  open: false,
  loading: false,
  agentId: '',
  agentName: '',
  builtin: false,
  defaultAgentName: '',
  mode: '',
  slots: [],          // 后端原始槽位列表
  savingSlot: '',     // 正在保存的 slotKey
  error: '',
})

/* 按 group 分栏：WORKFLOW / AGENT / COMMON */
const groupedSlots = ref([])

function buildGroups(slots) {
  const order = ['WORKFLOW', 'AGENT', 'COMMON']
  const buckets = {}
  for (const s of slots) {
    if (!buckets[s.group]) buckets[s.group] = []
    buckets[s.group].push(s)
  }
  return order
    .filter(g => buckets[g])
    .map(g => ({
      key: g,
      name: (slots.find(s => s.group === g) || {}).groupName || g,
      slots: buckets[g],
    }))
}

async function openPromptDialog(row) {
  promptDialog.open = true
  promptDialog.loading = true
  promptDialog.error = ''
  promptDialog.agentId = row.id
  promptDialog.agentName = row.name
  promptDialog.builtin = !!row.builtin
  promptDialog.slots = []
  groupedSlots.value = []
  try {
    const data = await loadPromptsApi(row.id)
    promptDialog.defaultAgentName = data.defaultAgentName || ''
    promptDialog.mode = data.mode || ''
    // 复制一份本地草稿，编辑不直接回写后端数据
    const drafts = {}
    for (const s of data.slots || []) {
      drafts[s.slotKey] = s.content || ''
    }
    promptDialog.slots = (data.slots || []).map(s => ({
      ...s,
      draft: drafts[s.slotKey] ?? '',
      showDefault: false,
      defaultContent: '',
      defaultLoading: false,
    }))
    groupedSlots.value = buildGroups(promptDialog.slots)
  } catch (e) {
    promptDialog.error = e.message || '加载槽位失败，请稍后重试'
  } finally {
    promptDialog.loading = false
  }
}

/* 切换查看内置默认内容（按需懒加载） */
async function toggleDefault(slot) {
  if (slot.showDefault) {
    slot.showDefault = false
    return
  }
  if (slot.defaultContent === '') {
    slot.defaultLoading = true
    try {
      const content = await defaultPromptApi(slot.slotKey)
      slot.defaultContent = content || '（内置智能体未配置该槽位）'
    } catch (e) {
      slot.defaultContent = '加载失败：' + (e.message || '未知错误')
    } finally {
      slot.defaultLoading = false
    }
  }
  slot.showDefault = true
}

/* 保存单个槽位 */
async function saveSlot(slot) {
  const content = slot.draft ?? ''
  // 前端占位符校验：与后端 assertPlaceholdersPresent 对齐
  if (slot.requiredPlaceholders && slot.requiredPlaceholders.length) {
    for (const ph of slot.requiredPlaceholders) {
      if (!content.includes(ph)) {
        slot.error = `内容缺少必需占位符 ${ph}`
        return
      }
    }
  }
  slot.error = ''
  promptDialog.savingSlot = slot.slotKey
  try {
    await savePromptApi(promptDialog.agentId, slot.slotKey, { content })
    slot.content = content
    slot.showDefault = false
    showResult('槽位已保存')
  } catch (e) {
    slot.error = e.message || '保存失败，请稍后重试'
  } finally {
    promptDialog.savingSlot = ''
  }
}

/* 恢复回落内置：清空草稿后保存空内容 */
async function clearSlot(slot) {
  slot.draft = ''
  slot.error = ''
  promptDialog.savingSlot = slot.slotKey
  try {
    await savePromptApi(promptDialog.agentId, slot.slotKey, { content: '' })
    slot.content = ''
    slot.showDefault = false
    showResult('已恢复回落内置智能体')
  } catch (e) {
    slot.error = e.message || '清空失败，请稍后重试'
  } finally {
    promptDialog.savingSlot = ''
  }
}

/* ========== 操作结果提示弹窗 ========== */
const resultDialog = reactive({ open: false, message: '' })

function showResult(message) {
  resultDialog.message = message
  resultDialog.open = true
}

onMounted(fetchData)
</script>

<template>
  <div class="page-wrap">
    <!-- 页头 -->
    <header class="page-head fade-up">
      <h2>智能体管理</h2>
      <p>管理智能体档案与提示词槽位覆盖情况，内置智能体为系统回落基线</p>
    </header>

    <!-- 工具栏 -->
    <div class="glass-card toolbar fade-up">
      <div class="mode-chip">
        <span class="mode-label">执行架构</span>
        <span class="mode-value">{{ listData.mode || '—' }}</span>
      </div>
      <div class="mode-chip">
        <span class="mode-label">生效槽位</span>
        <span class="mode-value mono">{{ listData.effectiveSlotTotal ?? '—' }}</span>
      </div>
      <button class="btn-primary small add-btn" @click="openCreateDialog">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 5v14M5 12h14" />
        </svg>
        新增智能体
      </button>
    </div>

    <!-- 数据表格 -->
    <div class="glass-card table-card fade-up">
      <div class="table-head">
        <h3>智能体列表</h3>
        <span class="table-count">共 {{ listData.agents.length }} 个</span>
      </div>

      <div class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>智能体</th>
              <th>描述</th>
              <th>头像</th>
              <th>槽位覆盖</th>
              <th>创建时间</th>
              <th>更新时间</th>
              <th class="op-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading" class="loading-row">
              <td colspan="7">加载中…</td>
            </tr>
            <tr v-else-if="listData.agents.length === 0" class="empty-row">
              <td colspan="7">暂无数据</td>
            </tr>
            <tr v-for="(row, i) in listData.agents" :key="row.id" class="data-row" :style="{ animationDelay: `${i * 0.04}s` }">
              <td>
                <div class="agent-cell">
                  <span class="agent-name">{{ row.name }}</span>
                  <span v-if="row.builtin" class="badge amber">内置</span>
                  <span v-else class="badge blue">自定义</span>
                  <span class="status-tag" :class="row.active ? 'on' : 'off'">
                    <i class="status-dot"></i>
                    {{ row.active ? '激活' : '未激活' }}
                  </span>
                </div>
              </td>
              <td class="desc-cell">{{ row.description || '—' }}</td>
              <td class="avatar-cell">{{ row.avatar || '—' }}</td>
              <td class="slot-cell">
                <span class="mono">{{ row.effectiveSlots ?? 0 }} / {{ listData.effectiveSlotTotal }}</span>
              </td>
              <td class="time-cell">{{ row.createTime || '—' }}</td>
              <td class="time-cell">{{ row.updateTime || '—' }}</td>
              <td class="op-cell">
                <button class="op-btn edit" title="编辑" :disabled="row.builtin" @click="openEditDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                  </svg>
                  编辑
                </button>
                <button
                  v-if="!row.active"
                  class="op-btn activate"
                  title="设为生效智能体"
                  :disabled="activatingId === row.id"
                  @click="handleActivate(row)"
                >
                  {{ activatingId === row.id ? '处理中…' : '激活' }}
                </button>
                <button
                  class="op-btn prompts"
                  :title="row.builtin ? '查看提示词槽位（内置只读）' : '配置提示词槽位'"
                  @click="openPromptDialog(row)"
                >
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M4 6h16M4 12h16M4 18h10" />
                  </svg>
                  槽位
                </button>
                <button
                  class="op-btn delete"
                  title="删除"
                  :disabled="row.builtin || row.active"
                  @click="openDeleteDialog(row)"
                >
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
                  </svg>
                  删除
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 新增 / 编辑弹窗 -->
    <transition name="modal">
      <div v-if="editDialog.open" class="modal-mask" @click.self="editDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">{{ editDialog.isEdit ? '编辑智能体' : '新增智能体' }}</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>名称 <i v-if="!editDialog.isEdit" class="req">*</i></span>
              <input v-model="editDialog.form.name" class="tech-input plain" :placeholder="editDialog.isEdit ? '留空表示不修改名称' : '全局唯一，如：客服助手'" />
            </label>
            <label class="m-field">
              <span>描述</span>
              <input v-model="editDialog.form.description" class="tech-input plain" placeholder="选填，清空提交即移除描述" />
            </label>
            <label class="m-field">
              <span>头像标识</span>
              <input v-model="editDialog.form.avatar" class="tech-input plain" placeholder="选填，如：robot、cat" />
            </label>
            <p v-if="editDialog.error" class="m-error">{{ editDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="editDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="editDialog.submitting" @click="submitEdit">
              {{ editDialog.submitting ? '保存中…' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 删除确认弹窗 -->
    <transition name="modal">
      <div v-if="deleteDialog.open" class="modal-mask" @click.self="deleteDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">确认删除</h3>
          <p class="confirm-tip">即将删除智能体 <b class="danger-text">{{ deleteDialog.name }}</b>，并同时清理其全部提示词槽位，操作不可恢复。</p>
          <p v-if="deleteDialog.error" class="m-error">{{ deleteDialog.error }}</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="deleteDialog.open = false">取消</button>
            <button class="btn-danger small" :disabled="deleteDialog.submitting" @click="confirmDelete">
              {{ deleteDialog.submitting ? '删除中…' : '确认删除' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 提示词槽位配置弹窗 -->
    <transition name="modal">
      <div v-if="promptDialog.open" class="modal-mask" @click.self="promptDialog.open = false">
        <div class="modal glass-card prompt-modal">
          <div class="prompt-head">
            <div>
              <h3 class="modal-title">
                {{ promptDialog.agentName }} · 提示词槽位
                <span v-if="promptDialog.builtin" class="badge amber">内置只读</span>
              </h3>
              <p class="prompt-sub">
                架构 <span class="mono">{{ promptDialog.mode || '—' }}</span>
                <span v-if="promptDialog.builtin" class="dim-tip">内置智能体槽位不可修改，仅可查看</span>
                <span v-else-if="promptDialog.defaultAgentName" class="dim-tip">清空槽位即回落至「{{ promptDialog.defaultAgentName }}」</span>
              </p>
            </div>
            <button class="btn-ghost small-close" @click="promptDialog.open = false">关闭</button>
          </div>

          <p v-if="promptDialog.error" class="m-error">{{ promptDialog.error }}</p>

          <div v-if="promptDialog.loading" class="prompt-loading">加载中…</div>

          <div v-else class="prompt-groups">
            <section v-for="g in groupedSlots" :key="g.key" class="prompt-group">
              <h4 class="group-title">{{ g.name }}</h4>
              <article v-for="s in g.slots" :key="s.slotKey" class="slot-card" :class="{ inactive: !s.effective }">
                <div class="slot-head">
                  <span class="slot-name">{{ s.displayName }}</span>
                  <code class="slot-key mono">{{ s.slotKey }}</code>
                  <span v-if="s.effective" class="badge green">生效</span>
                  <span v-else class="badge gray" :title="s.inactiveReason || ''">未生效</span>
                </div>
                <p v-if="!s.effective && s.inactiveReason" class="slot-reason">{{ s.inactiveReason }}</p>
                <p v-if="s.requiredPlaceholders && s.requiredPlaceholders.length" class="slot-ph">
                  必需占位符：
                  <code v-for="ph in s.requiredPlaceholders" :key="ph" class="ph-code mono">{{ ph }}</code>
                </p>
                <textarea
                  v-model="s.draft"
                  class="tech-input slot-textarea"
                  rows="5"
                  :readonly="promptDialog.builtin"
                  :placeholder="promptDialog.builtin ? '内置智能体未覆盖此槽位，运行时回落至基线' : '留空保存即清空该槽位，回落至内置智能体'"
                ></textarea>
                <p v-if="s.error" class="m-error slot-error">{{ s.error }}</p>
                <div class="slot-actions">
                  <button class="op-btn link" @click="toggleDefault(s)">
                    {{ s.defaultLoading ? '加载中…' : (s.showDefault ? '隐藏默认' : '查看内置默认') }}
                  </button>
                  <template v-if="!promptDialog.builtin">
                    <button
                      v-if="s.content !== '' && s.content != null"
                      class="op-btn danger-link"
                      :disabled="promptDialog.savingSlot === s.slotKey"
                      @click="clearSlot(s)"
                    >
                      恢复回落
                    </button>
                    <button
                      class="btn-primary small"
                      :disabled="promptDialog.savingSlot === s.slotKey || s.draft === (s.content || '')"
                      @click="saveSlot(s)"
                    >
                      {{ promptDialog.savingSlot === s.slotKey ? '保存中…' : '保存' }}
                    </button>
                  </template>
                </div>
                <pre v-if="s.showDefault" class="default-view mono">{{ s.defaultContent }}</pre>
              </article>
            </section>
          </div>
        </div>
      </div>
    </transition>

    <!-- 操作结果提示弹窗 -->
    <transition name="modal">
      <div v-if="resultDialog.open" class="modal-mask" @click.self="resultDialog.open = false">
        <div class="modal glass-card result-modal">
          <div class="result-icon">
            <svg viewBox="0 0 24 24" width="28" height="28" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m5 12.5 4.5 4.5L19 7.5" />
            </svg>
          </div>
          <h3 class="modal-title center">{{ resultDialog.message }}</h3>
          <div class="modal-actions center">
            <button class="btn-primary small" @click="resultDialog.open = false">好的</button>
          </div>
        </div>
      </div>
    </transition>
  </div>
</template>

<style scoped>
.page-wrap {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.page-head h2 {
  font-size: 20px;
  letter-spacing: 0.5px;
}
.page-head p {
  margin-top: 5px;
  font-size: 12.5px;
  color: var(--text-3);
}

/* ===== 工具栏 ===== */
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 18px;
}
.mode-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.45);
}
.mode-label {
  font-size: 12px;
  color: var(--text-3);
}
.mode-value {
  font-size: 13px;
  color: var(--primary);
  font-weight: 600;
}
.mode-value.mono {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
}
.add-btn {
  margin-left: auto;
}

/* ===== 表格卡片 ===== */
.table-card {
  padding: 18px 20px 14px;
  overflow: hidden;
}
.table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.table-head h3 {
  font-size: 15px;
}
.table-count {
  font-size: 12px;
  color: var(--text-3);
}

.table-scroll {
  overflow-x: auto;
}
.data-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.data-table thead tr {
  border-bottom: 1px solid var(--border);
}
.data-table th {
  padding: 11px 12px;
  text-align: left;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-2);
  white-space: nowrap;
  letter-spacing: 0.3px;
}
.data-table td {
  padding: 11px 12px;
  border-bottom: 1px dashed rgba(148, 163, 184, 0.1);
  color: var(--text-1);
}
.data-row {
  animation: fade-up 0.35s ease both;
  transition: background 0.18s;
}
.data-row:hover {
  background: var(--bg-hover);
}

/* 智能体名称 + 徽标 */
.agent-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}
.agent-name {
  font-weight: 500;
  color: var(--primary);
}

.badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11px;
  white-space: nowrap;
  border: 1px solid transparent;
}
.badge.amber { color: #fbbf24; background: rgba(251, 191, 36, 0.1); border-color: rgba(251, 191, 36, 0.22); }
.badge.blue  { color: #3b82f6; background: rgba(59, 130, 246, 0.1); border-color: rgba(59, 130, 246, 0.22); }
.badge.green { color: #34d399; background: rgba(52, 211, 153, 0.1); border-color: rgba(52, 211, 153, 0.22); }
.badge.gray  { color: var(--text-3); background: rgba(148, 163, 184, 0.08); border-color: rgba(148, 163, 184, 0.18); }

.status-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
}
.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}
.status-tag.on .status-dot {
  background: var(--success);
  box-shadow: 0 0 7px var(--success);
}
.status-tag.off .status-dot {
  background: var(--text-3);
}
.status-tag.on { color: var(--success); }
.status-tag.off { color: var(--text-3); }

.desc-cell {
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
  font-size: 12.5px;
}
.avatar-cell {
  color: var(--text-3);
  font-size: 12.5px;
  font-family: 'Consolas', monospace;
}
.slot-cell {
  color: var(--text-2);
  font-size: 12.5px;
}
.mono {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
}
.time-cell {
  color: var(--text-3);
  font-size: 12px;
  white-space: nowrap;
  font-family: 'Consolas', monospace;
}

/* 空行 / 加载行 */
.loading-row td,
.empty-row td {
  text-align: center;
  padding: 36px 0;
  color: var(--text-3);
  font-size: 14px;
}

/* ===== 操作列 ===== */
.op-col {
  width: 230px;
}
.op-cell {
  white-space: nowrap;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.op-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: transparent;
  color: var(--text-2);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.18s;
}
.op-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.op-btn.edit:hover:not(:disabled) {
  color: var(--primary);
  border-color: var(--border-strong);
  background: rgba(34, 211, 238, 0.08);
}
.op-btn.activate:hover:not(:disabled) {
  color: var(--success);
  border-color: rgba(52, 211, 153, 0.4);
  background: rgba(52, 211, 153, 0.08);
}
.op-btn.prompts:hover:not(:disabled) {
  color: #a78bfa;
  border-color: rgba(167, 139, 250, 0.4);
  background: rgba(167, 139, 250, 0.08);
}
.op-btn.delete:hover:not(:disabled) {
  color: var(--danger);
  border-color: rgba(239, 68, 68, 0.4);
  background: rgba(239, 68, 68, 0.08);
}
.op-btn.link {
  border: none;
  padding: 0 6px;
  color: var(--primary);
  height: 26px;
  background: transparent;
}
.op-btn.link:hover { text-decoration: underline; }
.op-btn.danger-link {
  border: none;
  padding: 0 6px;
  color: var(--danger);
  height: 26px;
  background: transparent;
}
.op-btn.danger-link:hover { text-decoration: underline; }
.op-btn.danger-link:disabled { opacity: 0.4; }

/* ===== 弹窗（与项目现有风格一致） ===== */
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
  width: 420px;
  max-width: calc(100vw - 32px);
  max-height: calc(100vh - 64px);
  overflow-y: auto;
  padding: 26px 26px 20px;
  border-radius: 18px;
}
.modal-title {
  font-size: 17px;
  margin-bottom: 18px;
}
.modal-title.center {
  text-align: center;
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
.req {
  color: var(--danger);
  font-style: normal;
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
.modal-actions.center {
  justify-content: center;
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
.btn-ghost.small-close {
  height: 32px;
  padding: 0 14px;
  font-size: 12.5px;
}
.btn-primary.small {
  height: 38px;
  font-size: 13.5px;
  letter-spacing: 1px;
}
.btn-danger.small {
  height: 38px;
  padding: 0 18px;
  border-radius: 10px;
  border: 1px solid rgba(239, 68, 68, 0.5);
  background: rgba(239, 68, 68, 0.12);
  color: #fca5a5;
  font-size: 13.5px;
  letter-spacing: 1px;
  cursor: pointer;
  transition: all 0.18s;
}
.btn-danger.small:hover:not(:disabled) {
  background: rgba(239, 68, 68, 0.22);
  color: #fecaca;
}
.btn-danger.small:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.confirm-tip {
  font-size: 13.5px;
  color: var(--text-2);
  line-height: 1.7;
}
.danger-text {
  color: var(--danger);
}

/* 结果提示弹窗 */
.result-modal {
  width: 320px;
  padding: 32px 26px 24px;
  text-align: center;
}
.result-icon {
  width: 58px;
  height: 58px;
  margin: 0 auto 14px;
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

/* ===== 提示词槽位配置弹窗 ===== */
.prompt-modal {
  width: 760px;
  max-width: calc(100vw - 32px);
  padding: 26px 28px 22px;
}
.prompt-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 18px;
}
.prompt-head .modal-title {
  margin-bottom: 4px;
}
.prompt-sub {
  font-size: 12.5px;
  color: var(--text-3);
}
.dim-tip {
  margin-left: 10px;
  color: var(--text-3);
}
.prompt-loading {
  text-align: center;
  padding: 36px 0;
  color: var(--text-3);
  font-size: 14px;
}
.prompt-groups {
  display: flex;
  flex-direction: column;
  gap: 22px;
}
.prompt-group {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.group-title {
  font-size: 13px;
  color: var(--text-2);
  font-weight: 600;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--border);
  letter-spacing: 0.4px;
}
.slot-card {
  padding: 14px 16px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: rgba(6, 10, 20, 0.32);
  transition: border-color 0.2s;
}
.slot-card.inactive {
  opacity: 0.72;
}
.slot-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.slot-name {
  font-size: 13.5px;
  font-weight: 500;
  color: var(--text-1);
}
.slot-key {
  font-size: 11px;
  color: var(--text-3);
  background: rgba(148, 163, 184, 0.08);
  padding: 1px 7px;
  border-radius: 5px;
}
.slot-reason {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--text-3);
}
.slot-ph {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--text-3);
}
.ph-code {
  display: inline-block;
  margin: 0 3px;
  padding: 1px 6px;
  border-radius: 5px;
  font-size: 11px;
  color: #fbbf24;
  background: rgba(251, 191, 36, 0.1);
  border: 1px solid rgba(251, 191, 36, 0.2);
}
.slot-textarea {
  margin-top: 10px;
  width: 100%;
  min-height: 110px;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.6;
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  resize: vertical;
}
.slot-error {
  margin-top: 6px;
}
.slot-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}
.slot-actions .btn-primary.small {
  margin-left: auto;
}
.default-view {
  margin-top: 10px;
  padding: 10px 12px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--text-2);
  background: rgba(6, 10, 20, 0.5);
  border: 1px dashed var(--border);
  border-radius: 8px;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 220px;
  overflow-y: auto;
}

/* 弹窗过渡动画 */
.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.2s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}
</style>
