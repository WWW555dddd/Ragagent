<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import {
  deleteKnowledgeDocumentApi,
  enableKnowledgeDocumentApi,
  fetchKnowledgeDocumentFileApi,
  getChunkLogsApi,
  getIngestionSpecSchemaApi,
  getKnowledgeDocumentByIdApi,
  getKnowledgeDocumentsApi,
  previewKnowledgeDocumentApi,
  searchKnowledgeDocumentsApi,
  startChunkApi,
  updateKnowledgeDocumentApi,
  uploadKnowledgeDocumentApi,
} from '@/api/knowledgeDocument'

const props = defineProps({
  kbId: { type: String, required: true },
  kbName: { type: String, default: '' },
  initialKeyword: { type: String, default: '' },
})
const emit = defineEmits(['back', 'open-chunks', 'open-docs'])

/* 查询参数 */
const query = reactive({
  keyword: props.initialKeyword || '',
  status: '',
  current: 1,
  size: 10,
})

/* 分页结果 */
const pageData = ref({ records: [], total: 0, size: 10, current: 1, pages: 0 })

const loading = ref(false)

/* 文档状态选项 */
const statusOptions = [
  { value: '', label: '全部状态' },
  { value: 'pending', label: '待处理' },
  { value: 'running', label: '进行中' },
  { value: 'failed', label: '失败' },
  { value: 'success', label: '成功' },
]

const statusLabelMap = { pending: '待处理', running: '进行中', failed: '失败', success: '成功' }

