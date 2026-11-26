<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import {
  batchEnableKnowledgeChunksApi,
  createKnowledgeChunkApi,
  deleteKnowledgeChunkApi,
  enableKnowledgeChunkApi,
  getKnowledgeChunksApi,
  updateKnowledgeChunkApi,
} from '@/api/knowledgeChunk'

const props = defineProps({
  docId: { type: String, required: true },
  docName: { type: String, default: '' },
})
const emit = defineEmits(['back'])

/* 查询参数 */
const query = reactive({
  enabled: '',
  current: 1,
  size: 10,
})

/* 分页结果 */
const pageData = ref({ records: [], total: 0, size: 10, current: 1, pages: 0 })

const loading = ref(false)

/* 启用筛选选项 */
const enabledOptions = [
  { value: '', label: '全部' },
  { value: 1, label: '启用' },
  { value: 0, label: '禁用' },
]

/* 选中项（当前页） */
const selectedIds = ref([])

const allChecked = computed(() => {
  const records = pageData.value.records
  return records.length > 0 && records.every((r) => selectedIds.value.includes(r.id))
})

function toggleAll() {
  const records = pageData.value.records
  if (allChecked.value) {
    const pageIds = new Set(records.map((r) => r.id))
    selectedIds.value = selectedIds.value.filter((id) => !pageIds.has(id))
  } else {
    const merged = new Set([...selectedIds.value, ...records.map((r) => r.id)])
    selectedIds.value = Array.from(merged)
  }
}

function toggleOne(id) {
  const idx = selectedIds.value.indexOf(id)
  if (idx >= 0) selectedIds.value.splice(idx, 1)
  else selectedIds.value.push(id)
}

