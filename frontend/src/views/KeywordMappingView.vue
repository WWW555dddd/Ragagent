<script setup>
import { onMounted, reactive, ref } from 'vue'
import { createMappingApi, deleteMappingApi, getMappingsApi, updateMappingApi } from '@/api/mapping'

/* 匹配类型映射 */
const matchTypeMap = {
  1: { label: '精确匹配', color: 'cyan' },
  2: { label: '前缀匹配', color: 'blue' },
  3: { label: '正则匹配', color: 'violet' },
  4: { label: '整词匹配', color: 'amber' },
}
const matchTypeOptions = [
  { value: 1, label: '精确匹配' },
  { value: 2, label: '前缀匹配' },
  { value: 3, label: '正则匹配' },
  { value: 4, label: '整词匹配' },
]

/* 查询参数 */
const query = reactive({
  keyword: '',
  current: 1,
  size: 10,
})

/* 分页结果 */
const pageData = ref({
  records: [],
  total: 0,
  size: 10,
  current: 1,
  pages: 0,
})

const loading = ref(false)

/* 搜索：重置页码后查询 */
function handleSearch() {
  query.current = 1
  fetchData()
}

/* 翻页 */
function handlePageChange(page) {
  query.current = page
  fetchData()
}

/* 每页条数变化 */
function handleSizeChange(size) {
  query.size = size
  query.current = 1
  fetchData()
}

/* 拉取数据 */
async function fetchData() {
  loading.value = true
  try {
    const data = await getMappingsApi({
      current: query.current,
      size: query.size,
      keyword: query.keyword || undefined,
    })
    pageData.value = data || pageData.value
  } catch (e) {
    /* 拦截器已处理弹跳登录等场景 */
  } finally {
    loading.value = false
  }
}

/* ========== 新增 / 编辑弹窗 ========== */
const editDialog = reactive({
  open: false,
  isEdit: false,
  id: '',
  form: { domain: '', sourceTerm: '', targetTerm: '', matchType: 1, priority: 0, enabled: true, remark: '' },
  error: '',
  submitting: false,
})

function openCreateDialog() {
  editDialog.open = true
  editDialog.isEdit = false
  editDialog.id = ''
  editDialog.error = ''
  editDialog.form = { domain: '', sourceTerm: '', targetTerm: '', matchType: 1, priority: 0, enabled: true, remark: '' }
}

function openEditDialog(row) {
  editDialog.open = true
  editDialog.isEdit = true
  editDialog.id = row.id
  editDialog.error = ''
  editDialog.form = {
    domain: row.domain || '',
    sourceTerm: row.sourceTerm,
    targetTerm: row.targetTerm,
    matchType: row.matchType ?? 1,
    priority: row.priority ?? 0,
    enabled: !!row.enabled,
    remark: row.remark || '',
  }
}

async function submitEdit() {
  const { form, isEdit } = editDialog
  if (!form.sourceTerm.trim()) {
    editDialog.error = '请输入原始词'
    return
  }
  if (!form.targetTerm.trim()) {
    editDialog.error = '请输入目标词'
    return
  }
  editDialog.submitting = true
  try {
    if (isEdit) {
      // 部分更新：只传表单里编辑过的字段
      await updateMappingApi(editDialog.id, {
        domain: form.domain.trim() || null,
        sourceTerm: form.sourceTerm.trim(),
        targetTerm: form.targetTerm.trim(),
        matchType: form.matchType,
        priority: form.priority,
        enabled: form.enabled,
        remark: form.remark.trim() || null,
      })
    } else {
      await createMappingApi({
        domain: form.domain.trim() || undefined,
        sourceTerm: form.sourceTerm.trim(),
        targetTerm: form.targetTerm.trim(),
        matchType: form.matchType,
        priority: form.priority,
        enabled: form.enabled,
        remark: form.remark.trim() || undefined,
      })
    }
    editDialog.open = false
    showResult(isEdit ? '修改成功' : '新增成功')
    fetchData()
  } catch (e) {
    editDialog.error = e.message || (isEdit ? '修改失败，请稍后重试' : '新增失败，请稍后重试')
  } finally {
    editDialog.submitting = false
  }
}

/* ========== 删除确认弹窗 ========== */
const deleteDialog = reactive({ open: false, id: '', sourceTerm: '', error: '', submitting: false })

function openDeleteDialog(row) {
  deleteDialog.open = true
  deleteDialog.id = row.id
  deleteDialog.sourceTerm = row.sourceTerm
  deleteDialog.error = ''
}

