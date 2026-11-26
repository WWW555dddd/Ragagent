<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import {
  createIntentNodeApi,
  deleteIntentNodeApi,
  disableIntentNodesApi,
  enableIntentNodesApi,
  getIntentTreeApi,
  updateIntentNodeApi,
} from '@/api/intent'
import { getKnowledgeBasesApi } from '@/api/knowledge'

const LEVEL_META = {
  0: { label: '领域', code: 'DOMAIN', color: 'domain' },
  1: { label: '分类', code: 'CATEGORY', color: 'category' },
  2: { label: '主题', code: 'TOPIC', color: 'topic' },
}

const KIND_META = {
  0: { label: '知识库', code: 'KB', color: 'kb' },
  1: { label: '系统对话', code: 'SYSTEM', color: 'system' },
  2: { label: '工具调用', code: 'MCP', color: 'mcp' },
}

const tree = ref([])
const loading = ref(false)
const error = ref('')
const selectedCode = ref('')
const searchText = ref('')
const levelFilter = ref('all')
const kindFilter = ref('all')
const expandedCodes = reactive(new Set())
const knowledgeBases = ref([])
const knowledgeLoading = ref(false)
const actionLoading = ref(false)
const notice = reactive({ open: false, message: '', error: false })
let noticeTimer = null

const editor = reactive({
  open: false,
  mode: 'create',
  nodeId: '',
  error: '',
  saving: false,
  originalEnabled: true,
  form: emptyForm(),
})

const deleteDialog = reactive({
  open: false,
  node: null,
  descendantNames: [],
  submitting: false,
  error: '',
})

const filterActive = computed(
  () =>
    Boolean(searchText.value.trim()) ||
    levelFilter.value !== 'all' ||
    kindFilter.value !== 'all',
)

const stats = computed(() => {
  const result = {
    total: 0,
    domain: 0,
    category: 0,
    topic: 0,
    kb: 0,
    system: 0,
    mcp: 0,
  }
  walk(tree.value, (node) => {
    result.total += 1
    if (node.level === 0) result.domain += 1
    if (node.level === 1) result.category += 1
    if (node.level === 2) result.topic += 1
    if (node.kind === 0) result.kb += 1
    if (node.kind === 1) result.system += 1
    if (node.kind === 2) result.mcp += 1
  })
  return result
})

const filteredTree = computed(() => filterNodes(tree.value))

const treeRows = computed(() => {
  const rows = []
  appendRows(filteredTree.value, 0, rows)
  return rows
})

const selectedNode = computed(() => findNode(tree.value, selectedCode.value))

const selectedExamples = computed(() =>
  parseExamples(selectedNode.value?.examples),
)

const selectedCollections = computed(() => {
  const node = selectedNode.value
  if (!node) return []
  const names = Array.isArray(node.collectionNames)
    ? node.collectionNames.filter(Boolean)
    : []
  if (names.length) return [...new Set(names)]
  return node.collectionName ? [node.collectionName] : []
})

const displayedNodeCount = computed(() => treeRows.value.length)

const parentOptions = computed(() => {
  const level = Number(editor.form.level)
  const expectedParentLevel = level - 1
  if (expectedParentLevel < 0) return []
  const excluded = new Set()
  if (editor.mode === 'edit') {
    const currentNode = findNode(tree.value, editor.form.intentCode)
    if (currentNode) {
      collectSubtree(currentNode).forEach((node) => excluded.add(node.intentCode))
    }
  }
  const options = []
  walk(tree.value, (node) => {
    if (node.level === expectedParentLevel && !excluded.has(node.intentCode)) {
      options.push(node)
    }
  })
  return options
})

const collectionOptions = computed(() =>
  knowledgeBases.value
    .filter((item) => item.collectionName)
    .map((item) => ({
      id: item.id,
      name: item.name,
      collectionName: item.collectionName,
      documentCount: item.documentCount ?? 0,
    })),
)

function filterNodes(nodes) {
  if (!Array.isArray(nodes)) return []
  return nodes.flatMap((node) => {
    const children = filterNodes(node.children)
    if (!filterActive.value) return [{ ...node, children }]

    const selfMatches = matchesFilters(node)
    if (selfMatches || children.length) return [{ ...node, children }]
    return []
  })
}

function matchesFilters(node) {
  const query = searchText.value.trim().toLowerCase()
  const matchesQuery =
    !query ||
    [node.name, node.intentCode, node.description, node.examples]
      .filter(Boolean)
      .some((value) => String(value).toLowerCase().includes(query))
  const matchesLevel =
    levelFilter.value === 'all' || String(node.level) === String(levelFilter.value)
  const matchesKind =
    kindFilter.value === 'all' || String(node.kind) === String(kindFilter.value)
  return matchesQuery && matchesLevel && matchesKind
}

function appendRows(nodes, depth, rows) {
  for (const node of nodes) {
    const children = Array.isArray(node.children) ? node.children : []
    rows.push({ ...node, depth, hasChildren: children.length > 0 })
    if (children.length && (filterActive.value || expandedCodes.has(node.intentCode))) {
      appendRows(children, depth + 1, rows)
    }
  }
}

function walk(nodes, visitor) {
  if (!Array.isArray(nodes)) return
  for (const node of nodes) {
    visitor(node)
    walk(node.children, visitor)
  }
}

function findNode(nodes, code) {
  if (!Array.isArray(nodes)) return null
  for (const node of nodes) {
    if (node.intentCode === code) return node
    const child = findNode(node.children, code)
    if (child) return child
  }
  return null
}

function normalizeTree(nodes) {
  if (!Array.isArray(nodes)) return []
  return nodes.map((node) => ({
    ...node,
    children: normalizeTree(node.children),
  }))
}

function emptyForm(overrides = {}) {
  return {
    intentCode: '',
    name: '',
    level: 0,
    parentCode: '',
    description: '',
    examplesText: '',
    kind: 0,
    collectionNames: [],
    topK: '',
    mcpToolId: '',
    sortOrder: 0,
    enabled: true,
    promptSnippet: '',
    promptTemplate: '',
    paramPromptTemplate: '',
    ...overrides,
  }
}

function collectSubtree(node) {
  if (!node) return []
  const result = [node]
  for (const child of node.children || []) result.push(...collectSubtree(child))
  return result
}

function openCreate(parent = null) {
  if (parent && parent.level >= 2) {
    showNotice('TOPIC 已是最末级，不能再添加子节点', true)
    return
  }
  const level = parent ? parent.level + 1 : 0
  editor.open = true
  editor.mode = 'create'
  editor.nodeId = ''
  editor.error = ''
  editor.saving = false
  editor.originalEnabled = true
  editor.form = emptyForm({
    level,
    parentCode: parent?.intentCode || '',
    kind: parent?.kind === 1 ? 1 : 0,
    sortOrder: nextSortOrder(parent),
    collectionNames:
      level === 2 && parent?.kind !== 1 && collectionOptions.value[0]
        ? [collectionOptions.value[0].collectionName]
        : [],
  })
}