/* 时间格式化 */
function formatTime(value) {
  if (!value) return '—'
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/* 内容截断展示 */
function truncate(content) {
  if (!content) return '—'
  return content.length > 80 ? `${content.slice(0, 80)}…` : content
}

/* 翻页 / 每页条数 */
function handlePageChange(page) {
  query.current = page
  fetchData()
}
function handleSizeChange(size) {
  query.size = size
  query.current = 1
  fetchData()
}
function handleFilterChange() {
  query.current = 1
  fetchData()
}

/* 拉取数据 */
async function fetchData() {
  loading.value = true
  try {
    const data = await getKnowledgeChunksApi(props.docId, {
      current: query.current,
      size: query.size,
      enabled: query.enabled === '' ? undefined : query.enabled,
    })
    pageData.value = data || pageData.value
    // 翻页/筛选后剔除已不在当前结果集的选中项
    const ids = new Set(pageData.value.records.map((r) => r.id))
    selectedIds.value = selectedIds.value.filter((id) => ids.has(id))
  } catch (e) {
    /* 拦截器已处理 */
  } finally {
    loading.value = false
  }
}

/* ========== 新增弹窗 ========== */
const createDialog = reactive({ open: false, content: '', index: null, error: '', submitting: false })

function openCreateDialog() {
  createDialog.open = true
  createDialog.content = ''
  createDialog.index = null
  createDialog.error = ''
}

async function submitCreate() {
  if (!createDialog.content.trim()) {
    createDialog.error = '请输入 Chunk 内容'
    return
  }
  createDialog.submitting = true
  try {
    const body = { content: createDialog.content.trim() }
    if (createDialog.index !== null && createDialog.index !== '') {
      body.index = Number(createDialog.index)
    }
    await createKnowledgeChunkApi(props.docId, body)
    createDialog.open = false
    showResult('新增成功')
    fetchData()
  } catch (e) {
    createDialog.error = e.message || '新增失败，请稍后重试'
  } finally {
    createDialog.submitting = false
  }
}

/* ========== 编辑弹窗 ========== */
const editDialog = reactive({ open: false, chunkId: '', content: '', error: '', submitting: false })

function openEditDialog(row) {
  editDialog.open = true
  editDialog.chunkId = row.id
  editDialog.content = row.content || ''
  editDialog.error = ''
}

async function submitEdit() {
  if (!editDialog.content.trim()) {
    editDialog.error = '请输入 Chunk 内容'
    return
  }
  editDialog.submitting = true
  try {
    await updateKnowledgeChunkApi(props.docId, editDialog.chunkId, { content: editDialog.content.trim() })
    editDialog.open = false
    showResult('更新成功')
    fetchData()
  } catch (e) {
    editDialog.error = e.message || '更新失败，请稍后重试'
  } finally {
    editDialog.submitting = false
  }
}

/* ========== 删除确认弹窗 ========== */
const deleteDialog = reactive({ open: false, chunkId: '', index: null, error: '', submitting: false })

function openDeleteDialog(row) {
  deleteDialog.open = true
  deleteDialog.chunkId = row.id
  deleteDialog.index = row.chunkIndex
  deleteDialog.error = ''
}

async function confirmDelete() {
  deleteDialog.submitting = true
  try {
    await deleteKnowledgeChunkApi(props.docId, deleteDialog.chunkId)
    deleteDialog.open = false
    showResult('删除成功')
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

/* ========== 单条启用 / 禁用 ========== */
async function toggleEnable(row) {
  const target = row.enabled !== 1
  try {
    await enableKnowledgeChunkApi(props.docId, row.id, target)
    row.enabled = target ? 1 : 0
    showResult(target ? '已启用' : '已禁用')
  } catch (e) {
    showResult(e.message || '操作失败，请稍后重试')
  }
}

/* ========== 批量启用 / 禁用 ========== */
const batchDialog = reactive({ open: false, value: true, useSelection: false, count: 0, error: '', submitting: false })

function openBatchDialog(value) {
  batchDialog.open = true
  batchDialog.value = value
  batchDialog.useSelection = selectedIds.value.length > 0
  batchDialog.count = selectedIds.value.length
  batchDialog.error = ''
}

async function confirmBatch() {
  batchDialog.submitting = true
  try {
    const ids = batchDialog.useSelection ? selectedIds.value : null
    await batchEnableKnowledgeChunksApi(props.docId, ids, batchDialog.value)
    batchDialog.open = false
    showResult(batchDialog.value ? '批量启用成功' : '批量禁用成功')
    selectedIds.value = []
    fetchData()
  } catch (e) {
    batchDialog.error = e.message || '批量操作失败，请稍后重试'
  } finally {
    batchDialog.submitting = false
  }
}

/* ========== 结果提示弹窗 ========== */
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
      <button class="back-btn" @click="emit('back')">
        <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="m15 18-6-6 6-6" />
        </svg>
        返回
      </button>
      <div>
        <h2>Chunk 管理</h2>
        <p>文档「{{ docName }}」的分块内容维护，支持新增、编辑、删除与启停</p>
      </div>
    </header>

    <!-- 工具栏 -->
    <div class="glass-card toolbar fade-up">
      <select v-model="query.enabled" class="size-select filter-select" @change="handleFilterChange">
        <option v-for="opt in enabledOptions" :key="String(opt.value)" :value="opt.value">{{ opt.label }}</option>
      </select>
      <button class="btn-ghost" :disabled="pageData.records.length === 0" @click="openBatchDialog(true)">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="m5 12.5 4.5 4.5L19 7.5" />
        </svg>
        批量启用
      </button>
      <button class="btn-ghost" :disabled="pageData.records.length === 0" @click="openBatchDialog(false)">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="9" /><path d="m8 8 8 8" />
        </svg>
        批量禁用
      </button>
      <span v-if="selectedIds.length > 0" class="selected-tip">已选 {{ selectedIds.length }} 项</span>
      <button class="btn-primary small add-btn" @click="openCreateDialog">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 5v14M5 12h14" />
        </svg>
        新增 Chunk
      </button>
    </div>

    <!-- 数据表格 -->
    <div class="glass-card table-card fade-up">
      <div class="table-head">
        <h3>Chunk 列表</h3>
        <span class="table-count">共 {{ pageData.total }} 条</span>
      </div>

      <div class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th class="check-col">
                <input type="checkbox" :checked="allChecked" :disabled="pageData.records.length === 0" @change="toggleAll" />
              </th>
              <th>序号</th>
              <th>内容</th>
              <th>字符数</th>
              <th>Token 数</th>
              <th>启用</th>
              <th>更新时间</th>
              <th class="op-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading" class="loading-row">
              <td colspan="8">加载中…</td>
            </tr>
            <tr v-else-if="pageData.records.length === 0" class="empty-row">
              <td colspan="8">暂无数据</td>
            </tr>
            <tr v-for="(row, i) in pageData.records" :key="row.id" class="data-row" :style="{ animationDelay: `${i * 0.04}s` }">
              <td class="check-col">
                <input type="checkbox" :checked="selectedIds.includes(row.id)" @change="toggleOne(row.id)" />
              </td>
              <td class="count-cell">{{ row.chunkIndex }}</td>
              <td class="content-cell" :title="row.content">{{ truncate(row.content) }}</td>
              <td class="count-cell">{{ row.charCount ?? '—' }}</td>
              <td class="count-cell">{{ row.tokenCount ?? '—' }}</td>
              <td>
                <button
                  class="switch"
                  :class="{ on: row.enabled === 1 }"
                  :title="row.enabled === 1 ? '点击禁用' : '点击启用'"
                  @click="toggleEnable(row)"
                >
                  <span class="switch-dot"></span>
                </button>
              </td>
              <td class="time-cell">{{ formatTime(row.updateTime) }}</td>
              <td class="op-cell">
                <button class="op-btn icon edit" title="编辑" @click="openEditDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                  </svg>
                </button>
                <button class="op-btn icon del" title="删除" @click="openDeleteDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M10 11v6M14 11v6" />
                  </svg>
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
          <button class="page-btn" :disabled="pageData.current <= 1" @click="handlePageChange(pageData.current - 1)">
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
          <button class="page-btn" :disabled="pageData.current >= pageData.pages" @click="handlePageChange(pageData.current + 1)">
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m9 18 6-6-6-6" />
            </svg>
          </button>
        </div>
        <span class="page-info">{{ pageData.current }} / {{ pageData.pages || 1 }} 页</span>
      </div>
    </div>

    <!-- 新增弹窗 -->
    <transition name="modal">
      <div v-if="createDialog.open" class="modal-mask" @click.self="createDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">新增 Chunk</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>内容 <i class="req">*</i></span>
              <textarea v-model="createDialog.content" class="tech-input plain content-area" rows="7" placeholder="请输入 Chunk 文本内容"></textarea>
            </label>
            <label class="m-field">
              <span>插入位置（可选）</span>
              <input v-model="createDialog.index" class="tech-input plain" type="number" min="0" placeholder="留空则追加到末尾" />
              <i class="m-hint">指定后插入到该序号位置，后续 Chunk 序号自动后移</i>
            </label>
            <p v-if="createDialog.error" class="m-error">{{ createDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="createDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="createDialog.submitting" @click="submitCreate">
              {{ createDialog.submitting ? '保存中…' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 编辑弹窗 -->
    <transition name="modal">
      <div v-if="editDialog.open" class="modal-mask" @click.self="editDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">编辑 Chunk</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>内容 <i class="req">*</i></span>
              <textarea v-model="editDialog.content" class="tech-input plain content-area" rows="9" placeholder="请输入 Chunk 文本内容"></textarea>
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
              确定删除序号为
              <strong class="confirm-term">{{ deleteDialog.index }}</strong>
              的 Chunk 吗？删除后将同步从向量库移除。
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

    <!-- 批量操作确认弹窗 -->
    <transition name="modal">
      <div v-if="batchDialog.open" class="modal-mask" @click.self="batchDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">{{ batchDialog.value ? '批量启用' : '批量禁用' }}</h3>
          <div class="modal-body">
            <p class="confirm-text">
              <template v-if="batchDialog.useSelection">
                确定{{ batchDialog.value ? '启用' : '禁用' }}选中的
                <strong class="confirm-term primary">{{ batchDialog.count }}</strong>
                条 Chunk 吗？
              </template>
              <template v-else>
                当前未选中任何 Chunk，确定对
                <strong class="confirm-term">全部 Chunk</strong>
                执行{{ batchDialog.value ? '启用' : '禁用' }}吗？
              </template>
            </p>
            <p v-if="batchDialog.error" class="m-error">{{ batchDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="batchDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="batchDialog.submitting" @click="confirmBatch">
              {{ batchDialog.submitting ? '执行中…' : '确认执行' }}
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

.page-head {
  display: flex;
  align-items: flex-start;
  gap: 14px;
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
.back-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 34px;
  padding: 0 12px;
  margin-top: 2px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: transparent;
  color: var(--text-2);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 0.2s;
  flex-shrink: 0;
}
.back-btn:hover {
  color: var(--primary);
  border-color: var(--border-strong);
  background: rgba(34, 211, 238, 0.08);
}

/* ===== 工具栏 ===== */
.toolbar {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px 18px;
}
.filter-select {
  height: 40px;
  min-width: 110px;
}
.selected-tip {
  font-size: 12.5px;
  color: var(--primary);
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

.check-col {
  width: 40px;
  text-align: center;
}
.check-col input {
  accent-color: var(--primary);
  cursor: pointer;
}

.content-cell {
  max-width: 460px;
  color: var(--text-2);
  font-size: 12.5px;
  word-break: break-all;
  white-space: normal;
  line-height: 1.6;
}
.count-cell {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  color: var(--text-2);
}
.time-cell {
  color: var(--text-3);
  font-size: 12px;
  white-space: nowrap;
  font-family: 'Consolas', monospace;
}

.loading-row td,
.empty-row td {
  text-align: center;
  padding: 36px 0;
  color: var(--text-3);
  font-size: 14px;
}

/* 启用开关 */
.switch {
  position: relative;
  width: 38px;
  height: 20px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: rgba(6, 10, 20, 0.6);
  cursor: pointer;
  transition: all 0.2s;
  padding: 0;
}
.switch-dot {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--text-3);
  transition: all 0.2s;
}
.switch.on {
  border-color: rgba(34, 211, 238, 0.5);
  background: rgba(34, 211, 238, 0.18);
}
.switch.on .switch-dot {
  left: 20px;
  background: var(--primary);
  box-shadow: 0 0 8px rgba(34, 211, 238, 0.6);
}

/* ===== 操作列 ===== */
.op-col {
  width: 110px;
}
.op-cell {
  white-space: nowrap;
}
.op-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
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
.op-btn.icon {
  width: 30px;
  padding: 0;
  margin-right: 5px;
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

/* ===== 弹窗 ===== */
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
.content-area {
  resize: vertical;
  min-height: 120px;
  font-family: inherit;
  line-height: 1.6;
}
.m-hint {
  font-size: 12px;
  font-style: normal;
  color: var(--text-3);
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
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 38px;
  padding: 0 16px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: transparent;
  color: var(--text-2);
  font-size: 13.5px;
  cursor: pointer;
  transition: color 0.2s, border-color 0.2s, opacity 0.2s;
}
.btn-ghost:hover:not(:disabled) {
  color: var(--text-1);
  border-color: var(--border-strong);
}
.btn-ghost:disabled {
  opacity: 0.4;
  cursor: not-allowed;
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

.confirm-text {
  font-size: 13.5px;
  color: var(--text-2);
  line-height: 1.7;
}
.confirm-term {
  color: var(--danger);
}
.confirm-term.primary {
  color: var(--primary);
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