async function confirmDelete() {
  deleteDialog.submitting = true
  try {
    await deleteMappingApi(deleteDialog.id)
    deleteDialog.open = false
    showResult('删除成功')
    // 当前页删空时回退一页
    if (pageData.value.records.length === 1 && query.current > 1) {
      query.current -= 1
    }
    fetchData()
  } catch (e) {
    deleteDialog.error = e.message || '删除失败，请稍后重试'
  } finally {
    deleteDialog.submitting = false
  }
}

/* ========== 操作结果提示弹窗 ========== */
const resultDialog = reactive({ open: false, message: '' })

function showResult(message) {
  resultDialog.message = message
  resultDialog.open = true
}

/* 生成页码按钮数组（最多展示 7 个，含省略号） */
function getPageButtons() {
  const { current, pages } = pageData.value
  if (pages <= 7) {
    return Array.from({ length: pages }, (_, i) => i + 1)
  }
  const buttons = [1]
  if (current > 4) buttons.push('...')
  const start = Math.max(2, current - 1)
  const end = Math.min(pages - 1, current + 1)
  for (let i = start; i <= end; i++) buttons.push(i)
  if (current < pages - 3) buttons.push('...')
  buttons.push(pages)
  return buttons
}

onMounted(fetchData)
</script>

<template>
  <div class="page-wrap">
    <!-- 页头 -->
    <header class="page-head fade-up">
      <h2>关键词映射</h2>
      <p>管理源词到目标词的映射规则，支持按源词或目标词模糊检索</p>
    </header>

    <!-- 搜索栏 -->
    <div class="glass-card toolbar fade-up">
      <div class="search-box">
        <svg class="search-icon" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="8" />
          <path d="m21 21-4.3-4.3" />
        </svg>
        <input
          v-model="query.keyword"
          class="tech-input search-input"
          placeholder="搜索源词或目标词…"
          @keyup.enter="handleSearch"
        />
      </div>
      <button class="btn-primary small" @click="handleSearch">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="8" /><path d="m21 21-4.3-4.3" />
        </svg>
        查询
      </button>
      <button class="btn-primary small add-btn" @click="openCreateDialog">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 5v14M5 12h14" />
        </svg>
        新增映射
      </button>
    </div>

    <!-- 数据表格 -->
    <div class="glass-card table-card fade-up">
      <div class="table-head">
        <h3>映射列表</h3>
        <span class="table-count">共 {{ pageData.total }} 条</span>
      </div>

      <div class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>业务域</th>
              <th>源词</th>
              <th>目标词</th>
              <th>匹配类型</th>
              <th>优先级</th>
              <th>状态</th>
              <th>备注</th>
              <th>更新时间</th>
              <th class="op-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading" class="loading-row">
              <td colspan="9">加载中…</td>
            </tr>
            <tr v-else-if="pageData.records.length === 0" class="empty-row">
              <td colspan="9">暂无数据</td>
            </tr>
            <tr v-for="(row, i) in pageData.records" :key="row.id" class="data-row" :style="{ animationDelay: `${i * 0.04}s` }">
              <td class="domain-cell">{{ row.domain || '—' }}</td>
              <td class="term-cell source">{{ row.sourceTerm }}</td>
              <td class="term-cell target">{{ row.targetTerm }}</td>
              <td>
                <span class="badge" :class="(matchTypeMap[row.matchType] || {}).color || ''">
                  {{ (matchTypeMap[row.matchType] || {}).label || row.matchType }}
                </span>
              </td>
              <td class="priority-cell">{{ row.priority }}</td>
              <td>
                <span class="status-tag" :class="row.enabled ? 'on' : 'off'">
                  <i class="status-dot"></i>
                  {{ row.enabled ? '生效' : '禁用' }}
                </span>
              </td>
              <td class="remark-cell">{{ row.remark || '—' }}</td>
              <td class="time-cell">{{ row.updateTime || '—' }}</td>
              <td class="op-cell">
                <button class="op-btn edit" title="编辑" @click="openEditDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                  </svg>
                  编辑
                </button>
                <button class="op-btn del" title="删除" @click="openDeleteDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M10 11v6M14 11v6" />
                  </svg>
                  删除
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- 分页 -->
      <div class="pagination">
        <div class="page-size">
          <span>每页</span>
          <select v-model="query.size" class="size-select" @change="handleSizeChange(query.size)">
            <option :value="10">10</option>
            <option :value="20">20</option>
            <option :value="50">50</option>
          </select>
          <span>条</span>
        </div>
        <div class="page-btns">
          <button
            class="page-btn"
            :disabled="pageData.current <= 1"
            @click="handlePageChange(pageData.current - 1)"
          >
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m15 18-6-6 6-6" />
            </svg>
          </button>
          <button
            v-for="(btn, idx) in getPageButtons()"
            :key="idx"
            class="page-btn"
            :class="{ active: btn === pageData.current, dots: btn === '...' }"
            :disabled="btn === '...'"
            @click="typeof btn === 'number' && handlePageChange(btn)"
          >
            {{ btn }}
          </button>
          <button
            class="page-btn"
            :disabled="pageData.current >= pageData.pages"
            @click="handlePageChange(pageData.current + 1)"
          >
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m9 18 6-6-6-6" />
            </svg>
          </button>
        </div>
        <span class="page-info">{{ pageData.current }} / {{ pageData.pages || 1 }} 页</span>
      </div>
    </div>

    <!-- 新增 / 编辑弹窗 -->
    <transition name="modal">
      <div v-if="editDialog.open" class="modal-mask" @click.self="editDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">{{ editDialog.isEdit ? '编辑映射' : '新增映射' }}</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>业务域</span>
              <input v-model="editDialog.form.domain" class="tech-input plain" placeholder="选填，如：支付、信贷" />
            </label>
            <label class="m-field">
              <span>原始词 <i class="req">*</i></span>
              <input v-model="editDialog.form.sourceTerm" class="tech-input plain" placeholder="如：花呗" />
            </label>
            <label class="m-field">
              <span>目标词 <i class="req">*</i></span>
              <input v-model="editDialog.form.targetTerm" class="tech-input plain" placeholder="如：蚂蚁花呗" />
            </label>
            <div class="m-row">
              <label class="m-field half">
                <span>匹配类型</span>
                <select v-model="editDialog.form.matchType" class="size-select full">
                  <option v-for="opt in matchTypeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                </select>
              </label>
              <label class="m-field half">
                <span>优先级（越小越高）</span>
                <input v-model.number="editDialog.form.priority" class="tech-input plain" type="number" min="0" />
              </label>
            </div>
            <label class="m-field">
              <span>备注</span>
              <input v-model="editDialog.form.remark" class="tech-input plain" placeholder="选填" />
            </label>
            <label class="switch-field">
              <span>启用状态</span>
              <button
                class="switch"
                :class="{ on: editDialog.form.enabled }"
                type="button"
                role="switch"
                :aria-checked="editDialog.form.enabled"
                @click="editDialog.form.enabled = !editDialog.form.enabled"
              >
                <i class="switch-thumb"></i>
              </button>
              <em>{{ editDialog.form.enabled ? '生效' : '禁用' }}</em>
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
          <h3 class="modal-title">删除确认</h3>
          <div class="modal-body">
            <p class="confirm-text">
              确定删除映射规则
              <strong class="confirm-term">「{{ deleteDialog.sourceTerm }}」</strong>
              吗？该操作为逻辑删除，不可在列表中恢复展示。
            </p>
            <p v-if="deleteDialog.error" class="m-error">{{ deleteDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="deleteDialog.open = false">取消</button>
            <button class="btn-danger" :disabled="deleteDialog.submitting" @click="confirmDelete">
              {{ deleteDialog.submitting ? '删除中…' : '确认删除' }}
            </button>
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

/* ===== 搜索栏 ===== */
.toolbar {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px 18px;
}
.search-box {
  flex: 1;
  position: relative;
  max-width: 420px;
}
.search-icon {
  position: absolute;
  left: 14px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
  pointer-events: none;
}
.search-input {
  padding-left: 42px;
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

/* 源词 → 目标词 高亮 */
.term-cell {
  font-weight: 500;
  white-space: nowrap;
}
/* 业务域列 */
.domain-cell {
  color: var(--text-3);
  font-size: 12.5px;
}

.term-cell.source {
  color: var(--primary);
}
.term-cell.target {
  color: var(--text-1);
}
.term-cell.target::before {
  content: '→ ';
  color: var(--text-3);
  font-weight: 400;
}

/* 匹配类型 badge */
.badge {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 6px;
  font-size: 11.5px;
  white-space: nowrap;
  border: 1px solid transparent;
}
.badge.cyan   { color: #22d3ee; background: rgba(34, 211, 238, 0.1); border-color: rgba(34, 211, 238, 0.22); }
.badge.blue   { color: #3b82f6; background: rgba(59, 130, 246, 0.1); border-color: rgba(59, 130, 246, 0.22); }
.badge.violet { color: #8b5cf6; background: rgba(139, 92, 246, 0.1); border-color: rgba(139, 92, 246, 0.22); }
.badge.amber  { color: #fbbf24; background: rgba(251, 191, 36, 0.1); border-color: rgba(251, 191, 36, 0.22); }

/* 优先级 */
.priority-cell {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  color: var(--text-2);
}

/* 状态标签 */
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

.remark-cell {
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
  font-size: 12.5px;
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
  width: 128px;
}
.op-cell {
  white-space: nowrap;
}
.op-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  margin-right: 6px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: transparent;
  color: var(--text-2);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.18s;
}
.op-btn.edit:hover {
  color: var(--primary);
  border-color: var(--border-strong);
  background: rgba(34, 211, 238, 0.08);
}
.op-btn.del:hover {
  color: var(--danger);
  border-color: rgba(248, 113, 113, 0.45);
  background: rgba(248, 113, 113, 0.08);
}

/* ===== 新增按钮间距 ===== */
.add-btn {
  margin-left: auto;
}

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
.m-field .tech-input {
  margin-top: 2px;
}
.req {
  color: var(--danger);
  font-style: normal;
}
.m-row {
  display: flex;
  gap: 12px;
}
.m-field.half {
  flex: 1;
}
.size-select.full {
  width: 100%;
  height: 44px;
}

/* 启用开关 */
.switch-field {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--text-2);
}
.switch-field em {
  font-style: normal;
  color: var(--text-3);
  font-size: 12px;
}
.switch {
  width: 40px;
  height: 22px;
  border: none;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.25);
  position: relative;
  cursor: pointer;
  transition: background 0.22s;
  padding: 0;
}
.switch.on {
  background: var(--gradient-primary);
  box-shadow: 0 0 10px rgba(34, 211, 238, 0.35);
}
.switch-thumb {
  position: absolute;
  left: 2px;
  top: 2px;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #fff;
  transition: transform 0.22s;
}
.switch.on .switch-thumb {
  transform: translateX(18px);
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
.btn-primary.small {
  height: 38px;
  font-size: 13.5px;
  letter-spacing: 1px;
}
.btn-danger {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 38px;
  padding: 0 18px;
  border: none;
  border-radius: 10px;
  background: linear-gradient(135deg, #f87171, #ef4444);
  color: #fff;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  transition: transform 0.2s, filter 0.2s, box-shadow 0.2s;
  box-shadow: 0 4px 16px rgba(248, 113, 113, 0.3);
}
.btn-danger:hover:not(:disabled) {
  transform: translateY(-1px);
  filter: brightness(1.06);
  box-shadow: 0 6px 22px rgba(248, 113, 113, 0.42);
}
.btn-danger:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

/* 删除确认文案 */
.confirm-text {
  font-size: 13.5px;
  color: var(--text-2);
  line-height: 1.7;
}
.confirm-term {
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

/* 弹窗过渡动画 */
.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.2s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}

/* ===== 分页 ===== */
.pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--border);
}
.page-size {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: var(--text-2);
}
.size-select {
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: rgba(6, 10, 20, 0.6);
  color: var(--text-1);
  font-size: 13px;
  outline: none;
  cursor: pointer;
  transition: border-color 0.2s;
}
.size-select:focus {
  border-color: var(--border-strong);
}
.size-select option {
  background: var(--bg-panel);
}

.page-btns {
  display: flex;
  align-items: center;
  gap: 4px;
}
.page-btn {
  min-width: 32px;
  height: 32px;
  padding: 0 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
  transition: all 0.18s;
}
.page-btn:hover:not(:disabled):not(.dots) {
  border-color: var(--border-strong);
  color: var(--text-1);
  background: var(--bg-hover);
}
.page-btn.active {
  border-color: var(--primary);
  color: var(--primary);
  background: rgba(34, 211, 238, 0.12);
  box-shadow: 0 0 10px rgba(34, 211, 238, 0.2);
}
.page-btn:disabled,
.page-btn.dots {
  cursor: default;
  opacity: 0.4;
}
.page-btn.dots {
  border: none;
  opacity: 0.6;
}

.page-info {
  font-size: 12.5px;
  color: var(--text-3);
  font-family: 'Consolas', monospace;
}

/* 响应式 */
@media (max-width: 900px) {
  .pagination {
    flex-wrap: wrap;
    gap: 10px;
    justify-content: center;
  }
  .page-size {
    order: 3;
  }
}
</style>
