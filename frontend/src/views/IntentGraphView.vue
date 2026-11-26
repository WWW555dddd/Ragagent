<script setup>
import { computed, onMounted, ref } from 'vue'
import { getIntentTreeApi } from '@/api/intent'

const NODE_WIDTH = 190
const NODE_HEIGHT = 62
const X_GAP = 62
const Y_GAP = 18
const MARGIN = 34

const LEVEL_META = {
  0: { label: 'DOMAIN', name: '领域', color: '#22d3ee' },
  1: { label: 'CATEGORY', name: '分类', color: '#60a5fa' },
  2: { label: 'TOPIC', name: '主题', color: '#a78bfa' },
}

const KIND_META = {
  0: { label: 'KB', color: '#22d3ee', fill: 'rgba(34,211,238,.09)' },
  1: { label: 'SYSTEM', color: '#a78bfa', fill: 'rgba(167,139,250,.09)' },
  2: { label: 'MCP', color: '#fbbf24', fill: 'rgba(251,191,36,.08)' },
}

const tree = ref([])
const loading = ref(false)
const error = ref('')
const selectedCode = ref('')
const searchText = ref('')
const kindFilter = ref('all')
const zoom = ref(1)

const selectedNode = computed(() => findNode(tree.value, selectedCode.value))

const stats = computed(() => {
  const result = { total: 0, domain: 0, category: 0, topic: 0, kb: 0, system: 0, mcp: 0 }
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

const layout = computed(() => buildLayout(tree.value))

const canvasWidth = computed(() => Math.max(680, layout.value.width))
const canvasHeight = computed(() => Math.max(480, layout.value.height))

const matchingCodes = computed(() => {
  const query = searchText.value.trim().toLowerCase()
  const codes = new Set()
  walk(tree.value, (node) => {
    const kindMatches =
      kindFilter.value === 'all' || String(node.kind) === String(kindFilter.value)
    const queryMatches =
      !query ||
      [node.name, node.intentCode, node.description, node.examples]
        .filter(Boolean)
        .some((value) => String(value).toLowerCase().includes(query))
    if (kindMatches && queryMatches) codes.add(node.intentCode)
  })
  return codes
})

const filterActive = computed(
  () => Boolean(searchText.value.trim()) || kindFilter.value !== 'all',
)

function buildLayout(roots) {
  if (!Array.isArray(roots) || roots.length === 0) {
    return { nodes: [], edges: [], width: 680, height: 480, maxDepth: 0 }
  }

  const nodes = []
  const edges = []
  let leafCursor = 0
  let maxDepth = 0

  const assignY = (node, depth, parent = null) => {
    const children = Array.isArray(node.children) ? node.children : []
    maxDepth = Math.max(maxDepth, depth)
    let y
    if (children.length) {
      const childCenters = children.map((child) => assignY(child, depth + 1, node))
      y = (childCenters[0] + childCenters[childCenters.length - 1]) / 2
    } else {
      y = leafCursor
      leafCursor += NODE_HEIGHT + Y_GAP
    }
    node.__layoutDepth = depth
    node.__layoutY = y
    node.__parent = parent
    return y
  }

  for (const root of roots) {
    assignY(root, 0)
    leafCursor += 12
  }

  const collect = (node) => {
    const x = MARGIN + node.__layoutDepth * (NODE_WIDTH + X_GAP)
    const y = MARGIN + node.__layoutY
    const graphNode = { ...node, x, y }
    nodes.push(graphNode)

    for (const child of node.children || []) {
      const childX = MARGIN + child.__layoutDepth * (NODE_WIDTH + X_GAP)
      const childY = MARGIN + child.__layoutY
      edges.push({
        id: `${node.intentCode}->${child.intentCode}`,
        source: node.intentCode,
        target: child.intentCode,
        path: edgePath(
          x + NODE_WIDTH,
          y + NODE_HEIGHT / 2,
          childX,
          childY + NODE_HEIGHT / 2,
        ),
      })
      collect(child)
    }
  }

  roots.forEach(collect)
  return {
    nodes,
    edges,
    width: MARGIN * 2 + (maxDepth + 1) * NODE_WIDTH + maxDepth * X_GAP,
    height: MARGIN * 2 + Math.max(leafCursor - Y_GAP, NODE_HEIGHT),
    maxDepth,
  }
}

function edgePath(x1, y1, x2, y2) {
  const middle = (x1 + x2) / 2
  return `M ${x1} ${y1} C ${middle} ${y1}, ${middle} ${y2}, ${x2} ${y2}`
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

function levelMeta(level) {
  return LEVEL_META[level] || { label: 'UNKNOWN', name: '未知', color: '#64748b' }
}

function kindMeta(kind) {
  return KIND_META[kind] || { label: 'UNKNOWN', color: '#64748b', fill: 'rgba(100,116,139,.08)' }
}

function truncate(value, max) {
  const text = String(value || '')
  return text.length > max ? `${text.slice(0, max)}…` : text
}

function parseExamples(value) {
  if (!value) return []
  try {
    const parsed = JSON.parse(value)
    return Array.isArray(parsed) ? parsed.filter(Boolean) : [String(parsed)]
  } catch {
    return String(value).split(/\r?\n/).map((item) => item.trim()).filter(Boolean)
  }
}

function collections(node) {
  if (!node) return []
  if (Array.isArray(node.collectionNames) && node.collectionNames.length) {
    return node.collectionNames
  }
  return node.collectionName ? [node.collectionName] : []
}

function isMatch(node) {
  return !filterActive.value || matchingCodes.value.has(node.intentCode)
}

function selectNode(node) {
  selectedCode.value = node.intentCode
}

function zoomIn() {
  zoom.value = Math.min(1.6, Number((zoom.value + 0.1).toFixed(1)))
}

function zoomOut() {
  zoom.value = Math.max(0.55, Number((zoom.value - 0.1).toFixed(1)))
}

function resetView() {
  zoom.value = 1
}

async function loadGraph() {
  loading.value = true
  error.value = ''
  try {
    tree.value = normalizeTree(await getIntentTreeApi())
    if (!findNode(tree.value, selectedCode.value)) {
      selectedCode.value = tree.value[0]?.intentCode || ''
    }
  } catch (e) {
    error.value = e.message || '意图图加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(loadGraph)
</script>

<template>
  <div class="graph-page">
    <header class="page-head fade-up">
      <div>
        <div class="title-row">
          <h2>意图列表</h2>
          <span class="graph-badge">Relationship Graph</span>
        </div>
        <p>以关系图查看领域、分类与主题之间的层级连接及执行类型</p>
      </div>
      <button class="btn-primary small" :disabled="loading" @click="loadGraph">
        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" :class="{ spinning: loading }">
          <path d="M20 11a8 8 0 1 0-2.3 6" /><path d="M20 4v7h-7" />
        </svg>
        {{ loading ? '刷新中…' : '刷新关系图' }}
      </button>
    </header>

    <section class="summary-bar fade-up">
      <div class="summary-item"><span>全部</span><b>{{ stats.total }}</b></div>
      <div class="summary-item"><span>DOMAIN</span><b>{{ stats.domain }}</b></div>
      <div class="summary-item"><span>CATEGORY</span><b>{{ stats.category }}</b></div>
      <div class="summary-item"><span>TOPIC</span><b>{{ stats.topic }}</b></div>
      <div class="summary-spacer"></div>
      <span class="legend kb">KB {{ stats.kb }}</span>
      <span class="legend system">SYSTEM {{ stats.system }}</span>
      <span class="legend mcp">MCP {{ stats.mcp }}</span>
    </section>

    <div v-if="error" class="error-banner fade-up">
      <span>{{ error }}</span>
      <button @click="loadGraph">重试</button>
    </div>

    <section class="graph-layout fade-up">
      <div class="glass-card graph-panel">
        <div class="graph-toolbar">
          <label class="search-field">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
            </svg>
            <input v-model="searchText" placeholder="高亮节点名称、编码或示例…" />
          </label>
          <select v-model="kindFilter" class="kind-select">
            <option value="all">全部类型</option>
            <option value="0">KB · 知识库</option>
            <option value="1">SYSTEM · 系统对话</option>
            <option value="2">MCP · 工具调用</option>
          </select>
          <span class="match-count">{{ matchingCodes.size }} / {{ stats.total }}</span>
          <div class="zoom-group">
            <button title="缩小" @click="zoomOut">−</button>
            <button class="zoom-value" title="重置缩放" @click="resetView">{{ Math.round(zoom * 100) }}%</button>
            <button title="放大" @click="zoomIn">+</button>
          </div>
        </div>

        <div class="graph-viewport">
          <div v-if="loading && tree.length === 0" class="graph-state">
            <span class="loading-ring"></span>
            <p>正在构建意图关系图…</p>
          </div>
          <div v-else-if="tree.length === 0" class="graph-state">
            <h3>暂无意图数据</h3>
            <p>请先在意图树配置中新增节点。</p>
          </div>
          <svg
            v-else
            class="graph-svg"
            :viewBox="`0 0 ${canvasWidth} ${canvasHeight}`"
            :style="{ width: `${canvasWidth * zoom}px`, height: `${canvasHeight * zoom}px` }"
            role="img"
            aria-label="意图树关系图"
          >
            <defs>
              <linearGradient id="intent-edge" x1="0" y1="0" x2="1" y2="0">
                <stop offset="0%" stop-color="rgba(34,211,238,.52)" />
                <stop offset="100%" stop-color="rgba(96,165,250,.2)" />
              </linearGradient>
              <filter id="node-glow" x="-30%" y="-50%" width="160%" height="200%">
                <feGaussianBlur stdDeviation="4" result="blur" />
                <feMerge><feMergeNode in="blur" /><feMergeNode in="SourceGraphic" /></feMerge>
              </filter>
            </defs>

            <g class="edges">
              <path
                v-for="edge in layout.edges"
                :key="edge.id"
                :d="edge.path"
                :class="{
                  dimmed:
                    filterActive &&
                    !matchingCodes.has(edge.source) &&
                    !matchingCodes.has(edge.target),
                }"
              />
            </g>

            <g
              v-for="node in layout.nodes"
              :key="node.intentCode"
              class="graph-node"
              :class="{
                selected: selectedNode?.intentCode === node.intentCode,
                dimmed: !isMatch(node),
                disabled: node.enabled === 0,
              }"
              :transform="`translate(${node.x}, ${node.y})`"
              @click="selectNode(node)"
            >
              <rect
                class="node-box"
                width="190"
                height="62"
                rx="12"
                :stroke="kindMeta(node.kind).color"
                :fill="kindMeta(node.kind).fill"
                :filter="selectedNode?.intentCode === node.intentCode ? 'url(#node-glow)' : undefined"
              />
              <rect width="4" height="62" rx="2" :fill="kindMeta(node.kind).color" />
              <circle cx="18" cy="19" r="4" :fill="levelMeta(node.level).color" />
              <text class="node-name" x="29" y="23">{{ truncate(node.name, 12) }}</text>
              <text class="node-code" x="13" y="42">{{ truncate(node.intentCode, 22) }}</text>
              <rect x="13" y="48" width="49" height="8" rx="4" fill="rgba(148,163,184,.1)" />
              <text class="node-level" x="37.5" y="54.5" text-anchor="middle">{{ levelMeta(node.level).label }}</text>
              <text class="node-kind" x="176" y="22" text-anchor="end" :fill="kindMeta(node.kind).color">{{ kindMeta(node.kind).label }}</text>
              <circle cx="175" cy="50" r="3.5" :fill="node.enabled === 0 ? '#64748b' : '#34d399'" />
            </g>
          </svg>
        </div>
      </div>

      <aside class="glass-card graph-details">
        <template v-if="selectedNode">
          <div class="detail-head">
            <span class="detail-kind" :class="`kind-${selectedNode.kind}`">{{ kindMeta(selectedNode.kind).label }}</span>
            <span class="detail-level">{{ levelMeta(selectedNode.level).label }}</span>
          </div>
          <h3>{{ selectedNode.name }}</h3>
          <code class="detail-code">{{ selectedNode.intentCode }}</code>
          <p class="detail-desc">{{ selectedNode.description || '该节点暂未填写描述。' }}</p>

          <dl class="detail-info">
            <div><dt>父节点</dt><dd>{{ selectedNode.parentCode || '根节点' }}</dd></div>
            <div><dt>子节点</dt><dd>{{ selectedNode.children?.length || 0 }}</dd></div>
            <div><dt>状态</dt><dd>{{ selectedNode.enabled === 0 ? '停用' : '启用' }}</dd></div>
            <div><dt>TopK</dt><dd>{{ selectedNode.topK ?? '默认' }}</dd></div>
          </dl>

          <div v-if="collections(selectedNode).length" class="detail-block">
            <h4>知识库 Collection</h4>
            <span v-for="collection in collections(selectedNode)" :key="collection" class="collection-tag">{{ collection }}</span>
          </div>

          <div v-if="parseExamples(selectedNode.examples).length" class="detail-block">
            <h4>示例问题</h4>
            <ul>
              <li v-for="example in parseExamples(selectedNode.examples)" :key="example">{{ example }}</li>
            </ul>
          </div>

          <div class="detail-footer">点击任意节点可查看其层级、类型和关系信息</div>
        </template>
        <div v-else class="detail-empty">选择图中节点查看详情</div>
      </aside>
    </section>
  </div>
</template>

<style scoped>
.graph-page {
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
.graph-badge {
  padding: 3px 8px;
  border: 1px solid rgba(96, 165, 250, 0.2);
  border-radius: 999px;
  color: #93c5fd;
  background: rgba(96, 165, 250, 0.06);
  font-size: 9.5px;
  letter-spacing: 0.8px;
}
.btn-primary.small {
  height: 38px;
  padding: 0 15px;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  letter-spacing: 0.4px;
}
.spinning {
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}
.summary-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.summary-item {
  min-width: 78px;
  padding: 8px 11px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 13px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(15, 25, 45, 0.5);
}
.summary-item span {
  color: var(--text-3);
  font-size: 9.5px;
}
.summary-item b {
  font: 14px 'Consolas', monospace;
}
.summary-spacer {
  flex: 1;
}
.legend {
  padding: 4px 8px;
  border: 1px solid var(--border);
  border-radius: 999px;
  font-size: 9px;
}
.legend.kb { color: #22d3ee; }
.legend.system { color: #a78bfa; }
.legend.mcp { color: #fbbf24; }
.error-banner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid rgba(248, 113, 113, 0.22);
  border-radius: 9px;
  color: #fecaca;
  background: rgba(127, 29, 29, 0.1);
  font-size: 11px;
}
.error-banner button {
  margin-left: auto;
  border: none;
  background: transparent;
  color: #fca5a5;
  cursor: pointer;
}
.graph-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 15px;
  min-height: 610px;
}
.graph-panel {
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.graph-toolbar {
  min-height: 57px;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 13px;
  border-bottom: 1px solid var(--border);
}
.search-field {
  flex: 1;
  position: relative;
  min-width: 180px;
}
.search-field svg {
  position: absolute;
  left: 11px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
}
.search-field input {
  width: 100%;
  height: 35px;
  padding: 0 11px 0 34px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-1);
  font-size: 11.5px;
  outline: none;
}
.search-field input:focus {
  border-color: var(--border-strong);
}
.kind-select {
  height: 35px;
  padding: 0 28px 0 9px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.55);
  color: var(--text-2);
  font-size: 10.5px;
  outline: none;
}
.match-count {
  color: var(--text-3);
  font: 10px 'Consolas', monospace;
  white-space: nowrap;
}
.zoom-group {
  display: flex;
  border: 1px solid var(--border);
  border-radius: 8px;
  overflow: hidden;
}
.zoom-group button {
  width: 30px;
  height: 31px;
  border: none;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
}
.zoom-group button:hover {
  background: var(--bg-hover);
  color: var(--primary);
}
.zoom-group .zoom-value {
  width: 49px;
  border-inline: 1px solid var(--border);
  font: 9.5px 'Consolas', monospace;
}
.graph-viewport {
  flex: 1;
  min-height: 0;
  overflow: auto;
  background:
    radial-gradient(circle at 20% 20%, rgba(34, 211, 238, 0.035), transparent 28%),
    radial-gradient(circle at 80% 70%, rgba(139, 92, 246, 0.035), transparent 30%);
}
.graph-svg {
  display: block;
  min-width: 100%;
  min-height: 100%;
}
.edges path {
  fill: none;
  stroke: url(#intent-edge);
  stroke-width: 1.4;
  transition: opacity 0.18s;
}
.edges path.dimmed {
  opacity: 0.12;
}
.graph-node {
  cursor: pointer;
  transition: opacity 0.18s;
}
.graph-node.dimmed {
  opacity: 0.2;
}
.graph-node.disabled {
  opacity: 0.55;
}
.node-box {
  stroke-width: 1;
  transition: stroke-width 0.18s, filter 0.18s;
}
.graph-node:hover .node-box,
.graph-node.selected .node-box {
  stroke-width: 1.8;
}
.node-name {
  fill: #e6edf7;
  font-size: 11.5px;
  font-weight: 600;
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
.node-code {
  fill: #64748b;
  font-size: 8.5px;
  font-family: 'Consolas', monospace;
}
.node-level {
  fill: #94a3b8;
  font-size: 6.2px;
  letter-spacing: 0.4px;
  font-family: 'Consolas', monospace;
}
.node-kind {
  font-size: 7.5px;
  font-family: 'Consolas', monospace;
}
.graph-state {
  height: 100%;
  min-height: 480px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-3);
  font-size: 11px;
}
.graph-state h3 {
  color: var(--text-1);
  font-size: 15px;
}
.loading-ring {
  width: 25px;
  height: 25px;
  border: 2px solid rgba(34, 211, 238, 0.14);
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 0.75s linear infinite;
}
.graph-details {
  padding: 19px;
  overflow-y: auto;
}
.detail-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.detail-kind,
.detail-level {
  padding: 3px 7px;
  border: 1px solid var(--border);
  border-radius: 5px;
  font: 8.5px 'Consolas', monospace;
}
.detail-kind.kind-0 { color: #22d3ee; border-color: rgba(34,211,238,.2); }
.detail-kind.kind-1 { color: #a78bfa; border-color: rgba(167,139,250,.2); }
.detail-kind.kind-2 { color: #fbbf24; border-color: rgba(251,191,36,.2); }
.detail-level {
  color: var(--text-3);
}
.graph-details h3 {
  margin-top: 14px;
  font-size: 17px;
}
.detail-code {
  display: block;
  margin-top: 5px;
  color: var(--primary);
  font: 9.5px 'Consolas', monospace;
  overflow-wrap: anywhere;
}
.detail-desc {
  margin-top: 14px;
  color: var(--text-3);
  font-size: 11.5px;
  line-height: 1.7;
}
.detail-info {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 1px;
  margin-top: 15px;
  border: 1px solid var(--border);
  border-radius: 9px;
  overflow: hidden;
  background: var(--border);
}
.detail-info div {
  padding: 9px;
  background: #0b1425;
}
.detail-info dt {
  color: var(--text-3);
  font-size: 8.8px;
}
.detail-info dd {
  margin-top: 4px;
  color: var(--text-2);
  font: 9.5px 'Consolas', monospace;
  overflow-wrap: anywhere;
}
.detail-block {
  margin-top: 17px;
}
.detail-block h4 {
  margin-bottom: 8px;
  color: var(--text-2);
  font-size: 10.5px;
}
.collection-tag {
  display: inline-flex;
  margin: 0 5px 5px 0;
  padding: 3px 7px;
  border: 1px solid rgba(34,211,238,.18);
  border-radius: 5px;
  color: var(--primary);
  font: 9px 'Consolas', monospace;
}
.detail-block ul {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.detail-block li {
  padding: 7px 8px;
  border: 1px solid var(--border);
  border-radius: 7px;
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.5;
}
.detail-footer {
  margin-top: 20px;
  padding-top: 12px;
  border-top: 1px dashed var(--border);
  color: var(--text-3);
  font-size: 9px;
  line-height: 1.6;
}
.detail-empty {
  min-height: 400px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-3);
  font-size: 11px;
}
@media (max-width: 1000px) {
  .graph-layout {
    grid-template-columns: 1fr;
  }
  .graph-details {
    min-height: 280px;
  }
}
@media (max-width: 700px) {
  .page-head {
    align-items: flex-start;
  }
  .graph-toolbar {
    flex-wrap: wrap;
  }
  .search-field {
    flex-basis: 100%;
  }
  .kind-select {
    flex: 1;
  }
}
</style>