function openEdit(node) {
  if (!node) return
  editor.open = true
  editor.mode = 'edit'
  editor.nodeId = node.id
  editor.error = ''
  editor.saving = false
  editor.originalEnabled = node.enabled !== 0
  editor.form = emptyForm({
    intentCode: node.intentCode,
    name: node.name || '',
    level: node.level ?? 0,
    parentCode: node.parentCode || '',
    description: node.description || '',
    examplesText: parseExamples(node.examples).join('\n'),
    kind: node.kind ?? 0,
    collectionNames: Array.isArray(node.collectionNames)
      ? [...node.collectionNames]
      : node.collectionName
        ? [node.collectionName]
        : [],
    topK: node.topK ?? '',
    mcpToolId: node.mcpToolId || '',
    sortOrder: node.sortOrder ?? 0,
    enabled: node.enabled !== 0,
    promptSnippet: node.promptSnippet || '',
    promptTemplate: node.promptTemplate || '',
    paramPromptTemplate: node.paramPromptTemplate || '',
  })
}

function nextSortOrder(parent) {
  const siblings = parent
    ? findNode(tree.value, parent.intentCode)?.children || []
    : tree.value
  const max = siblings.reduce(
    (current, node) => Math.max(current, Number(node.sortOrder) || 0),
    0,
  )
  return max + 10
}

function handleLevelChange() {
  if (Number(editor.form.level) === 0) {
    editor.form.parentCode = ''
  } else if (
    !parentOptions.value.some((node) => node.intentCode === editor.form.parentCode)
  ) {
    editor.form.parentCode = parentOptions.value[0]?.intentCode || ''
  }
}

function handleKindChange() {
  if (Number(editor.form.kind) !== 0) {
    editor.form.collectionNames = []
    editor.form.topK = ''
  }
  if (Number(editor.form.kind) !== 2) {
    editor.form.mcpToolId = ''
  }
  if (
    Number(editor.form.kind) === 0 &&
    Number(editor.form.level) === 2 &&
    editor.form.collectionNames.length === 0 &&
    collectionOptions.value[0]
  ) {
    editor.form.collectionNames = [collectionOptions.value[0].collectionName]
  }
}

function toggleCollection(collectionName) {
  const selected = new Set(editor.form.collectionNames)
  if (selected.has(collectionName)) selected.delete(collectionName)
  else selected.add(collectionName)
  editor.form.collectionNames = [...selected]
}

function validateEditor() {
  const form = editor.form
  if (!form.name.trim()) return '请输入节点名称'
  if (editor.mode === 'create' && !form.intentCode.trim()) return '请输入意图标识'
  if (Number(form.level) > 0 && !form.parentCode) return '请选择合法的父节点'
  if (
    Number(form.level) > 0 &&
    !parentOptions.value.some((node) => node.intentCode === form.parentCode)
  ) {
    return '父节点与当前层级不匹配'
  }
  if (
    Number(form.level) === 2 &&
    Number(form.kind) === 0 &&
    form.collectionNames.length === 0
  ) {
    return 'TOPIC 级知识库节点必须至少绑定一个知识库'
  }
  if (Number(form.kind) === 2 && !form.mcpToolId.trim()) {
    return 'MCP 节点必须填写工具 ID'
  }
  if (form.topK !== '' && Number(form.topK) <= 0) {
    return 'TopK 必须大于 0'
  }
  return ''
}

function buildEditorPayload() {
  const form = editor.form
  return {
    intentCode: form.intentCode.trim(),
    name: form.name.trim(),
    level: Number(form.level),
    parentCode: Number(form.level) === 0 ? '' : form.parentCode,
    description: form.description.trim(),
    examples: form.examplesText
      .split(/\r?\n/)
      .map((item) => item.trim())
      .filter(Boolean),
    kind: Number(form.kind),
    collectionNames:
      Number(form.kind) === 0 ? [...form.collectionNames] : [],
    topK:
      Number(form.kind) === 0
        ? form.topK !== ''
          ? Number(form.topK)
          : editor.mode === 'edit'
            ? 0
            : null
        : editor.mode === 'edit'
          ? 0
          : null,
    mcpToolId: Number(form.kind) === 2 ? form.mcpToolId.trim() : '',
    sortOrder: Number(form.sortOrder) || 0,
    enabled: form.enabled ? 1 : 0,
    promptSnippet: form.promptSnippet.trim(),
    promptTemplate: form.promptTemplate.trim(),
    paramPromptTemplate: form.paramPromptTemplate.trim(),
  }
}

async function saveNode() {
  const validationError = validateEditor()
  if (validationError) {
    editor.error = validationError
    return
  }
  editor.saving = true
  editor.error = ''
  const payload = buildEditorPayload()
  if (
    editor.mode === 'edit' &&
    editor.form.enabled === editor.originalEnabled
  ) {
    delete payload.enabled
  }
  try {
    let selected = editor.form.intentCode
    if (editor.mode === 'create') {
      await createIntentNodeApi(payload)
    } else {
      delete payload.intentCode
      await updateIntentNodeApi(editor.nodeId, payload)
    }
    editor.open = false
    await loadTree(selected)
    showNotice(editor.mode === 'create' ? '节点已新增，树关系已刷新' : '节点已更新')
  } catch (error) {
    editor.error = error.message || '保存失败，请稍后重试'
  } finally {
    editor.saving = false
  }
}

function openDelete(node) {
  const descendants = collectSubtree(node).filter(
    (item) => item.intentCode !== node.intentCode,
  )
  Object.assign(deleteDialog, {
    open: true,
    node,
    descendantNames: descendants.map((item) => item.name),
    submitting: false,
    error: '',
  })
}

async function confirmDelete() {
  if (!deleteDialog.node) return
  deleteDialog.submitting = true
  deleteDialog.error = ''
  const parentCode = deleteDialog.node.parentCode
  const deletedName = deleteDialog.node.name
  try {
    await deleteIntentNodeApi(deleteDialog.node.id)
    deleteDialog.open = false
    await loadTree(parentCode || '')
    showNotice(`「${deletedName}」及其后代节点已删除`)
  } catch (error) {
    deleteDialog.error = error.message || '删除失败，请稍后重试'
  } finally {
    deleteDialog.submitting = false
  }
}

async function toggleEnabled(node) {
  if (!node || actionLoading.value) return
  actionLoading.value = true
  try {
    if (node.enabled === 0) {
      await enableIntentNodesApi([node.id])
      showNotice(`「${node.name}」的父级路径和后代子树已启用`)
    } else {
      await disableIntentNodesApi([node.id])
      showNotice(`「${node.name}」及其后代节点已停用`)
    }
    await loadTree(node.intentCode)
  } catch (error) {
    showNotice(error.message || '状态更新失败', true)
  } finally {
    actionLoading.value = false
  }
}

function showNotice(message, error = false) {
  if (noticeTimer) window.clearTimeout(noticeTimer)
  notice.message = message
  notice.error = error
  notice.open = true
  noticeTimer = window.setTimeout(() => {
    notice.open = false
  }, 2600)
}

function toggleNode(row) {
  if (!row.hasChildren) return
  if (expandedCodes.has(row.intentCode)) {
    expandedCodes.delete(row.intentCode)
  } else {
    expandedCodes.add(row.intentCode)
  }
}

function selectNode(row) {
  selectedCode.value = row.intentCode
}

