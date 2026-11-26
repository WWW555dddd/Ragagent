<script setup>
import { onMounted, reactive, ref } from 'vue'
import {
  createKnowledgeBaseApi,
  deleteKnowledgeBaseApi,
  getEmbeddingModelsApi,
  getKnowledgeBaseByIdApi,
  getKnowledgeBasesApi,
  renameKnowledgeBaseApi,
} from '@/api/knowledge'

const emit = defineEmits(['open-docs'])

/* 查询参数 */
const query = reactive({
  name: '',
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

/* 系统可用嵌入模型（创建知识库下拉选项，由后端 ai.embedding 配置驱动） */
const embeddingModels = ref([])

/* 拉取系统可用嵌入模型列表 */
async function fetchEmbeddingModels() {
  try {
    embeddingModels.value = (await getEmbeddingModelsApi()) || []
  } catch (e) {
    /* 拦截器已处理弹跳登录等场景；失败时下拉降级为空列表 */
  }
}

/* 下拉选项文案：id（真实模型名 · 向量维度） */
function modelLabel(m) {
  return m.dimension ? `${m.id}（${m.model} · ${m.dimension}d）` : `${m.id}（${m.model}）`
}

/* 时间格式化：兼容毫秒时间戳与 ISO 字符串两种序列化形态 */
function formatTime(value) {
  if (!value) return '—'
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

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
    const data = await getKnowledgeBasesApi({
      current: query.current,
      size: query.size,
      name: query.name || undefined,
    })
    pageData.value = data || pageData.value
  } catch (e) {
    /* 拦截器已处理弹跳登录等场景 */
  } finally {
    loading.value = false
  }
}

/* ========== 创建 / 重命名弹窗 ========== */
const editDialog = reactive({
  open: false,
  isEdit: false,
  id: '',
  embeddingModel: '',
  collectionName: '',
  form: { name: '', embeddingModel: '', collectionName: '' },
  error: '',
  submitting: false,
})

function openCreateDialog() {
  editDialog.open = true
  editDialog.isEdit = false
  editDialog.id = ''
  editDialog.error = ''
  // 嵌入模型为系统指定选项：默认选中 default-model 标记项，无标记时取首项
  const preferred = embeddingModels.value.find((m) => m.defaultModel) || embeddingModels.value[0]
  editDialog.form = { name: '', embeddingModel: preferred ? preferred.id : '', collectionName: '' }
}

function openRenameDialog(row) {
  editDialog.open = true
  editDialog.isEdit = true
  editDialog.id = row.id
  editDialog.embeddingModel = row.embeddingModel || ''
  editDialog.collectionName = row.collectionName || ''
  editDialog.error = ''
  editDialog.form = { name: row.name }
}

async function submitEdit() {
  const { form, isEdit } = editDialog
  if (!form.name.trim()) {
    editDialog.error = '请输入知识库名称'
    return
  }
  if (!isEdit && !form.embeddingModel.trim()) {
    editDialog.error = '请选择嵌入模型'
    return
  }
  if (!isEdit && !form.collectionName.trim()) {
    editDialog.error = '请输入 Collection 名称'
    return
  }
  editDialog.submitting = true
  try {
    if (isEdit) {
      // 重命名：仅提交名称，嵌入模型与 Collection 名称后端不允许修改
      await renameKnowledgeBaseApi(editDialog.id, { name: form.name.trim() })
    } else {
      await createKnowledgeBaseApi({
        name: form.name.trim(),
        embeddingModel: form.embeddingModel.trim(),
        collectionName: form.collectionName.trim(),
      })
    }
    editDialog.open = false
    showResult(isEdit ? '重命名成功' : '创建成功')
    fetchData()
  } catch (e) {
    editDialog.error = e.message || (isEdit ? '重命名失败，请稍后重试' : '创建失败，请稍后重试')
  } finally {
    editDialog.submitting = false
  }
}

/* ========== 详情弹窗 ========== */
const detailDialog = reactive({ open: false, loading: false, error: '', detail: {} })

async function openDetailDialog(row) {
  detailDialog.open = true
  detailDialog.loading = true
  detailDialog.error = ''
  detailDialog.detail = {}
  try {
    // 以后端单查结果为准，可感知列表渲染后被并发删除的知识库
    detailDialog.detail = await getKnowledgeBaseByIdApi(row.id)
  } catch (e) {
    detailDialog.error = e.message || '查询详情失败，请稍后重试'
  } finally {
    detailDialog.loading = false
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
    await deleteKnowledgeBaseApi(deleteDialog.id)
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

onMounted(() => {
  fetchData()
  fetchEmbeddingModels()
})
</script>

<template>
  <div class="page-wrap">
    <!-- 页头 -->
    <header class="page-head fade-up">
      <h2>知识库管理</h2>
      <p>管理知识库的创建、重命名与删除，支持按名称模糊检索</p>
    </header>

    <!-- 搜索栏 -->
    <div class="glass-card toolbar fade-up">
      <div class="search-box">
        <svg class="search-icon" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="8" />
          <path d="m21 21-4.3-4.3" />
        </svg>
        <input
          v-model="query.name"
          class="tech-input search-input"
          placeholder="搜索知识库名称…"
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
        新建知识库
      </button>
    </div>

    <!-- 数据表格 -->
    <div class="glass-card table-card fade-up">
      <div class="table-head">
        <h3>知识库列表</h3>
        <span class="table-count">共 {{ pageData.total }} 个</span>
      </div>

      <div class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>知识库名称</th>
              <th>嵌入模型</th>
              <th>Collection 名称</th>
              <th>文档数量</th>
              <th>创建人</th>
              <th>更新时间</th>
              <th class="op-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading" class="loading-row">
              <td colspan="7">加载中…</td>
            </tr>
            <tr v-else-if="pageData.records.length === 0" class="empty-row">
              <td colspan="7">暂无数据</td>
            </tr>
            <tr v-for="(row, i) in pageData.records" :key="row.id" class="data-row" :style="{ animationDelay: `${i * 0.04}s` }">
              <td class="kb-name-cell">{{ row.name }}</td>
              <td class="mono-cell">{{ row.embeddingModel || '—' }}</td>
              <td class="mono-cell">{{ row.collectionName || '—' }}</td>
              <td class="count-cell">{{ row.documentCount ?? 0 }}</td>
              <td class="creator-cell">{{ row.createdBy || '—' }}</td>
              <td class="time-cell">{{ formatTime(row.updateTime) }}</td>
              <td class="op-cell">
                <button class="op-btn view" title="文档管理" @click="emit('open-docs', { kbId: row.id, kbName: row.name })">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M16 13H8M16 17H8" />
                  </svg>
                  文档
                </button>
                <button class="op-btn view" title="详情" @click="openDetailDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z" /><circle cx="12" cy="12" r="3" />
                  </svg>
                  详情
                </button>
                <button class="op-btn edit" title="重命名" @click="openRenameDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                  </svg>
                  重命名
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

    <!-- 创建 / 重命名弹窗 -->
    <transition name="modal">
      <div v-if="editDialog.open" class="modal-mask" @click.self="editDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">{{ editDialog.isEdit ? '重命名知识库' : '新建知识库' }}</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>知识库名称 <i class="req">*</i></span>
              <input v-model="editDialog.form.name" class="tech-input plain" placeholder="如：员工制度知识库" />
            </label>
            <label v-if="!editDialog.isEdit" class="m-field">
              <span>嵌入模型 <i class="req">*</i></span>
              <select v-model="editDialog.form.embeddingModel" class="size-select full">
                <option v-if="embeddingModels.length === 0" value="" disabled>暂无可选模型，请检查后端 ai.embedding 配置</option>
                <option v-for="m in embeddingModels" :key="m.id" :value="m.id">{{ modelLabel(m) }}</option>
              </select>
              <i class="m-hint">系统指定选项，创建后不可修改</i>
            </label>
            <label v-if="!editDialog.isEdit" class="m-field">
              <span>Collection 名称 <i class="req">*</i></span>
              <input v-model="editDialog.form.collectionName" class="tech-input plain" placeholder="如：kb_employee_policy" />
              <i class="m-hint">全局唯一，创建后不可修改</i>
            </label>
            <template v-else>
              <label class="m-field">
                <span>嵌入模型（不可修改）</span>
                <input class="tech-input plain" :value="editDialog.embeddingModel" disabled />
              </label>
              <label class="m-field">
                <span>Collection 名称（不可修改）</span>
                <input class="tech-input plain" :value="editDialog.collectionName" disabled />
              </label>
            </template>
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

    <!-- 详情弹窗 -->
    <transition name="modal">
      <div v-if="detailDialog.open" class="modal-mask" @click.self="detailDialog.open = false">
        <div class="modal glass-card detail-modal">
          <h3 class="modal-title">知识库详情</h3>
          <div class="modal-body">
            <div v-if="detailDialog.loading" class="detail-loading">加载中…</div>
            <template v-else-if="detailDialog.detail && detailDialog.detail.id">
              <div class="d-row">
                <span>知识库名称</span>
                <strong>{{ detailDialog.detail.name }}</strong>
              </div>
              <div class="d-row">
                <span>嵌入模型</span>
                <code>{{ detailDialog.detail.embeddingModel || '—' }}</code>
              </div>
              <div class="d-row">
                <span>Collection 名称</span>
                <code>{{ detailDialog.detail.collectionName || '—' }}</code>
              </div>
              <div class="d-row">
                <span>创建人</span>
                <em>{{ detailDialog.detail.createdBy || '—' }}</em>
              </div>
              <div class="d-row">
                <span>创建时间</span>
                <em>{{ formatTime(detailDialog.detail.createTime) }}</em>
              </div>
              <div class="d-row">
                <span>更新时间</span>
                <em>{{ formatTime(detailDialog.detail.updateTime) }}</em>
              </div>
            </template>
            <p v-if="detailDialog.error" class="m-error">{{ detailDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-primary small" @click="detailDialog.open = false">关闭</button>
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
              确定删除知识库
              <strong class="confirm-term">「{{ deleteDialog.name }}」</strong>
              吗？该操作为逻辑删除；知识库下存在文档时将无法删除，底层向量空间与存储目录由后台异步清理。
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

/* 知识库名称列 */
.kb-name-cell {
  font-weight: 600;
  white-space: nowrap;
}

/* 嵌入模型 / Collection 名称列 */
.mono-cell {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  font-size: 12.5px;
  color: var(--text-2);
  white-space: nowrap;
}

/* 文档数量列 */
.count-cell {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  color: var(--text-2);
}

/* 创建人列 */
.creator-cell {
  color: var(--text-3);
  font-size: 12.5px;
  white-space: nowrap;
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
  width: 300px;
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
.op-btn.view:hover,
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
.m-field .tech-input:disabled {
  opacity: 0.55;
  cursor: not-allowed;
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
.size-select.full {
  width: 100%;
  height: 44px;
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

/* 详情弹窗 */
.detail-modal {
  width: 460px;
}
.detail-loading {
  text-align: center;
  padding: 24px 0;
  color: var(--text-3);
  font-size: 13.5px;
}
.d-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 9px 2px;
  border-bottom: 1px dashed rgba(148, 163, 184, 0.12);
  font-size: 13px;
  color: var(--text-1);
}
.d-row:last-child {
  border-bottom: none;
}
.d-row span {
  color: var(--text-3);
  flex-shrink: 0;
}
.d-row strong {
  font-weight: 600;
}
.d-row code {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  color: var(--primary);
  word-break: break-all;
  text-align: right;
}
.d-row em {
  font-style: normal;
  color: var(--text-2);
  font-family: 'Consolas', monospace;
  font-size: 12.5px;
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