/* 时间格式化 */
function formatTime(value) {
  if (!value) return '—'
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/* 文件大小格式化 */
function formatSize(bytes) {
  if (bytes == null) return '—'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

/* 耗时格式化：ms → s */
function formatDuration(ms) {
  if (ms == null) return '—'
  if (ms < 1000) return `${ms}ms`
  return `${(ms / 1000).toFixed(2)}s`
}

/* 搜索 / 翻页 / 每页条数 */
function handleSearch() {
  query.current = 1
  fetchData()
}
function handlePageChange(page) {
  query.current = page
  fetchData()
}
function handleSizeChange(size) {
  query.size = size
  query.current = 1
  fetchData()
}

/* running 状态静默轮询（3s） */
let pollTimer = null
function schedulePoll() {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  if (pageData.value.records.some((r) => r.status === 'running')) {
    pollTimer = setTimeout(() => fetchData(true), 3000)
  }
}
onUnmounted(() => {
  if (pollTimer) clearTimeout(pollTimer)
})

/* 拉取数据（silent=true 为轮询场景，不闪烁 loading） */
async function fetchData(silent = false) {
  if (!silent) loading.value = true
  try {
    const data = await getKnowledgeDocumentsApi(props.kbId, {
      current: query.current,
      size: query.size,
      status: query.status || undefined,
      keyword: query.keyword || undefined,
    })
    pageData.value = data || pageData.value
  } catch (e) {
    /* 拦截器已处理 */
  } finally {
    if (!silent) loading.value = false
    schedulePoll()
  }
}

/* ========== 摄取配置 schema ========== */
const specSchema = ref(null)

async function fetchSchema() {
  try {
    specSchema.value = await getIngestionSpecSchemaApi()
  } catch (e) {
    /* schema 拉取失败时上传/编辑弹窗给出提示 */
  }
}

/* 整文档不分块哨兵值（默认 -1） */
const sentinel = computed(() => specSchema.value?.wholeDocumentSentinel ?? -1)

/* 默认块预算表单值（来自 schema defaultValue） */
function defaultBudget() {
  const budget = {}
  ;(specSchema.value?.budgetFields || []).forEach((f) => {
    budget[f.key] = f.defaultValue
  })
  return budget
}

/* 根据文件名判断是否需要展示解析档位 */
function showParseProfile(fileName) {
  if (!fileName || !specSchema.value) return false
  const ext = fileName.slice(fileName.lastIndexOf('.') + 1).toLowerCase()
  return (specSchema.value.parseProfileExtensions || []).includes(ext)
}

/* 组装 ingestionSpec JSON 字符串 */
function buildIngestionSpec(form, fileName) {
  const spec = {}
  if (form.wholeDoc) {
    spec.maxChars = sentinel.value
    spec.overlapChars = 0
    spec.rowsPerChunk = sentinel.value
    if (form.budget.toleranceFactor != null) spec.toleranceFactor = form.budget.toleranceFactor
  } else {
    Object.assign(spec, form.budget)
  }
  if (showParseProfile(fileName) && form.parseProfile) {
    spec.parseProfile = form.parseProfile
  }
  return JSON.stringify(spec)
}

/* 解析 ingestionSpec 回填表单 */
function parseIngestionSpec(specStr, form, fileName) {
  form.wholeDoc = false
  form.budget = defaultBudget()
  form.parseProfile = specSchema.value?.parseProfiles?.[0]?.value || ''
  if (!specStr) return
  try {
    const spec = JSON.parse(specStr)
    if (spec.maxChars === sentinel.value) {
      form.wholeDoc = true
      if (spec.toleranceFactor != null) form.budget.toleranceFactor = spec.toleranceFactor
    } else {
      Object.keys(form.budget).forEach((k) => {
        if (spec[k] != null) form.budget[k] = spec[k]
      })
    }
    if (spec.parseProfile && showParseProfile(fileName)) {
      form.parseProfile = spec.parseProfile
    }
  } catch (e) {
    /* 非法 JSON 时使用默认值 */
  }
}

/* ========== 上传弹窗 ========== */
const uploadDialog = reactive({
  open: false,
  file: null,
  fileName: '',
  wholeDoc: false,
  parseProfile: '',
  budget: {},
  error: '',
  submitting: false,
})

function openUploadDialog() {
  if (!specSchema.value) {
    showResult('摄取配置加载失败，请稍后重试')
    return
  }
  uploadDialog.open = true
  uploadDialog.file = null
  uploadDialog.fileName = ''
  uploadDialog.wholeDoc = false
  uploadDialog.parseProfile = specSchema.value.parseProfiles?.[0]?.value || ''
  uploadDialog.budget = defaultBudget()
  uploadDialog.error = ''
}

function handleFileChange(e) {
  const file = e.target.files?.[0]
  uploadDialog.file = file || null
  uploadDialog.fileName = file ? file.name : ''
}

function validateBudget(budget) {
  for (const f of specSchema.value?.budgetFields || []) {
    const v = budget[f.key]
    if (v == null || v === '') return `请填写${f.label}`
    if (f.min != null && v < f.min) return `${f.label}不能小于 ${f.min}`
    if (f.max != null && v > f.max) return `${f.label}不能大于 ${f.max}`
  }
  return ''
}

async function submitUpload() {
  if (!uploadDialog.file) {
    uploadDialog.error = '请选择要上传的文件'
    return
  }
  if (!uploadDialog.wholeDoc) {
    const err = validateBudget(uploadDialog.budget)
    if (err) {
      uploadDialog.error = err
      return
    }
  }
  uploadDialog.submitting = true
  try {
    const fd = new FormData()
    fd.append('file', uploadDialog.file)
    fd.append('sourceType', 'file')
    fd.append('processMode', 'chunk')
    fd.append('ingestionSpec', buildIngestionSpec(uploadDialog, uploadDialog.fileName))
    await uploadKnowledgeDocumentApi(props.kbId, fd)
    uploadDialog.open = false
    showResult('上传成功')
    query.current = 1
    fetchData()
  } catch (e) {
    uploadDialog.error = e.message || '上传失败，请稍后重试'
  } finally {
    uploadDialog.submitting = false
  }
}

/* ========== 编辑弹窗 ========== */
const editDialog = reactive({
  open: false,
  id: '',
  docName: '',
  processMode: 'chunk',
  wholeDoc: false,
  parseProfile: '',
  budget: {},
  error: '',
  submitting: false,
})

async function openEditDialog(row) {
  if (!specSchema.value) {
    showResult('摄取配置加载失败，请稍后重试')
    return
  }
  editDialog.open = true
  editDialog.error = ''
  editDialog.id = row.id
  try {
    const detail = await getKnowledgeDocumentByIdApi(row.id)
    editDialog.docName = detail.docName || ''
    editDialog.processMode = detail.processMode || 'chunk'
    parseIngestionSpec(detail.ingestionSpec, editDialog, detail.docName)
  } catch (e) {
    editDialog.error = e.message || '查询文档详情失败，请稍后重试'
  }
}

async function submitEdit() {
  if (!editDialog.docName.trim()) {
    editDialog.error = '请输入文档名称'
    return
  }
  if (!editDialog.wholeDoc) {
    const err = validateBudget(editDialog.budget)
    if (err) {
      editDialog.error = err
      return
    }
  }
  editDialog.submitting = true
  try {
    await updateKnowledgeDocumentApi(editDialog.id, {
      docName: editDialog.docName.trim(),
      processMode: editDialog.processMode,
      ingestionSpec: buildIngestionSpec(editDialog, editDialog.docName),
    })
    editDialog.open = false
    showResult('更新成功')
    fetchData()
  } catch (e) {
    editDialog.error = e.message || '更新失败，请稍后重试'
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
    detailDialog.detail = await getKnowledgeDocumentByIdApi(row.id)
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
  deleteDialog.name = row.docName
  deleteDialog.error = ''
}

async function confirmDelete() {
  deleteDialog.submitting = true
  try {
    await deleteKnowledgeDocumentApi(deleteDialog.id)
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

/* ========== 启用 / 禁用 ========== */
async function toggleEnable(row) {
  const target = !row.enabled
  try {
    await enableKnowledgeDocumentApi(row.id, target)
    row.enabled = target
    showResult(target ? '已启用' : '已禁用')
  } catch (e) {
    showResult(e.message || '操作失败，请稍后重试')
  }
}

/* ========== 开始分块 ========== */
const chunkDialog = reactive({ open: false, id: '', name: '', error: '', submitting: false })

function openChunkDialog(row) {
  chunkDialog.open = true
  chunkDialog.id = row.id
  chunkDialog.name = row.docName
  chunkDialog.error = ''
}

async function confirmChunk() {
  chunkDialog.submitting = true
  try {
    await startChunkApi(chunkDialog.id)
    chunkDialog.open = false
    showResult('已触发分块，请稍后查看状态')
    fetchData()
  } catch (e) {
    chunkDialog.error = e.message || '触发失败，请稍后重试'
  } finally {
    chunkDialog.submitting = false
  }
}

/* ========== 分块日志弹窗 ========== */
const logDialog = reactive({
  open: false,
  docName: '',
  docId: '',
  loading: false,
  error: '',
  data: { records: [], total: 0, current: 1, size: 10, pages: 0 },
  current: 1,
  size: 10,
})

function openLogDialog(row) {
  logDialog.open = true
  logDialog.docId = row.id
  logDialog.docName = row.docName
  logDialog.current = 1
  logDialog.error = ''
  fetchLogs()
}

async function fetchLogs() {
  logDialog.loading = true
  try {
    const data = await getChunkLogsApi(logDialog.docId, {
      current: logDialog.current,
      size: logDialog.size,
    })
    logDialog.data = data || logDialog.data
  } catch (e) {
    logDialog.error = e.message || '查询日志失败，请稍后重试'
  } finally {
    logDialog.loading = false
  }
}

function handleLogPageChange(page) {
  logDialog.current = page
  fetchLogs()
}

/* ========== 预览弹窗 ========== */
const previewDialog = reactive({ open: false, docName: '', loading: false, error: '', content: '' })

async function openPreviewDialog(row) {
  previewDialog.open = true
  previewDialog.docName = row.docName
  previewDialog.loading = true
  previewDialog.error = ''
  previewDialog.content = ''
  try {
    previewDialog.content = await previewKnowledgeDocumentApi(row.id)
  } catch (e) {
    previewDialog.error = e.message || '预览失败，请稍后重试'
  } finally {
    previewDialog.loading = false
  }
}

/* ========== 源文件 ========== */
async function openSourceFile(row) {
  try {
    const blob = await fetchKnowledgeDocumentFileApi(row.id)
    const url = URL.createObjectURL(blob)
    window.open(url, '_blank')
  } catch (e) {
    showResult(e.message || '获取源文件失败，请稍后重试')
  }
}

/* ========== 全局搜索弹窗 ========== */
const searchDialog = reactive({ open: false, keyword: '', loading: false, error: '', results: [] })

function openSearchDialog() {
  searchDialog.open = true
  searchDialog.keyword = ''
  searchDialog.error = ''
  searchDialog.results = []
}

async function submitGlobalSearch() {
  if (!searchDialog.keyword.trim()) {
    searchDialog.error = '请输入搜索关键字'
    return
  }
  searchDialog.loading = true
  searchDialog.error = ''
  try {
    searchDialog.results = (await searchKnowledgeDocumentsApi({ keyword: searchDialog.keyword.trim(), limit: 20 })) || []
  } catch (e) {
    searchDialog.error = e.message || '搜索失败，请稍后重试'
  } finally {
    searchDialog.loading = false
  }
}

function handleSearchResultClick(item) {
  searchDialog.open = false
  emit('open-docs', { kbId: item.kbId, kbName: item.kbName, keyword: item.docName })
}

/* ========== 结果提示弹窗 ========== */
const resultDialog = reactive({ open: false, message: '' })

function showResult(message) {
  resultDialog.message = message
  resultDialog.open = true
}

/* 生成页码按钮数组（最多展示 7 个，含省略号） */
function getPageButtons(data) {
  const { current, pages } = data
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
  fetchSchema()
})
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
        <h2>文档管理</h2>
        <p>知识库「{{ kbName }}」下的文档上传、分块与启停管理</p>
      </div>
    </header>

    <!-- 工具栏 -->
    <div class="glass-card toolbar fade-up">
      <div class="search-box">
        <svg class="search-icon" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="8" />
          <path d="m21 21-4.3-4.3" />
        </svg>
        <input
          v-model="query.keyword"
          class="tech-input search-input"
          placeholder="搜索文档名称…"
          @keyup.enter="handleSearch"
        />
      </div>
      <select v-model="query.status" class="size-select status-select" @change="handleSearch">
        <option v-for="opt in statusOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
      </select>
      <button class="btn-primary small" @click="handleSearch">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="8" /><path d="m21 21-4.3-4.3" />
        </svg>
        查询
      </button>
      <button class="btn-ghost" @click="openSearchDialog">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5M8 11h6M11 8v6" />
        </svg>
        全局搜索
      </button>
      <button class="btn-primary small add-btn" @click="openUploadDialog">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 16V4m0 0 4 4m-4-4-4 4M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3" />
        </svg>
        上传文档
      </button>
    </div>

    <!-- 数据表格 -->
    <div class="glass-card table-card fade-up">
      <div class="table-head">
        <h3>文档列表</h3>
        <span class="table-count">共 {{ pageData.total }} 个</span>
      </div>

      <div class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>文档名称</th>
              <th>类型</th>
              <th>大小</th>
              <th>块数</th>
              <th>状态</th>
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
              <td class="doc-name-cell">
                <a class="doc-link" @click="openDetailDialog(row)">{{ row.docName }}</a>
              </td>
              <td class="mono-cell">{{ row.fileType || '—' }}</td>
              <td class="count-cell">{{ formatSize(row.fileSize) }}</td>
              <td class="count-cell">{{ row.chunkCount ?? 0 }}</td>
              <td>
                <span class="status-badge" :class="row.status">{{ statusLabelMap[row.status] || row.status || '—' }}</span>
              </td>
              <td>
                <button
                  class="switch"
                  :class="{ on: row.enabled }"
                  :title="row.enabled ? '点击禁用' : '点击启用'"
                  @click="toggleEnable(row)"
                >
                  <span class="switch-dot"></span>
                </button>
              </td>
              <td class="time-cell">{{ formatTime(row.updateTime) }}</td>
              <td class="op-cell">
                <button class="op-btn icon view" title="Chunk 管理" @click="emit('open-chunks', { docId: row.id, docName: row.docName })">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M4 6h16M4 12h16M4 18h10" />
                  </svg>
                </button>
                <button class="op-btn icon view" title="开始分块" :disabled="row.status === 'running'" @click="openChunkDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m6 4 14 8-14 8V4Z" />
                  </svg>
                </button>
                <button class="op-btn icon edit" title="编辑" @click="openEditDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                  </svg>
                </button>
                <button class="op-btn icon view" title="分块日志" @click="openLogDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M16 13H8M16 17H8" />
                  </svg>
                </button>
                <button class="op-btn icon view" title="预览 Markdown" @click="openPreviewDialog(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z" /><circle cx="12" cy="12" r="3" />
                  </svg>
                </button>
                <button class="op-btn icon view" title="源文件" @click="openSourceFile(row)">
                  <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9zM13 2v7h7" />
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
            v-for="(btn, idx) in getPageButtons(pageData)"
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

    <!-- 上传弹窗 -->
    <transition name="modal">
      <div v-if="uploadDialog.open" class="modal-mask" @click.self="uploadDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">上传文档</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>选择文件 <i class="req">*</i></span>
              <input class="tech-input plain file-input" type="file" @change="handleFileChange" />
            </label>
            <label class="m-check">
              <input v-model="uploadDialog.wholeDoc" type="checkbox" />
              <span>整文档不分块</span>
            </label>
            <template v-if="showParseProfile(uploadDialog.fileName)">
              <div class="m-field">
                <span>{{ specSchema?.parseProfileLabel || '解析档位' }}</span>
                <label v-for="p in specSchema?.parseProfiles || []" :key="p.value" class="m-radio">
                  <input v-model="uploadDialog.parseProfile" type="radio" :value="p.value" />
                  <span>{{ p.label }}<i v-if="p.hint" class="m-hint">（{{ p.hint }}）</i></span>
                </label>
              </div>
            </template>
            <template v-if="!uploadDialog.wholeDoc">
              <label v-for="f in specSchema?.budgetFields || []" :key="f.key" class="m-field">
                <span>{{ f.label }}<i v-if="f.min != null && f.max != null" class="m-hint">（{{ f.min }} ~ {{ f.max }}）</i></span>
                <input v-model.number="uploadDialog.budget[f.key]" class="tech-input plain" type="number" :min="f.min" :max="f.max" :placeholder="String(f.defaultValue)" />
                <i v-if="f.hint" class="m-hint">{{ f.hint }}</i>
              </label>
            </template>
            <p v-if="uploadDialog.error" class="m-error">{{ uploadDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="uploadDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="uploadDialog.submitting" @click="submitUpload">
              {{ uploadDialog.submitting ? '上传中…' : '上传' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 编辑弹窗 -->
    <transition name="modal">
      <div v-if="editDialog.open" class="modal-mask" @click.self="editDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">编辑文档</h3>
          <div class="modal-body">
            <label class="m-field">
              <span>文档名称 <i class="req">*</i></span>
              <input v-model="editDialog.docName" class="tech-input plain" placeholder="请输入文档名称" />
            </label>
            <label class="m-check">
              <input v-model="editDialog.wholeDoc" type="checkbox" />
              <span>整文档不分块</span>
            </label>
            <template v-if="showParseProfile(editDialog.docName)">
              <div class="m-field">
                <span>{{ specSchema?.parseProfileLabel || '解析档位' }}</span>
                <label v-for="p in specSchema?.parseProfiles || []" :key="p.value" class="m-radio">
                  <input v-model="editDialog.parseProfile" type="radio" :value="p.value" />
                  <span>{{ p.label }}<i v-if="p.hint" class="m-hint">（{{ p.hint }}）</i></span>
                </label>
              </div>
            </template>
            <template v-if="!editDialog.wholeDoc">
              <label v-for="f in specSchema?.budgetFields || []" :key="f.key" class="m-field">
                <span>{{ f.label }}<i v-if="f.min != null && f.max != null" class="m-hint">（{{ f.min }} ~ {{ f.max }}）</i></span>
                <input v-model.number="editDialog.budget[f.key]" class="tech-input plain" type="number" :min="f.min" :max="f.max" />
                <i v-if="f.hint" class="m-hint">{{ f.hint }}</i>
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
          <h3 class="modal-title">文档详情</h3>
          <div class="modal-body">
            <div v-if="detailDialog.loading" class="detail-loading">加载中…</div>
            <template v-else-if="detailDialog.detail && detailDialog.detail.id">
              <div class="d-row"><span>文档名称</span><strong>{{ detailDialog.detail.docName }}</strong></div>
              <div class="d-row"><span>文件类型</span><code>{{ detailDialog.detail.fileType || '—' }}</code></div>
              <div class="d-row"><span>文件大小</span><em>{{ formatSize(detailDialog.detail.fileSize) }}</em></div>
              <div class="d-row"><span>块数量</span><em>{{ detailDialog.detail.chunkCount ?? 0 }}</em></div>
              <div class="d-row"><span>状态</span><em>{{ statusLabelMap[detailDialog.detail.status] || detailDialog.detail.status || '—' }}</em></div>
              <div class="d-row"><span>启用</span><em>{{ detailDialog.detail.enabled ? '是' : '否' }}</em></div>
              <div class="d-row"><span>处理模式</span><code>{{ detailDialog.detail.processMode || '—' }}</code></div>
              <div class="d-row"><span>调度</span><em>{{ detailDialog.detail.scheduleEnabled ? (detailDialog.detail.scheduleCron || '已启用') : '未启用' }}</em></div>
              <div class="d-row"><span>来源类型</span><code>{{ detailDialog.detail.sourceType || '—' }}</code></div>
              <div class="d-row"><span>创建人</span><em>{{ detailDialog.detail.createdBy || '—' }}</em></div>
              <div class="d-row"><span>创建时间</span><em>{{ formatTime(detailDialog.detail.createTime) }}</em></div>
              <div class="d-row"><span>更新时间</span><em>{{ formatTime(detailDialog.detail.updateTime) }}</em></div>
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
              确定删除文档
              <strong class="confirm-term">「{{ deleteDialog.name }}」</strong>
              吗？该操作为逻辑删除，关联的向量 Chunk 将由后台异步清理。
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

    <!-- 开始分块确认弹窗 -->
    <transition name="modal">
      <div v-if="chunkDialog.open" class="modal-mask" @click.self="chunkDialog.open = false">
        <div class="modal glass-card">
          <h3 class="modal-title">开始分块</h3>
          <div class="modal-body">
            <p class="confirm-text">
              确定对文档
              <strong class="confirm-term primary">「{{ chunkDialog.name }}」</strong>
              触发分块吗？将重新执行抽取文本 → 分块 → 嵌入并写入向量库，过程异步进行。
            </p>
            <p v-if="chunkDialog.error" class="m-error">{{ chunkDialog.error }}</p>
          </div>
          <div class="modal-actions">
            <button class="btn-ghost" @click="chunkDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="chunkDialog.submitting" @click="confirmChunk">
              {{ chunkDialog.submitting ? '触发中…' : '确认触发' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 分块日志弹窗 -->
    <transition name="modal">
      <div v-if="logDialog.open" class="modal-mask" @click.self="logDialog.open = false">
        <div class="modal glass-card log-modal">
          <h3 class="modal-title">分块日志 · {{ logDialog.docName }}</h3>
          <div class="modal-body">
            <div v-if="logDialog.loading" class="detail-loading">加载中…</div>
            <p v-else-if="logDialog.error" class="m-error">{{ logDialog.error }}</p>
            <template v-else>
              <div class="table-scroll">
                <table class="data-table">
                  <thead>
                    <tr>
                      <th>状态</th>
                      <th>模式</th>
                      <th>档位</th>
                      <th>块数</th>
                      <th>抽取</th>
                      <th>分块</th>
                      <th>嵌入</th>
                      <th>落库</th>
                      <th>总耗时</th>
                      <th>开始时间</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-if="logDialog.data.records.length === 0" class="empty-row">
                      <td colspan="10">暂无日志</td>
                    </tr>
                    <tr v-for="log in logDialog.data.records" :key="log.startTime + String(log.totalDuration)">
                      <td><span class="status-badge" :class="log.status">{{ statusLabelMap[log.status] || log.status || '—' }}</span></td>
                      <td class="mono-cell">{{ log.processMode || '—' }}</td>
                      <td class="mono-cell">{{ log.parseProfile || '—' }}</td>
                      <td class="count-cell">{{ log.chunkCount ?? '—' }}</td>
                      <td class="mono-cell">{{ formatDuration(log.extractDuration) }}</td>
                      <td class="mono-cell">{{ formatDuration(log.chunkDuration) }}</td>
                      <td class="mono-cell">{{ formatDuration(log.embedDuration) }}</td>
                      <td class="mono-cell">{{ formatDuration(log.persistDuration) }}</td>
                      <td class="mono-cell">{{ formatDuration(log.totalDuration) }}</td>
                      <td class="time-cell">{{ formatTime(log.startTime) }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div class="pagination slim">
                <div class="page-btns">
                  <button class="page-btn" :disabled="logDialog.data.current <= 1" @click="handleLogPageChange(logDialog.data.current - 1)">
                    <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="m15 18-6-6 6-6" />
                    </svg>
                  </button>
                  <button
                    v-for="(btn, idx) in getPageButtons(logDialog.data)"
                    :key="idx"
                    class="page-btn"
                    :class="{ active: btn === logDialog.data.current, dots: btn === '...' }"
                    :disabled="btn === '...'"
                    @click="typeof btn === 'number' && handleLogPageChange(btn)"
                  >
                    {{ btn }}
                  </button>
                  <button class="page-btn" :disabled="logDialog.data.current >= logDialog.data.pages" @click="handleLogPageChange(logDialog.data.current + 1)">
                    <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="m9 18 6-6-6-6" />
                    </svg>
                  </button>
                </div>
                <span class="page-info">共 {{ logDialog.data.total }} 条 · {{ logDialog.data.current }} / {{ logDialog.data.pages || 1 }} 页</span>
              </div>
            </template>
          </div>
          <div class="modal-actions">
            <button class="btn-primary small" @click="logDialog.open = false">关闭</button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 预览弹窗 -->
    <transition name="modal">
      <div v-if="previewDialog.open" class="modal-mask" @click.self="previewDialog.open = false">
        <div class="modal glass-card preview-modal">
          <h3 class="modal-title">Markdown 预览 · {{ previewDialog.docName }}</h3>
          <div class="modal-body">
            <div v-if="previewDialog.loading" class="detail-loading">加载中…</div>
            <p v-else-if="previewDialog.error" class="m-error">{{ previewDialog.error }}</p>
            <pre v-else class="preview-pre">{{ previewDialog.content || '（空内容）' }}</pre>
          </div>
          <div class="modal-actions">
            <button class="btn-primary small" @click="previewDialog.open = false">关闭</button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 全局搜索弹窗 -->
    <transition name="modal">
      <div v-if="searchDialog.open" class="modal-mask" @click.self="searchDialog.open = false">
        <div class="modal glass-card detail-modal">
          <h3 class="modal-title">全局搜索文档</h3>
          <div class="modal-body">
            <div class="search-row">
              <input
                v-model="searchDialog.keyword"
                class="tech-input plain"
                placeholder="输入文档名称关键字…"
                @keyup.enter="submitGlobalSearch"
              />
              <button class="btn-primary small" :disabled="searchDialog.loading" @click="submitGlobalSearch">
                {{ searchDialog.loading ? '搜索中…' : '搜索' }}
              </button>
            </div>
            <p v-if="searchDialog.error" class="m-error">{{ searchDialog.error }}</p>
            <div v-if="searchDialog.results.length > 0" class="search-results">
              <div
                v-for="item in searchDialog.results"
                :key="item.id"
                class="search-result-item"
                @click="handleSearchResultClick(item)"
              >
                <span class="sr-name">{{ item.docName }}</span>
                <span class="sr-kb">{{ item.kbName }}</span>
              </div>
            </div>
            <p v-else-if="!searchDialog.loading && searchDialog.keyword && !searchDialog.error" class="m-hint center-hint">暂无匹配结果</p>
          </div>
          <div class="modal-actions">
            <button class="btn-primary small" @click="searchDialog.open = false">关闭</button>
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
.status-select {
  height: 40px;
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

.doc-name-cell {
  font-weight: 600;
  max-width: 260px;
}
.doc-link {
  color: var(--text-1);
  cursor: pointer;
  text-decoration: none;
  transition: color 0.18s;
  word-break: break-all;
}
.doc-link:hover {
  color: var(--primary);
}

.mono-cell {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  font-size: 12.5px;
  color: var(--text-2);
  white-space: nowrap;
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

/* 状态徽标 */
.status-badge {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  white-space: nowrap;
  border: 1px solid var(--border);
  color: var(--text-2);
}
.status-badge.success {
  color: #34d399;
  border-color: rgba(52, 211, 153, 0.4);
  background: rgba(52, 211, 153, 0.1);
}
.status-badge.running {
  color: var(--primary);
  border-color: rgba(34, 211, 238, 0.4);
  background: rgba(34, 211, 238, 0.1);
}
.status-badge.failed {
  color: var(--danger);
  border-color: rgba(248, 113, 113, 0.45);
  background: rgba(248, 113, 113, 0.1);
}
.status-badge.pending {
  color: #fbbf24;
  border-color: rgba(251, 191, 36, 0.4);
  background: rgba(251, 191, 36, 0.1);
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
  width: 250px;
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
.op-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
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
.m-field .tech-input:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.file-input {
  padding: 10px 14px;
  font-size: 12.5px;
}
.m-check,
.m-radio {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-2);
  cursor: pointer;
}
.m-check input,
.m-radio input {
  accent-color: var(--primary);
}
.m-radio {
  margin-top: 4px;
}
.m-hint {
  font-size: 12px;
  font-style: normal;
  color: var(--text-3);
}
.center-hint {
  text-align: center;
  padding: 12px 0;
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
  text-align: right;
  word-break: break-all;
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

/* 分块日志弹窗 */
.log-modal {
  width: 960px;
}
.pagination.slim {
  margin-top: 12px;
  padding-top: 12px;
}

/* 预览弹窗 */
.preview-modal {
  width: 760px;
}
.preview-pre {
  max-height: 56vh;
  overflow: auto;
  padding: 14px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(6, 10, 20, 0.6);
  color: var(--text-2);
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
}

/* 全局搜索 */
.search-row {
  display: flex;
  gap: 10px;
}
.search-row .tech-input {
  flex: 1;
}
.search-results {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 320px;
  overflow-y: auto;
}
.search-result-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.18s;
}
.search-result-item:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}
.sr-name {
  font-size: 13px;
  color: var(--text-1);
  word-break: break-all;
}
.sr-kb {
  flex-shrink: 0;
  font-size: 11.5px;
  color: var(--primary);
  border: 1px solid rgba(34, 211, 238, 0.35);
  border-radius: 999px;
  padding: 2px 9px;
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