function expandAll() {
  expandedCodes.clear()
  walk(tree.value, (node) => {
    if (node.children?.length) expandedCodes.add(node.intentCode)
  })
}

function collapseAll() {
  expandedCodes.clear()
}

function resetFilters() {
  searchText.value = ''
  levelFilter.value = 'all'
  kindFilter.value = 'all'
}

async function loadTree(preferredCode = '') {
  loading.value = true
  error.value = ''
  const previousCode = preferredCode || selectedCode.value
  try {
    const data = await getIntentTreeApi()
    tree.value = normalizeTree(data)
    expandAll()
    if (!findNode(tree.value, previousCode)) {
      selectedCode.value = firstSelectableCode(tree.value)
    }
  } catch (e) {
    error.value = e.message || '意图树加载失败'
  } finally {
    loading.value = false
  }
}

async function loadKnowledgeBases() {
  knowledgeLoading.value = true
  try {
    const records = []
    let current = 1
    let pages = 1
    do {
      const page = await getKnowledgeBasesApi({ current, size: 100 })
      records.push(...(page?.records || []))
      pages = Number(page?.pages || 1)
      current += 1
    } while (current <= pages)
    knowledgeBases.value = records
  } catch {
    knowledgeBases.value = []
  } finally {
    knowledgeLoading.value = false
  }
}

function firstSelectableCode(nodes) {
  if (!Array.isArray(nodes)) return ''
  return nodes[0]?.intentCode || ''
}

function parseExamples(value) {
  if (!value) return []
  try {
    const parsed = JSON.parse(value)
    return Array.isArray(parsed) ? parsed.filter(Boolean) : [String(parsed)]
  } catch {
    return String(value)
      .split(/\r?\n/)
      .map((item) => item.trim())
      .filter(Boolean)
  }
}

function levelMeta(level) {
  return LEVEL_META[level] || { label: '未知层级', code: 'UNKNOWN', color: 'unknown' }
}

function kindMeta(kind) {
  return KIND_META[kind] || { label: '未配置', code: 'UNKNOWN', color: 'unknown' }
}

function childCount(node) {
  return Array.isArray(node.children) ? node.children.length : 0
}

function collectionCount(node) {
  if (Array.isArray(node.collectionNames) && node.collectionNames.length) {
    return node.collectionNames.length
  }
  return node.collectionName ? 1 : 0
}

onMounted(() => {
  loadTree()
  loadKnowledgeBases()
})

onBeforeUnmount(() => {
  if (noticeTimer) window.clearTimeout(noticeTimer)
})
</script>

<template>
  <div class="intent-page">
    <header class="page-head fade-up">
      <div>
        <div class="title-row">
          <h2>意图树配置</h2>
          <span class="readonly-badge">Tree Console</span>
        </div>
        <p>按“领域 → 分类 → 主题”组织问题，并通过 KB、SYSTEM、MCP 决定命中后的处理方式</p>
      </div>
      <div class="header-actions">
        <button class="btn-primary small" @click="openCreate()">
          <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M12 5v14M5 12h14" />
          </svg>
          新增根节点
        </button>
        <button class="header-btn" :disabled="loading" @click="loadTree()">
          <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" :class="{ spinning: loading }">
            <path d="M20 11a8 8 0 1 0-2.3 6" /><path d="M20 4v7h-7" />
          </svg>
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </header>

    <section class="stat-strip fade-up">
      <div class="stat-chip total">
        <span>全部节点</span>
        <b>{{ stats.total }}</b>
      </div>
      <div class="stat-chip domain">
        <span>DOMAIN</span>
        <b>{{ stats.domain }}</b>
      </div>
      <div class="stat-chip category">
        <span>CATEGORY</span>
        <b>{{ stats.category }}</b>
      </div>
      <div class="stat-chip topic">
        <span>TOPIC</span>
        <b>{{ stats.topic }}</b>
      </div>
      <div class="kind-summary">
        <span class="kind-pill kb">KB {{ stats.kb }}</span>
        <span class="kind-pill system">SYSTEM {{ stats.system }}</span>
        <span class="kind-pill mcp">MCP {{ stats.mcp }}</span>
      </div>
    </section>

    <div v-if="error" class="error-banner fade-up">
      <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <circle cx="12" cy="12" r="9" /><path d="M12 8v5M12 16h.01" />
      </svg>
      <span>{{ error }}</span>
      <button @click="loadTree()">重试</button>
    </div>

    <section class="tree-layout fade-up">
      <div class="glass-card tree-panel">
        <div class="tree-toolbar">
          <label class="search-field">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
            </svg>
            <input v-model="searchText" placeholder="搜索名称、编码、描述或示例…" />
          </label>
          <select v-model="levelFilter" class="filter-select">
            <option value="all">全部层级</option>
            <option value="0">DOMAIN · 领域</option>
            <option value="1">CATEGORY · 分类</option>
            <option value="2">TOPIC · 主题</option>
          </select>
          <select v-model="kindFilter" class="filter-select">
            <option value="all">全部类型</option>
            <option value="0">KB · 知识库</option>
            <option value="1">SYSTEM · 系统对话</option>
            <option value="2">MCP · 工具调用</option>
          </select>
          <button class="tool-btn" title="展开全部" @click="expandAll">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="m8 10 4 4 4-4M8 6l4 4 4-4" />
            </svg>
          </button>
          <button class="tool-btn" title="收起全部" @click="collapseAll">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="m8 14 4-4 4 4M8 18l4-4 4 4" />
            </svg>
          </button>
        </div>

        <div class="tree-toolbar-meta">
          <span>
            当前展示 <b>{{ displayedNodeCount }}</b> / {{ stats.total }} 个节点
          </span>
          <button v-if="filterActive" class="text-btn" @click="resetFilters">清除筛选</button>
        </div>

        <div class="tree-scroll">
          <div v-if="loading && tree.length === 0" class="state-box">
            <span class="loading-ring"></span>
            <p>正在加载意图树…</p>
          </div>

          <div v-else-if="tree.length === 0" class="state-box">
            <div class="empty-icon">
              <svg viewBox="0 0 24 24" width="32" height="32" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 3v6m0 0-4-4m4 4 4-4M5 15l7-4 7 4M5 15l-3 5h20l-3-5M8 20h8" />
              </svg>
            </div>
            <h3>暂无意图树数据</h3>
            <p>数据库中还没有启用的意图节点。</p>
          </div>

          <div v-else-if="treeRows.length === 0" class="state-box">
            <h3>没有匹配的节点</h3>
            <p>请调整关键词或筛选条件。</p>
            <button class="btn-ghost small" @click="resetFilters">重置筛选</button>
          </div>

          <div v-else class="tree-list">
            <div
              v-for="row in treeRows"
              :key="row.intentCode"
              class="tree-row"
              :class="{
                selected: selectedNode?.intentCode === row.intentCode,
                muted: row.enabled === 0,
                [`level-${row.level}`]: true,
              }"
              :style="{ '--depth': row.depth }"
              @click="selectNode(row)"
            >
              <span class="indent-guide"></span>
              <button
                v-if="row.hasChildren"
                class="expand-btn"
                :class="{ open: filterActive || expandedCodes.has(row.intentCode) }"
                type="button"
                @click.stop="toggleNode(row)"
              >
                <svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m9 18 6-6-6-6" />
                </svg>
              </button>
              <span v-else class="leaf-spacer"></span>

              <span class="node-marker" :class="kindMeta(row.kind).color"></span>
              <div class="node-main">
                <div class="node-title">
                  <strong>{{ row.name }}</strong>
                  <span class="level-badge" :class="levelMeta(row.level).color">
                    {{ levelMeta(row.level).code }}
                  </span>
                  <span class="kind-badge" :class="kindMeta(row.kind).color">
                    {{ kindMeta(row.kind).code }}
                  </span>
                  <span v-if="childCount(row)" class="child-count">{{ childCount(row) }} 子节点</span>
                </div>
                <p class="node-code">{{ row.intentCode }}</p>
              </div>

              <div class="node-extra">
                <span v-if="row.level === 2 && row.kind === 0" class="extra-text">
                  {{ collectionCount(row) }} 个 Collection
                </span>
                <span v-if="parseExamples(row.examples).length" class="extra-text">
                  {{ parseExamples(row.examples).length }} 个示例
                </span>
                <span class="status-dot" :class="{ off: row.enabled === 0 }"></span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <aside class="glass-card details-panel">
        <template v-if="selectedNode">
          <div class="details-head">
            <div class="details-icon" :class="kindMeta(selectedNode.kind).color">
              <svg v-if="selectedNode.kind === 0" viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M4 19V5a2 2 0 0 1 2-2h13v18H6a2 2 0 0 1-2-2Zm0 0a2 2 0 0 1 2-2h13" />
              </svg>
              <svg v-else-if="selectedNode.kind === 1" viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <rect x="4" y="6" width="16" height="13" rx="4" /><path d="M9 11h.01M15 11h.01M9 15h6M12 2v4" />
              </svg>
              <svg v-else viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14.7 6.3a4 4 0 0 0-5 5L4 17l3 3 5.7-5.7a4 4 0 0 0 5-5l-2.3 2.3-3-3Z" />
              </svg>
            </div>
            <div class="details-title">
              <h3>{{ selectedNode.name }}</h3>
              <code>{{ selectedNode.intentCode }}</code>
            </div>
          </div>

          <div class="details-badges">
            <span class="level-badge" :class="levelMeta(selectedNode.level).color">
              {{ levelMeta(selectedNode.level).label }} · {{ levelMeta(selectedNode.level).code }}
            </span>
            <span class="kind-badge" :class="kindMeta(selectedNode.kind).color">
              {{ kindMeta(selectedNode.kind).label }} · {{ kindMeta(selectedNode.kind).code }}
            </span>
            <span class="enable-badge" :class="{ off: selectedNode.enabled === 0 }">
              {{ selectedNode.enabled === 0 ? '已停用' : '已启用' }}
            </span>
          </div>

          <div class="details-actions">
            <button
              v-if="selectedNode.level < 2"
              class="detail-action add"
              @click="openCreate(selectedNode)"
            >
              <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M12 5v14M5 12h14" />
              </svg>
              添加子节点
            </button>
            <button class="detail-action edit" @click="openEdit(selectedNode)">
              <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
              </svg>
              编辑
            </button>
            <button
              class="detail-action toggle"
              :disabled="actionLoading"
              @click="toggleEnabled(selectedNode)"
            >
              {{ selectedNode.enabled === 0 ? '启用' : '停用' }}
            </button>
            <button class="detail-action delete" @click="openDelete(selectedNode)">
              删除
            </button>
          </div>

          <p class="details-desc">
            {{ selectedNode.description || '该节点暂未填写语义描述。' }}
          </p>

          <dl class="info-grid">
            <div>
              <dt>父节点</dt>
              <dd>{{ selectedNode.parentCode || '根节点' }}</dd>
            </div>
            <div>
              <dt>排序</dt>
              <dd>{{ selectedNode.sortOrder ?? '—' }}</dd>
            </div>
            <div>
              <dt>知识库 TopK</dt>
              <dd>{{ selectedNode.topK ?? '默认' }}</dd>
            </div>
            <div>
              <dt>子节点</dt>
              <dd>{{ childCount(selectedNode) }}</dd>
            </div>
          </dl>

          <section v-if="selectedCollections.length" class="detail-section">
            <h4>绑定知识库</h4>
            <div class="tag-list">
              <span v-for="collection in selectedCollections" :key="collection" class="collection-tag">
                {{ collection }}
              </span>
            </div>
            <p v-if="selectedNode.kbId" class="detail-note">KB ID · {{ selectedNode.kbId }}</p>
          </section>

          <section v-if="selectedExamples.length" class="detail-section">
            <h4>示例问题</h4>
            <ul class="example-list">
              <li v-for="example in selectedExamples" :key="example">{{ example }}</li>
            </ul>
          </section>

          <section v-if="selectedNode.promptSnippet" class="detail-section">
            <h4>规则片段</h4>
            <p class="prompt-text">{{ selectedNode.promptSnippet }}</p>
          </section>

          <section v-if="selectedNode.promptTemplate" class="detail-section">
            <h4>场景提示词</h4>
            <pre class="prompt-template">{{ selectedNode.promptTemplate }}</pre>
          </section>

          <section v-if="selectedNode.mcpToolId" class="detail-section">
            <h4>MCP 工具</h4>
            <span class="collection-tag">{{ selectedNode.mcpToolId }}</span>
          </section>

          <div class="details-footer">
            <span>节点 ID</span>
            <code>{{ selectedNode.id }}</code>
          </div>
        </template>

        <div v-else class="details-empty">
          <svg viewBox="0 0 24 24" width="34" height="34" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
            <path d="M4 4v6h6M20 20v-6h-6M4 10a10 10 0 0 0 0 10M20 14A10 10 0 0 1 10 14" />
          </svg>
          <p>选择左侧节点查看详情</p>
        </div>
      </aside>
    </section>

    <transition name="modal">
      <div v-if="editor.open" class="modal-mask" @click.self="editor.open = false">
        <div class="modal glass-card editor-modal">
          <div class="editor-head">
            <div>
              <h3 class="modal-title">{{ editor.mode === 'create' ? '新增意图节点' : '编辑意图节点' }}</h3>
              <p>节点层级决定树中位置，节点类型决定命中后的执行方式。</p>
            </div>
            <button class="close-btn" @click="editor.open = false">关闭</button>
          </div>

          <div class="editor-body">
            <section class="form-section">
              <h4>基本信息</h4>
              <div class="form-grid two">
                <label class="form-field">
                  <span>节点名称 <i class="required">*</i></span>
                  <input v-model="editor.form.name" class="tech-input plain" placeholder="如：项目预算咨询" />
                </label>
                <label class="form-field">
                  <span>意图标识 <i class="required">*</i></span>
                  <input
                    v-model="editor.form.intentCode"
                    class="tech-input plain mono"
                    :readonly="editor.mode === 'edit'"
                    placeholder="如：project-budget"
                  />
                </label>
              </div>

              <div class="form-grid three">
                <label class="form-field">
                  <span>层级 <i class="required">*</i></span>
                  <select v-model="editor.form.level" class="tech-select" @change="handleLevelChange">
                    <option :value="0">DOMAIN · 领域</option>
                    <option :value="1">CATEGORY · 分类</option>
                    <option :value="2">TOPIC · 主题</option>
                  </select>
                </label>
                <label class="form-field">
                  <span>父节点</span>
                  <select
                    v-model="editor.form.parentCode"
                    class="tech-select"
                    :disabled="Number(editor.form.level) === 0"
                  >
                    <option value="">{{ Number(editor.form.level) === 0 ? '无（根节点）' : '请选择父节点' }}</option>
                    <option v-for="node in parentOptions" :key="node.intentCode" :value="node.intentCode">
                      {{ node.name }} · {{ node.intentCode }}
                    </option>
                  </select>
                </label>
                <label class="form-field">
                  <span>类型 <i class="required">*</i></span>
                  <select v-model="editor.form.kind" class="tech-select" @change="handleKindChange">
                    <option :value="0">KB · 知识库问答</option>
                    <option :value="1">SYSTEM · 系统对话</option>
                    <option :value="2">MCP · 工具调用</option>
                  </select>
                </label>
              </div>

              <label class="form-field">
                <span>语义描述</span>
                <textarea v-model="editor.form.description" class="tech-input plain form-textarea" rows="3" placeholder="描述该节点负责识别哪些用户问题"></textarea>
              </label>
            </section>

            <section class="form-section">
              <h4>类型配置</h4>

              <div v-if="Number(editor.form.kind) === 0" class="kind-config">
                <div class="config-title">
                  <span>绑定知识库 Collection</span>
                  <em v-if="Number(editor.form.level) < 2">父级节点通常不执行检索，建议仅在 TOPIC 绑定知识库。</em>
                </div>
                <div v-if="knowledgeLoading" class="inline-hint">正在加载知识库…</div>
                <div v-else-if="collectionOptions.length === 0" class="inline-warning">暂无可用知识库</div>
                <div v-else class="collection-options">
                  <label
                    v-for="item in collectionOptions"
                    :key="item.collectionName"
                    class="collection-option"
                    :class="{ checked: editor.form.collectionNames.includes(item.collectionName) }"
                  >
                    <input
                      type="checkbox"
                      :checked="editor.form.collectionNames.includes(item.collectionName)"
                      @change="toggleCollection(item.collectionName)"
                    />
                    <span class="check-mark"></span>
                    <span class="collection-main">
                      <strong>{{ item.name }}</strong>
                      <code>{{ item.collectionName }}</code>
                    </span>
                    <span class="collection-docs">{{ item.documentCount }} 文档</span>
                  </label>
                </div>
                <div class="form-grid two compact-grid">
                  <label class="form-field">
                    <span>检索 TopK</span>
                    <input v-model="editor.form.topK" class="tech-input plain" type="number" min="1" placeholder="留空使用默认值" />
                  </label>
                </div>
              </div>

              <div v-else-if="Number(editor.form.kind) === 1" class="kind-config system-config">
                <p>SYSTEM 节点不执行向量检索或工具调用，由场景提示词直接回答。</p>
              </div>

              <div v-else class="kind-config mcp-config">
                <label class="form-field">
                  <span>MCP 工具 ID <i class="required">*</i></span>
                  <input v-model="editor.form.mcpToolId" class="tech-input plain mono" placeholder="如：attendance_query" />
                </label>
              </div>
            </section>

            <section class="form-section">
              <h4>示例与提示词</h4>
              <label class="form-field">
                <span>示例问题</span>
                <textarea v-model="editor.form.examplesText" class="tech-input plain form-textarea" rows="3" placeholder="每行一个示例问题"></textarea>
              </label>
              <label class="form-field">
                <span>规则片段</span>
                <textarea v-model="editor.form.promptSnippet" class="tech-input plain form-textarea" rows="3" placeholder="回答该意图时使用的短规则"></textarea>
              </label>
              <label class="form-field">
                <span>场景提示词模板</span>
                <textarea v-model="editor.form.promptTemplate" class="tech-input plain form-textarea mono" rows="5" placeholder="可选，完整场景提示词"></textarea>
              </label>
              <label v-if="Number(editor.form.kind) === 2" class="form-field">
                <span>参数提取提示词模板</span>
                <textarea v-model="editor.form.paramPromptTemplate" class="tech-input plain form-textarea mono" rows="5" placeholder="MCP 参数提取提示词"></textarea>
              </label>
            </section>

            <section class="form-section">
              <h4>运行配置</h4>
              <div class="form-grid two">
                <label class="form-field">
                  <span>排序值（越小越靠前）</span>
                  <input v-model="editor.form.sortOrder" class="tech-input plain" type="number" />
                </label>
                <label class="switch-form-field">
                  <span>节点状态</span>
                  <button
                    class="switch"
                    :class="{ on: editor.form.enabled }"
                    type="button"
                    role="switch"
                    :aria-checked="editor.form.enabled"
                    @click="editor.form.enabled = !editor.form.enabled"
                  >
                    <i class="switch-thumb"></i>
                  </button>
                  <em>{{ editor.form.enabled ? '启用' : '停用' }}</em>
                </label>
              </div>
            </section>

            <p v-if="editor.error" class="form-error">{{ editor.error }}</p>
          </div>

          <div class="editor-actions">
            <span class="form-tip">新增或调整父子关系后，树会自动重新加载。</span>
            <button class="btn-ghost" @click="editor.open = false">取消</button>
            <button class="btn-primary small" :disabled="editor.saving" @click="saveNode">
              {{ editor.saving ? '保存中…' : '保存节点' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <transition name="modal">
      <div v-if="deleteDialog.open" class="modal-mask" @click.self="deleteDialog.open = false">
        <div class="modal glass-card delete-modal">
          <div class="danger-icon">
            <svg viewBox="0 0 24 24" width="25" height="25" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 9v4M12 17h.01" /><path d="M10.3 3.9 2.5 18a2 2 0 0 0 1.7 3h15.6a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z" />
            </svg>
          </div>
          <h3 class="modal-title center">级联删除确认</h3>
          <p class="delete-copy">
            即将删除「{{ deleteDialog.node?.name }}」。
            <span v-if="deleteDialog.descendantNames.length">
              同时级联删除其 {{ deleteDialog.descendantNames.length }} 个后代节点：
              {{ deleteDialog.descendantNames.slice(0, 5).join('、') }}
              <template v-if="deleteDialog.descendantNames.length > 5"> 等</template>。
            </span>
            <span v-else>该节点没有子节点。</span>
            此操作为逻辑删除，节点将不再展示。
          </p>
          <p v-if="deleteDialog.error" class="form-error">{{ deleteDialog.error }}</p>
          <div class="modal-actions center">
            <button class="btn-ghost" @click="deleteDialog.open = false">取消</button>
            <button class="btn-danger small" :disabled="deleteDialog.submitting" @click="confirmDelete">
              {{ deleteDialog.submitting ? '删除中…' : '确认级联删除' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <transition name="notice">
      <div v-if="notice.open" class="notice-toast" :class="{ error: notice.error }">
        <svg v-if="!notice.error" viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="m5 12.5 4.5 4.5L19 7.5" />
        </svg>
        <svg v-else viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="12" cy="12" r="9" /><path d="M12 8v5M12 16h.01" />
        </svg>
        {{ notice.message }}
      </div>
    </transition>
  </div>
</template>

<style scoped>
.intent-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
  min-height: 100%;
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
  letter-spacing: 0.5px;
}
.page-head p {
  margin-top: 6px;
  color: var(--text-3);
  font-size: 12.5px;
}
.readonly-badge {
  padding: 3px 8px;
  border: 1px solid rgba(34, 211, 238, 0.2);
  border-radius: 999px;
  color: var(--primary);
  background: rgba(34, 211, 238, 0.06);
  font-size: 9.5px;
  letter-spacing: 1px;
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 9px;
}
.btn-primary.small {
  height: 38px;
  padding: 0 15px;
  font-size: 12.5px;
  letter-spacing: 0.5px;
}
.header-btn {
  height: 38px;
  padding: 0 13px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(148, 163, 184, 0.04);
  color: var(--text-2);
  font-size: 12px;
  cursor: pointer;
  transition: 0.2s;
}
.header-btn:hover:not(:disabled) {
  color: var(--primary);
  border-color: var(--border-strong);
}
.header-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.spinning {
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}

.stat-strip {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.stat-chip {
  min-width: 100px;
  height: 46px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 0 13px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(15, 25, 45, 0.55);
}
.stat-chip span {
  color: var(--text-3);
  font-size: 10px;
  letter-spacing: 0.5px;
}
.stat-chip b {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  font-size: 16px;
}
.stat-chip.total b { color: var(--text-1); }
.stat-chip.domain b { color: #22d3ee; }
.stat-chip.category b { color: #60a5fa; }
.stat-chip.topic b { color: #a78bfa; }
.kind-summary {
  margin-left: auto;
  display: flex;
  gap: 7px;
}
.kind-pill {
  padding: 4px 9px;
  border-radius: 999px;
  font-size: 9.5px;
  letter-spacing: 0.4px;
  border: 1px solid var(--border);
}
.kind-pill.kb { color: #22d3ee; background: rgba(34, 211, 238, 0.06); }
.kind-pill.system { color: #a78bfa; background: rgba(167, 139, 250, 0.07); }
.kind-pill.mcp { color: #fbbf24; background: rgba(251, 191, 36, 0.06); }

.error-banner {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 13px;
  border: 1px solid rgba(248, 113, 113, 0.24);
  border-radius: 10px;
  color: #fecaca;
  background: rgba(127, 29, 29, 0.12);
  font-size: 12px;
}
.error-banner button {
  margin-left: auto;
  border: none;
  background: transparent;
  color: #fca5a5;
  cursor: pointer;
}

.tree-layout {
  flex: 1;
  min-height: 600px;
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(320px, 0.8fr);
  gap: 16px;
}
.tree-panel {
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.details-panel {
  min-width: 0;
  padding: 20px;
  overflow-y: auto;
}

.tree-toolbar {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 14px 15px;
  border-bottom: 1px solid var(--border);
}
.search-field {
  flex: 1;
  min-width: 180px;
  position: relative;
}
.search-field svg {
  position: absolute;
  left: 12px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
}
.search-field input {
  width: 100%;
  height: 36px;
  padding: 0 12px 0 36px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-1);
  font-size: 12px;
  outline: none;
}
.search-field input:focus {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 3px rgba(34, 211, 238, 0.08);
}
.filter-select {
  height: 36px;
  padding: 0 30px 0 10px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-2);
  font-size: 11px;
  outline: none;
}
.tool-btn {
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.tool-btn:hover {
  color: var(--primary);
  border-color: var(--border-strong);
}
.tree-toolbar-meta {
  min-height: 39px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px;
  border-bottom: 1px solid var(--border);
  color: var(--text-3);
  font-size: 10.5px;
}
.tree-toolbar-meta b {
  color: var(--text-2);
  font-family: 'Consolas', monospace;
}
.text-btn {
  border: none;
  background: transparent;
  color: var(--primary);
  font-size: 10.5px;
  cursor: pointer;
}

.tree-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 8px;
}
.tree-list {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.tree-row {
  --indent-width: calc(var(--depth) * 22px);
  position: relative;
  min-height: 52px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px 7px calc(9px + var(--indent-width));
  border: 1px solid transparent;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.18s, border-color 0.18s;
}
.tree-row:hover {
  background: var(--bg-hover);
}
.tree-row.selected {
  border-color: rgba(34, 211, 238, 0.22);
  background: linear-gradient(90deg, rgba(34, 211, 238, 0.09), rgba(59, 130, 246, 0.035));
}
.tree-row.muted {
  opacity: 0.48;
}
.tree-row.level-0 {
  margin-top: 5px;
  background: rgba(148, 163, 184, 0.035);
}
.tree-row.level-1 {
  min-height: 48px;
}
.tree-row.level-2 {
  min-height: 44px;
}
.indent-guide {
  position: absolute;
  left: calc(20px + var(--indent-width));
  top: 0;
  bottom: 0;
  width: 1px;
  background: rgba(148, 163, 184, 0.12);
  opacity: 0;
}
.tree-row:not(.level-0) .indent-guide {
  opacity: 1;
}
.expand-btn,
.leaf-spacer {
  width: 19px;
  height: 19px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}
.expand-btn {
  border: none;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
  transition: transform 0.18s, color 0.18s;
}
.expand-btn.open {
  transform: rotate(90deg);
  color: var(--primary);
}
.node-marker {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: 50%;
}
.node-marker.kb { background: #22d3ee; box-shadow: 0 0 8px rgba(34, 211, 238, 0.65); }
.node-marker.system { background: #a78bfa; box-shadow: 0 0 8px rgba(167, 139, 250, 0.55); }
.node-marker.mcp { background: #fbbf24; box-shadow: 0 0 8px rgba(251, 191, 36, 0.5); }
.node-main {
  flex: 1;
  min-width: 0;
}
.node-title {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}
.node-title strong {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-1);
  font-size: 13px;
  font-weight: 600;
}
.node-code {
  margin-top: 2px;
  color: var(--text-3);
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  font-size: 9.5px;
}
.level-badge,
.kind-badge,
.enable-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 2px 6px;
  border: 1px solid var(--border);
  border-radius: 5px;
  font-size: 8.5px;
  white-space: nowrap;
}
.level-badge.domain { color: #22d3ee; border-color: rgba(34, 211, 238, 0.2); }
.level-badge.category { color: #60a5fa; border-color: rgba(96, 165, 250, 0.2); }
.level-badge.topic { color: #a78bfa; border-color: rgba(167, 139, 250, 0.2); }
.kind-badge.kb { color: #67e8f9; }
.kind-badge.system { color: #c4b5fd; }
.kind-badge.mcp { color: #fcd34d; }
.kind-badge.unknown,
.level-badge.unknown { color: var(--text-3); }
.child-count {
  color: var(--text-3);
  font-size: 9px;
  white-space: nowrap;
}
.node-extra {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-shrink: 0;
}
.extra-text {
  color: var(--text-3);
  font-size: 9.5px;
  white-space: nowrap;
}
.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
  box-shadow: 0 0 6px rgba(52, 211, 153, 0.7);
}
.status-dot.off {
  background: var(--text-3);
  box-shadow: none;
}

.state-box {
  min-height: 350px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-3);
  text-align: center;
}
.state-box h3 {
  color: var(--text-1);
  font-size: 15px;
}
.state-box p {
  font-size: 12px;
}
.empty-icon {
  width: 66px;
  height: 66px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 20px;
  color: var(--primary);
  background: rgba(34, 211, 238, 0.05);
}
.loading-ring {
  width: 26px;
  height: 26px;
  border: 2px solid rgba(34, 211, 238, 0.16);
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 0.75s linear infinite;
}
.btn-ghost.small {
  height: 34px;
  padding: 0 14px;
}

.details-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.details-icon {
  width: 43px;
  height: 43px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--border);
  border-radius: 12px;
}
.details-icon.kb { color: var(--primary); background: rgba(34, 211, 238, 0.07); border-color: rgba(34, 211, 238, 0.2); }
.details-icon.system { color: #a78bfa; background: rgba(167, 139, 250, 0.07); border-color: rgba(167, 139, 250, 0.2); }
.details-icon.mcp { color: #fbbf24; background: rgba(251, 191, 36, 0.06); border-color: rgba(251, 191, 36, 0.18); }
.details-title {
  min-width: 0;
}
.details-title h3 {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 16px;
}
.details-title code {
  display: block;
  margin-top: 4px;
  color: var(--text-3);
  font-family: 'Consolas', monospace;
  font-size: 10px;
}
.details-badges {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 16px;
}
.details-actions {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
  margin-top: 15px;
  padding-bottom: 15px;
  border-bottom: 1px solid var(--border);
}
.detail-action {
  height: 31px;
  padding: 0 10px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-size: 10.5px;
  cursor: pointer;
  transition: 0.18s;
}
.detail-action:hover:not(:disabled) {
  border-color: var(--border-strong);
  color: var(--text-1);
}
.detail-action.add {
  color: var(--primary);
  border-color: rgba(34, 211, 238, 0.2);
  background: rgba(34, 211, 238, 0.045);
}
.detail-action.delete {
  margin-left: auto;
  color: #fca5a5;
}
.detail-action.delete:hover {
  border-color: rgba(248, 113, 113, 0.3);
  background: rgba(127, 29, 29, 0.1);
}
.detail-action:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.enable-badge {
  color: var(--success);
  border-color: rgba(52, 211, 153, 0.18);
  background: rgba(52, 211, 153, 0.05);
}
.enable-badge.off {
  color: var(--text-3);
  background: transparent;
}
.details-desc {
  margin-top: 16px;
  padding: 12px 13px;
  border-left: 2px solid rgba(34, 211, 238, 0.35);
  border-radius: 0 8px 8px 0;
  background: rgba(148, 163, 184, 0.035);
  color: var(--text-2);
  font-size: 12px;
  line-height: 1.7;
}
.info-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 1px;
  margin-top: 16px;
  border: 1px solid var(--border);
  border-radius: 10px;
  overflow: hidden;
  background: var(--border);
}
.info-grid > div {
  padding: 10px 11px;
  background: #0b1425;
}
.info-grid dt {
  color: var(--text-3);
  font-size: 9.5px;
}
.info-grid dd {
  margin-top: 4px;
  color: var(--text-1);
  font-family: 'Consolas', monospace;
  font-size: 11px;
  overflow-wrap: anywhere;
}
.detail-section {
  margin-top: 19px;
}
.detail-section h4 {
  margin-bottom: 9px;
  color: var(--text-2);
  font-size: 11.5px;
  letter-spacing: 0.3px;
}
.tag-list {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.collection-tag {
  display: inline-flex;
  padding: 4px 8px;
  border: 1px solid rgba(34, 211, 238, 0.18);
  border-radius: 6px;
  color: var(--primary);
  background: rgba(34, 211, 238, 0.05);
  font-family: 'Consolas', monospace;
  font-size: 10px;
}
.detail-note {
  margin-top: 7px;
  color: var(--text-3);
  font-family: 'Consolas', monospace;
  font-size: 9.5px;
}
.example-list {
  display: flex;
  flex-direction: column;
  gap: 7px;
  list-style: none;
}
.example-list li {
  position: relative;
  padding: 8px 10px 8px 24px;
  border: 1px solid var(--border);
  border-radius: 8px;
  color: var(--text-2);
  background: rgba(148, 163, 184, 0.025);
  font-size: 11px;
  line-height: 1.55;
}
.example-list li::before {
  content: '?';
  position: absolute;
  left: 9px;
  top: 8px;
  color: var(--primary);
  font-family: 'Consolas', monospace;
  font-size: 10px;
}
.prompt-text {
  color: var(--text-2);
  font-size: 11.5px;
  line-height: 1.7;
  white-space: pre-wrap;
}
.prompt-template {
  max-height: 210px;
  overflow: auto;
  padding: 11px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: rgba(5, 9, 18, 0.6);
  color: var(--text-3);
  font: 10.5px/1.65 'Consolas', 'JetBrains Mono', monospace;
  white-space: pre-wrap;
}
.details-footer {
  margin-top: 22px;
  padding-top: 12px;
  border-top: 1px dashed var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--text-3);
  font-size: 9px;
}
.details-footer code {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: 'Consolas', monospace;
}
.details-empty {
  min-height: 420px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-3);
  font-size: 12px;
}

.modal-mask {
  position: fixed;
  inset: 0;
  z-index: 120;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: rgba(3, 6, 14, 0.72);
  backdrop-filter: blur(5px);
}
.modal {
  width: min(760px, 100%);
  max-height: calc(100vh - 48px);
  border-radius: 18px;
}
.modal-title {
  color: var(--text-1);
  font-size: 17px;
}
.modal-title.center {
  text-align: center;
}
.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 9px;
}
.modal-actions.center {
  justify-content: center;
}
.btn-ghost {
  height: 38px;
  padding: 0 15px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: transparent;
  color: var(--text-2);
  font-size: 12.5px;
  cursor: pointer;
}
.btn-ghost:hover {
  color: var(--text-1);
  border-color: var(--border-strong);
}
.btn-danger {
  height: 40px;
  padding: 0 17px;
  border: 1px solid rgba(248, 113, 113, 0.25);
  border-radius: 9px;
  background: rgba(185, 28, 28, 0.18);
  color: #fecaca;
  cursor: pointer;
}
.btn-danger.small {
  height: 38px;
  font-size: 12.5px;
}
.btn-danger:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.editor-modal {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.editor-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  padding: 20px 22px 16px;
  border-bottom: 1px solid var(--border);
}
.editor-head p {
  margin-top: 5px;
  color: var(--text-3);
  font-size: 11px;
}
.close-btn {
  border: none;
  background: transparent;
  color: var(--text-3);
  font-size: 11px;
  cursor: pointer;
}
.close-btn:hover {
  color: var(--primary);
}
.editor-body {
  overflow-y: auto;
  padding: 18px 22px;
}
.form-section + .form-section {
  margin-top: 20px;
  padding-top: 18px;
  border-top: 1px solid var(--border);
}
.form-section h4 {
  margin-bottom: 13px;
  color: var(--text-2);
  font-size: 12px;
  letter-spacing: 0.4px;
}
.form-grid {
  display: grid;
  gap: 11px;
  margin-bottom: 11px;
}
.form-grid.two {
  grid-template-columns: 1fr 1fr;
}
.form-grid.three {
  grid-template-columns: 1fr 1.35fr 1fr;
}
.compact-grid {
  margin-top: 11px;
  margin-bottom: 0;
}
.form-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.form-field > span,
.switch-form-field > span {
  color: var(--text-3);
  font-size: 10.5px;
}
.required {
  color: var(--danger);
  font-style: normal;
}
.form-field .tech-input {
  height: 39px;
  font-size: 12px;
}
.form-field .mono,
.tech-input.mono {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
}
.tech-select {
  width: 100%;
  height: 39px;
  padding: 0 30px 0 11px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(6, 10, 20, 0.6);
  color: var(--text-1);
  font-size: 12px;
  outline: none;
}
.tech-select:focus {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 3px rgba(34, 211, 238, 0.09);
}
.tech-select:disabled {
  opacity: 0.55;
}
.form-textarea {
  height: auto !important;
  min-height: 74px;
  padding: 10px 12px !important;
  resize: vertical;
  line-height: 1.65;
}
.kind-config {
  padding: 13px;
  border: 1px solid var(--border);
  border-radius: 11px;
  background: rgba(148, 163, 184, 0.025);
}
.config-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.config-title > span {
  color: var(--text-2);
  font-size: 11.5px;
}
.config-title em {
  color: var(--text-3);
  font-size: 9.5px;
  font-style: normal;
}
.collection-options {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.collection-option {
  position: relative;
  min-height: 47px;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 7px 10px;
  border: 1px solid var(--border);
  border-radius: 9px;
  cursor: pointer;
  transition: 0.18s;
}
.collection-option:hover,
.collection-option.checked {
  border-color: rgba(34, 211, 238, 0.25);
  background: rgba(34, 211, 238, 0.04);
}
.collection-option input {
  position: absolute;
  opacity: 0;
  pointer-events: none;
}
.check-mark {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  border: 1px solid var(--border-strong);
  border-radius: 5px;
  position: relative;
}
.collection-option.checked .check-mark {
  background: var(--gradient-primary);
  border-color: transparent;
}
.collection-option.checked .check-mark::after {
  content: '';
  position: absolute;
  left: 5px;
  top: 2px;
  width: 4px;
  height: 8px;
  border-right: 1.5px solid #fff;
  border-bottom: 1.5px solid #fff;
  transform: rotate(45deg);
}
.collection-main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.collection-main strong {
  color: var(--text-2);
  font-size: 11.5px;
}
.collection-main code {
  color: var(--text-3);
  font-family: 'Consolas', monospace;
  font-size: 9.5px;
}
.collection-docs {
  color: var(--text-3);
  font-size: 9.5px;
}
.inline-hint,
.inline-warning {
  padding: 10px;
  border-radius: 8px;
  color: var(--text-3);
  font-size: 11px;
  background: rgba(148, 163, 184, 0.03);
}
.inline-warning {
  color: var(--warning);
}
.system-config p {
  color: var(--text-3);
  font-size: 11.5px;
  line-height: 1.65;
}
.switch-form-field {
  min-height: 39px;
  display: flex;
  align-items: center;
  gap: 9px;
  align-self: end;
  padding-bottom: 9px;
}
.switch {
  width: 38px;
  height: 21px;
  position: relative;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.13);
  cursor: pointer;
}
.switch.on {
  border-color: rgba(34, 211, 238, 0.3);
  background: rgba(34, 211, 238, 0.16);
}
.switch-thumb {
  position: absolute;
  width: 15px;
  height: 15px;
  left: 2px;
  top: 2px;
  border-radius: 50%;
  background: var(--text-3);
  transition: transform 0.18s, background 0.18s;
}
.switch.on .switch-thumb {
  transform: translateX(17px);
  background: var(--primary);
  box-shadow: 0 0 8px rgba(34, 211, 238, 0.6);
}
.switch-form-field em {
  color: var(--text-3);
  font-size: 10.5px;
  font-style: normal;
}
.form-error {
  margin-top: 13px;
  padding: 9px 11px;
  border: 1px solid rgba(248, 113, 113, 0.2);
  border-radius: 8px;
  color: #fca5a5;
  background: rgba(127, 29, 29, 0.1);
  font-size: 11px;
}
.editor-actions {
  min-height: 64px;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 9px;
  padding: 12px 22px;
  border-top: 1px solid var(--border);
  background: rgba(7, 13, 25, 0.5);
}
.form-tip {
  margin-right: auto;
  color: var(--text-3);
  font-size: 9.5px;
}

.delete-modal {
  width: min(430px, 100%);
  padding: 25px;
}
.danger-icon {
  width: 52px;
  height: 52px;
  margin: 0 auto 13px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid rgba(248, 113, 113, 0.25);
  border-radius: 50%;
  color: var(--danger);
  background: rgba(127, 29, 29, 0.13);
}
.delete-copy {
  margin: 12px 0 20px;
  color: var(--text-2);
  font-size: 12px;
  line-height: 1.75;
}

.notice-toast {
  position: fixed;
  right: 28px;
  bottom: 28px;
  z-index: 150;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 11px 15px;
  border: 1px solid rgba(52, 211, 153, 0.24);
  border-radius: 10px;
  color: #bbf7d0;
  background: rgba(6, 42, 30, 0.94);
  box-shadow: 0 10px 32px rgba(0, 0, 0, 0.45);
  font-size: 11.5px;
}
.notice-toast.error {
  border-color: rgba(248, 113, 113, 0.25);
  color: #fecaca;
  background: rgba(50, 15, 20, 0.95);
}
.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.18s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}
.notice-enter-active,
.notice-leave-active {
  transition: opacity 0.18s, transform 0.18s;
}
.notice-enter-from,
.notice-leave-to {
  opacity: 0;
  transform: translateY(8px);
}

@media (max-width: 1080px) {
  .tree-layout {
    grid-template-columns: 1fr;
  }
  .details-panel {
    min-height: 360px;
  }
}

@media (max-width: 760px) {
  .page-head {
    align-items: flex-start;
  }
  .page-head p {
    max-width: 320px;
  }
  .kind-summary {
    margin-left: 0;
  }
  .tree-toolbar {
    align-items: stretch;
    flex-wrap: wrap;
  }
  .search-field {
    flex-basis: 100%;
  }
  .filter-select {
    flex: 1;
  }
  .node-extra .extra-text {
    display: none;
  }
  .header-actions {
    flex-direction: column;
    align-items: stretch;
  }
  .form-grid.two,
  .form-grid.three {
    grid-template-columns: 1fr;
  }
  .editor-actions {
    flex-wrap: wrap;
  }
  .form-tip {
    flex-basis: 100%;
  }
  .modal-mask {
    padding: 10px;
  }
}
</style>
