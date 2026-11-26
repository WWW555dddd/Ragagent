<script setup>
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onMounted,
  ref,
  shallowRef,
} from 'vue'
import {
  CanvasEvent,
  Graph,
  GraphEvent,
  NodeEvent,
} from '@antv/g6'
import { Circle as GCircle } from '@antv/g'
import {
  Library,
  Loader2,
  Minus,
  Plus,
  RefreshCw,
  Search,
  Settings,
  Share2,
} from 'lucide-vue-next'
import { getKnowledgeBasesApi } from '@/api/knowledge'
import { getKnowledgeDocumentsApi } from '@/api/knowledgeDocument'
import {
  getKnowledgeGraphApi,
  getKnowledgeGraphEntitiesApi,
} from '@/api/knowledgeGraph'

const TYPE_PALETTE = [
  '#5B8FF9',
  '#61DDAA',
  '#F6BD16',
  '#7262FD',
  '#78D3F8',
  '#F08BB4',
  '#FF9845',
  '#9661BC',
  '#269A99',
  '#D96D6C',
]
const FALLBACK_COLOR = '#94A3B8'
const EDGE_STROKE = '#CBD5E1'
const EDGE_OPACITY = 0.34
const EDGE_CURVE_OFFSET = 20
const LABEL_BUDGET = 45
const ENTRANCE_NODE_DUR = 520
const ENTRANCE_EDGE_DUR = 460
const ENTRANCE_EDGE_LAG = 120
const ENTRANCE_NODE_STAGGER = 400
const ENTRANCE_NODE_SCALE_FROM = 0.86
const HUB_RIPPLE_PERIOD = 2600
const HUB_RIPPLE_SPREAD = 22
const HUB_RIPPLE_RINGS = 2
const AMBIENT_MAX_NODES = 300
const AMBIENT_RAMP = 900
const FIT_OVERSCAN = 1.3
const RESHAPE_SQUARENESS = 0.55

const ENTITY_TYPE_LABELS = {
  person: '人物',
  organization: '组织',
  location: '地点',
  geo: '地理',
  event: '事件',
  concept: '概念',
  category: '类别',
  method: '方法',
  artifact: '制品',
  content: '内容',
  data: '数据',
  product: '产品',
  technology: '技术',
  equipment: '设备',
  activity: '活动',
  subject: '主题',
  time: '时间',
  role: '角色',
  document: '文档',
  unknown: '未知',
}

const containerRef = ref(null)
const graphRef = shallowRef(null)
const settingsRef = ref(null)
const scopeRef = ref(null)

const loading = ref(false)
const errorMsg = ref('')
const view = shallowRef(null)
const keyword = ref('')
const activeEntity = ref('')
const focusName = ref('')
const focusedId = ref('')
const zoomPct = ref(100)
const suggestions = ref([])
const suggestionsOpen = ref(false)
const settingsOpen = ref(false)
const scopeOpen = ref(false)
const knowledgeBases = ref([])
const activeKb = ref(null)
const documents = ref([])
const docsLoading = ref(false)
const activeDoc = ref(null)
const depth = ref(2)
const limit = ref(200)
const vizTheme = ref('outline')
const edgeCurved = ref(false)
const edgeArrow = ref(true)
const layoutType = ref('d3-force')

let scopeQuery = {}
let searchTimer = 0
let blurTimer = 0
let savedView = null
let flowRaf = 0
let flowShapes = []
let entranceRaf = 0
let entranceNodes = []
let entranceEdges = []
let hubRippleRaf = 0
let hubRippleSpec = []
let hubRippleRings = []
let hubRippleFilter = null
let ambientRaf = 0
let ambientStart = 0
let ambientNodes = []
let ambientDragId = ''

const stats = computed(() => {
  if (!view.value) return null
  return {
    nodes: view.value.nodes?.length || 0,
    edges: view.value.edges?.length || 0,
  }
})

const scopeLabel = computed(() => {
  if (activeDoc.value) return activeDoc.value.docName
  if (activeKb.value) return activeKb.value.name
  return '全部'
})

const isEmpty = computed(
  () =>
    !loading.value
    && !errorMsg.value
    && view.value !== null
    && (view.value.nodes?.length || 0) === 0,
)

function mixHex(a, b, t) {
  const pa = /^#?([0-9a-fA-F]{6})$/.exec(String(a || '').trim())
  const pb = /^#?([0-9a-fA-F]{6})$/.exec(String(b || '').trim())
  if (!pa || !pb) return a
  const ia = Number.parseInt(pa[1], 16)
  const ib = Number.parseInt(pb[1], 16)
  const r = Math.round(((ia >> 16) & 255) + (((ib >> 16) & 255) - ((ia >> 16) & 255)) * t)
  const g = Math.round(((ia >> 8) & 255) + (((ib >> 8) & 255) - ((ia >> 8) & 255)) * t)
  const b2 = Math.round((ia & 255) + ((ib & 255) - (ia & 255)) * t)
  return `#${((1 << 24) | (r << 16) | (g << 8) | b2).toString(16).slice(1)}`
}

function withAlpha(hex, alpha) {
  const match = /^#?([0-9a-fA-F]{6})$/.exec(String(hex || '').trim())
  if (!match) return hex
  const int = Number.parseInt(match[1], 16)
  return `rgba(${(int >> 16) & 255}, ${(int >> 8) & 255}, ${int & 255}, ${alpha})`
}

function themeNodeStyle(theme, baseColor, degree) {
  const d = Math.min(degree, 12)
  const isHub = degree >= 6
  if (theme === 'vivid') {
    return {
      size: 24 + d * 3,
      fill: baseColor,
      fillOpacity: 1,
      stroke: '#ffffff',
      lineWidth: isHub ? 2 : 1.5,
      shadowColor: withAlpha(baseColor, 0.45),
      shadowBlur: 16,
    }
  }
  const size = 13 + d * 3
  if (theme === 'outline') {
    return {
      size,
      fill: mixHex(baseColor, '#ffffff', 0.86),
      fillOpacity: 1,
      stroke: baseColor,
      lineWidth: isHub ? 2.5 : 1.8,
      shadowColor: withAlpha(baseColor, 0.14),
      shadowBlur: 4,
    }
  }
  if (theme === 'glass') {
    return {
      size,
      fill: baseColor,
      fillOpacity: 0.5,
      stroke: '#ffffff',
      lineWidth: 1.25,
      shadowColor: withAlpha(baseColor, 0.3),
      shadowBlur: 12,
    }
  }
  const soft = mixHex(baseColor, '#ffffff', 0.5)
  return {
    size,
    fill: soft,
    fillOpacity: 1,
    stroke: '#ffffff',
    lineWidth: isHub ? 2 : 1.5,
    shadowColor: withAlpha(soft, 0.34),
    shadowBlur: 10,
  }
}

function entityTypeLabel(type) {
  const key = String(type || '').trim().toLowerCase()
  return ENTITY_TYPE_LABELS[key] || type || '未知'
}

function buildTypeColors(nodes) {
  const colors = {}
  let index = 0
  for (const node of nodes) {
    const type = String(node.type || '').trim()
    if (type && !colors[type]) {
      colors[type] = TYPE_PALETTE[index % TYPE_PALETTE.length]
      index += 1
    }
  }
  return colors
}

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#039;')
}

function prefersReducedMotion() {
  return (
    typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  )
}

function hashStr(text) {
  let hash = 0
  for (let index = 0; index < text.length; index += 1) {
    hash = (hash * 31 + text.charCodeAt(index)) >>> 0
  }
  return hash
}

function easeOutCubic(value) {
  return 1 - (1 - value) ** 3
}

function stopEdgeFlow() {
  if (flowRaf) cancelAnimationFrame(flowRaf)
  flowRaf = 0
  flowShapes = []
}

function snapEntranceToBase() {
  for (const item of entranceNodes) {
    try {
      item.el.style.opacity = 1
      item.el.setLocalScale(1)
    } catch {
      // 图实例可能已经销毁。
    }
  }
  for (const item of entranceEdges) {
    try {
      item.style.opacity = EDGE_OPACITY
      if (item.key) {
        item.key.style.lineDash = 0
        item.key.style.lineDashOffset = 0
      }
    } catch {
      // 图实例可能已经销毁。
    }
  }
  entranceNodes = []
  entranceEdges = []
}

function stopEntrance() {
  if (entranceRaf) cancelAnimationFrame(entranceRaf)
  entranceRaf = 0
  snapEntranceToBase()
}

function stopHubRipple() {
  if (hubRippleRaf) cancelAnimationFrame(hubRippleRaf)
  hubRippleRaf = 0
  for (const item of hubRippleRings) {
    try {
      item.ring.remove()
    } catch {
      // 图实例可能已经销毁。
    }
  }
  hubRippleRings = []
}

function clearHubRipple() {
  stopHubRipple()
  hubRippleSpec = []
  hubRippleFilter = null
}

function stopAmbient() {
  if (ambientRaf) cancelAnimationFrame(ambientRaf)
  ambientRaf = 0
  for (const item of ambientNodes) {
    try {
      item.el.setLocalPosition(item.baseX, item.baseY)
    } catch {
      // 图实例可能已经销毁。
    }
  }
  ambientNodes = []
  ambientStart = 0
  ambientDragId = ''
}

function stopAllEffects() {
  stopEdgeFlow()
  stopEntrance()
  stopAmbient()
  clearHubRipple()
}

function startEdgeFlow(graph, edgeIds) {
  stopEdgeFlow()
  const canvas = graph.getCanvas()
  for (const id of edgeIds) {
    const element = canvas.document.getElementById(id)
    const key = element?.getShape?.('key')
    if (key) flowShapes.push(key)
  }
  if (flowShapes.length === 0) return
  const step = (timestamp) => {
    const offset = -((timestamp / 600) % 1) * 12
    for (const shape of flowShapes) shape.style.lineDashOffset = offset
    flowRaf = requestAnimationFrame(step)
  }
  flowRaf = requestAnimationFrame(step)
}

function buildHubRipple(graph) {
  stopHubRipple()
  if (hubRippleSpec.length === 0 || prefersReducedMotion()) return
  const canvas = graph.getCanvas()
  for (const spec of hubRippleSpec) {
    if (hubRippleFilter && !hubRippleFilter.has(spec.id)) continue
    const host = canvas.document.getElementById(spec.id)
    if (!host?.appendChild) continue
    for (let index = 0; index < HUB_RIPPLE_RINGS; index += 1) {
      const ring = new GCircle({
        style: {
          cx: 0,
          cy: 0,
          r: spec.baseR,
          fill: 'none',
          stroke: spec.color,
          lineWidth: 2,
          strokeOpacity: 0,
          pointerEvents: 'none',
          zIndex: -2,
        },
      })
      host.appendChild(ring)
      hubRippleRings.push({
        ring,
        baseR: spec.baseR,
        phase: index / HUB_RIPPLE_RINGS,
      })
    }
  }
  if (hubRippleRings.length === 0) return
  const step = (timestamp) => {
    for (const item of hubRippleRings) {
      const progress = (((timestamp / HUB_RIPPLE_PERIOD + item.phase) % 1) + 1) % 1
      item.ring.style.r = item.baseR + progress * HUB_RIPPLE_SPREAD
      item.ring.style.strokeOpacity = (1 - progress) * 0.35
      item.ring.style.lineWidth = 2 - progress
    }
    hubRippleRaf = requestAnimationFrame(step)
  }
  hubRippleRaf = requestAnimationFrame(step)
}

function captureAmbient(graph) {
  ambientNodes = []
  const canvas = graph.getCanvas()
  for (const datum of graph.getNodeData()) {
    const id = String(datum.id)
    const element = canvas.document.getElementById(id)
    if (!element) continue
    const position = graph.getElementPosition(id)
    const baseX = Number(position[0])
    const baseY = Number(position[1])
    if (!Number.isFinite(baseX) || !Number.isFinite(baseY)) continue
    const hash = hashStr(id)
    ambientNodes.push({
      id,
      el: element,
      baseX,
      baseY,
      ax: 3.5 + (hash % 35) / 10,
      ay: 3.5 + ((hash >> 3) % 35) / 10,
      wx: (2 * Math.PI) / (3500 + (hash % 3500)),
      wy: (2 * Math.PI) / (3500 + ((hash >> 5) % 3500)),
      px: (hash % 628) / 100,
      py: ((hash >> 7) % 628) / 100,
    })
  }
}

function startAmbient(graph) {
  stopAmbient()
  if (prefersReducedMotion()) return
  captureAmbient(graph)
  if (ambientNodes.length === 0 || ambientNodes.length > AMBIENT_MAX_NODES) {
    ambientNodes = []
    return
  }
  const step = (timestamp) => {
    if (!ambientStart) ambientStart = timestamp
    const ramp = Math.min((timestamp - ambientStart) / AMBIENT_RAMP, 1)
    for (const item of ambientNodes) {
      if (item.id === ambientDragId) continue
      item.el.setLocalPosition(
        item.baseX + ramp * item.ax * Math.sin(timestamp * item.wx + item.px),
        item.baseY + ramp * item.ay * Math.sin(timestamp * item.wy + item.py),
      )
    }
    ambientRaf = requestAnimationFrame(step)
  }
  ambientRaf = requestAnimationFrame(step)
}

function runEntrance(graph, onDone) {
  stopEntrance()
  if (prefersReducedMotion()) {
    onDone()
    return
  }
  const canvas = graph.getCanvas()
  const data = graph.getNodeData()
  let centerX = 0
  let centerY = 0
  let count = 0
  const positions = {}
  for (const datum of data) {
    const id = String(datum.id)
    const position = graph.getElementPosition(id)
    const x = Number(position[0])
    const y = Number(position[1])
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue
    positions[id] = { x, y }
    centerX += x
    centerY += y
    count += 1
  }
  if (count) {
    centerX /= count
    centerY /= count
  }
  let maxDistance = 1
  for (const id of Object.keys(positions)) {
    maxDistance = Math.max(
      maxDistance,
      Math.hypot(positions[id].x - centerX, positions[id].y - centerY),
    )
  }
  const delays = {}
  for (const id of Object.keys(positions)) {
    const point = positions[id]
    delays[id] =
      (Math.hypot(point.x - centerX, point.y - centerY) / maxDistance)
      * ENTRANCE_NODE_STAGGER
    const element = canvas.document.getElementById(id)
    if (!element) continue
    element.style.opacity = 0
    element.setLocalScale(ENTRANCE_NODE_SCALE_FROM)
    entranceNodes.push({ el: element, delay: delays[id], done: false })
  }
  for (const datum of graph.getEdgeData()) {
    const edgeId = String(datum.id)
    const element = canvas.document.getElementById(edgeId)
    if (!element) continue
    const delay =
      Math.max(delays[String(datum.source)] ?? 0, delays[String(datum.target)] ?? 0)
      + ENTRANCE_EDGE_LAG
    const key = element.getShape?.('key')
    let length = 0
    try {
      length = key?.getTotalLength?.() || 0
    } catch {
      length = 0
    }
    if (key && length > 0) {
      element.style.opacity = EDGE_OPACITY
      key.style.lineDash = [length, length]
      key.style.lineDashOffset = length
      entranceEdges.push({
        style: element.style,
        key,
        length,
        delay,
        done: false,
      })
    } else {
      element.style.opacity = 0
      entranceEdges.push({
        style: element.style,
        key: null,
        length: 0,
        delay,
        done: false,
      })
    }
  }
  if (entranceNodes.length === 0) {
    snapEntranceToBase()
    onDone()
    return
  }
  const maxNodeDelay = Math.max(...entranceNodes.map((item) => item.delay), 0)
  const maxEdgeDelay = Math.max(...entranceEdges.map((item) => item.delay), 0)
  const total =
    Math.max(
      maxNodeDelay + ENTRANCE_NODE_DUR,
      maxEdgeDelay + ENTRANCE_EDGE_DUR,
    ) + 60
  let startTimestamp = 0
  const step = (timestamp) => {
    if (!startTimestamp) startTimestamp = timestamp
    const elapsed = timestamp - startTimestamp
    for (const item of entranceNodes) {
      if (item.done || elapsed < item.delay) continue
      const progress = Math.min((elapsed - item.delay) / ENTRANCE_NODE_DUR, 1)
      const eased = easeOutCubic(progress)
      item.el.style.opacity = eased
      item.el.setLocalScale(
        ENTRANCE_NODE_SCALE_FROM + (1 - ENTRANCE_NODE_SCALE_FROM) * eased,
      )
      if (progress >= 1) item.done = true
    }
    for (const item of entranceEdges) {
      if (item.done || elapsed < item.delay) continue
      const progress = Math.min((elapsed - item.delay) / ENTRANCE_EDGE_DUR, 1)
      const eased = easeOutCubic(progress)
      if (item.key) {
        item.key.style.lineDashOffset = item.length * (1 - eased)
      } else {
        item.style.opacity = eased * EDGE_OPACITY
      }
      if (progress >= 1) item.done = true
    }
    if (elapsed >= total) {
      entranceRaf = 0
      snapEntranceToBase()
      onDone()
      return
    }
    entranceRaf = requestAnimationFrame(step)
  }
  entranceRaf = requestAnimationFrame(step)
}

function zoomToNodes(graph, ids, animate, maxZoom = 1.8) {
  if (ids.length === 0) return
  const points = []
  for (const id of ids) {
    const position = graph.getElementPosition(id)
    const x = Number(position[0])
    const y = Number(position[1])
    if (Number.isFinite(x) && Number.isFinite(y)) points.push([x, y])
  }
  if (points.length === 0) {
    void graph.focusElement(ids, animate)
    return
  }
  let centerX = points.reduce((sum, point) => sum + point[0], 0) / points.length
  let centerY = points.reduce((sum, point) => sum + point[1], 0) / points.length
  const distances = points
    .map(([x, y]) => Math.hypot(x - centerX, y - centerY))
    .sort((a, b) => a - b)
  const radius =
    points.length <= 5
      ? distances[distances.length - 1]
      : distances[Math.floor(distances.length * 0.85)]
  const span = Math.max(radius * 2, 1)
  const [viewportWidth, viewportHeight] = graph.getSize()
  const padding = 120
  const rawZoom = Math.min(
    (viewportWidth - padding * 2) / span,
    (viewportHeight - padding * 2) / span,
  )
  const zoom = Math.max(Math.min(rawZoom, maxZoom), 0.2)
  void graph.zoomTo(zoom, animate).then(() => {
    const position = graph.getViewportByCanvas([centerX, centerY])
    return graph.translateBy(
      [
        viewportWidth / 2 - Number(position[0]),
        viewportHeight / 2 - Number(position[1]),
      ],
      animate,
    )
  })
}

function fitAllNodes(graph, animate) {
  const nodes = graph.getNodeData()
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  for (const node of nodes) {
    const position = graph.getElementPosition(String(node.id))
    const x = Number(position[0])
    const y = Number(position[1])
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue
    minX = Math.min(minX, x)
    minY = Math.min(minY, y)
    maxX = Math.max(maxX, x)
    maxY = Math.max(maxY, y)
  }
  if (!Number.isFinite(minX)) return graph.fitView()
  const centerX = (minX + maxX) / 2
  const centerY = (minY + maxY) / 2
  const [viewportWidth, viewportHeight] = graph.getSize()
  const padding = 16
  const contain = Math.min(
    (viewportWidth - padding * 2) / Math.max(maxX - minX, 1),
    (viewportHeight - padding * 2) / Math.max(maxY - minY, 1),
  )
  const zoom = Math.max(Math.min(contain * FIT_OVERSCAN, 1.8), 0.68)
  return graph.zoomTo(zoom, animate).then(() => {
    const position = graph.getViewportByCanvas([centerX, centerY])
    return graph.translateBy(
      [
        viewportWidth / 2 - Number(position[0]),
        viewportHeight / 2 - Number(position[1]),
      ],
      animate,
    )
  })
}

async function reshapeToViewport(graph) {
  const nodes = graph.getNodeData()
  if (nodes.length < 3) return
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  const points = []
  for (const node of nodes) {
    const id = String(node.id)
    const position = graph.getElementPosition(id)
    const x = Number(position[0])
    const y = Number(position[1])
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue
    points.push({ id, x, y })
    minX = Math.min(minX, x)
    minY = Math.min(minY, y)
    maxX = Math.max(maxX, x)
    maxY = Math.max(maxY, y)
  }
  const spanX = maxX - minX
  const spanY = maxY - minY
  if (!Number.isFinite(spanX) || spanX < 1 || spanY < 1) return
  const [viewportWidth, viewportHeight] = graph.getSize()
  const targetAspect = viewportWidth / viewportHeight
  const currentAspect = spanX / spanY
  let scaleX = 1
  let scaleY = 1
  if (currentAspect < targetAspect) {
    scaleX = Math.min(Math.sqrt(targetAspect / currentAspect), 1.6)
    scaleY = 1 / scaleX
  }
  const centerX = (minX + maxX) / 2
  const centerY = (minY + maxY) / 2
  const halfX = (spanX * scaleX) / 2
  const halfY = (spanY * scaleY) / 2
  const positions = {}
  for (const point of points) {
    let dx = (point.x - centerX) * scaleX
    let dy = (point.y - centerY) * scaleY
    const normalizedX = dx / halfX
    const normalizedY = dy / halfY
    const chebyshev = Math.max(Math.abs(normalizedX), Math.abs(normalizedY))
    if (chebyshev > 1e-6) {
      const boost =
        1
        + RESHAPE_SQUARENESS
          * (Math.hypot(normalizedX, normalizedY) / chebyshev - 1)
      dx *= boost
      dy *= boost
    }
    positions[point.id] = [centerX + dx, centerY + dy]
  }
  await graph.translateElementTo(positions, false)
}

function applyFocus(graph, id) {
  stopEntrance()
  stopAmbient()
  if (savedView === null) {
    const [width, height] = graph.getSize()
    savedView = {
      zoom: graph.getZoom(),
      center: graph.getCanvasByViewport([width / 2, height / 2]),
    }
  }
  const neighborIds = graph
    .getNeighborNodesData(id)
    .map((node) => String(node.id))
  const keepNodes = new Set([id, ...neighborIds])
  const keepEdges = new Set(
    graph.getRelatedEdgesData(id).map((edge) => String(edge.id)),
  )
  const states = {}
  for (const node of graph.getNodeData()) {
    states[String(node.id)] = keepNodes.has(String(node.id))
      ? ['related']
      : ['inactive']
  }
  for (const edge of graph.getEdgeData()) {
    states[String(edge.id)] = keepEdges.has(String(edge.id))
      ? ['flow']
      : ['inactive']
  }
  void graph.setElementState(states)
  zoomToNodes(graph, [id, ...neighborIds], true)
  startEdgeFlow(graph, [...keepEdges])
  hubRippleFilter = keepNodes
  buildHubRipple(graph)
}

function clearFocus(graph) {
  stopEdgeFlow()
  const states = {}
  for (const node of graph.getNodeData()) states[String(node.id)] = []
  for (const edge of graph.getEdgeData()) states[String(edge.id)] = []
  void graph.setElementState(states)
  if (savedView) {
    const snapshot = savedView
    savedView = null
    const [width, height] = graph.getSize()
    void graph.zoomTo(snapshot.zoom, true).then(() => {
      const position = graph.getViewportByCanvas(snapshot.center)
      return graph.translateBy(
        [width / 2 - Number(position[0]), height / 2 - Number(position[1])],
        true,
      )
    })
  }
  if (hubRippleFilter !== null) {
    hubRippleFilter = null
    buildHubRipple(graph)
  } else if (hubRippleRaf === 0) {
    buildHubRipple(graph)
  }
  if (ambientRaf === 0) startAmbient(graph)
}

function applyTheme(graph, theme) {
  vizTheme.value = theme
  stopEdgeFlow()
  stopAmbient()
  stopHubRipple()
  graph.updateNodeData(
    graph.getNodeData().map((node) => ({
      id: String(node.id),
      style: themeNodeStyle(
        theme,
        String(node.data?.baseColor ?? FALLBACK_COLOR),
        Number(node.data?.degree ?? 0),
      ),
    })),
  )
  for (const spec of hubRippleSpec) {
    const datum = graph.getNodeData(spec.id)
    const style = themeNodeStyle(
      theme,
      String(datum?.data?.baseColor ?? FALLBACK_COLOR),
      Number(datum?.data?.degree ?? 0),
    )
    spec.baseR = style.size / 2
    spec.color = style.fill
  }
  void graph.draw().then(() => {
    buildHubRipple(graph)
    startAmbient(graph)
  })
}

function applyEdgeLook(graph) {
  stopEdgeFlow()
  stopAmbient()
  stopHubRipple()
  graph.updateEdgeData(
    graph.getEdgeData().map((edge) => ({
      id: String(edge.id),
      style: {
        curveOffset: edgeCurved.value ? EDGE_CURVE_OFFSET : 0,
        endArrow: edgeArrow.value,
      },
    })),
  )
  void graph.draw().then(() => {
    buildHubRipple(graph)
    startAmbient(graph)
  })
}

function destroyGraph() {
  stopAllEffects()
  graphRef.value?.destroy()
  graphRef.value = null
  savedView = null
  focusedId.value = ''
  focusName.value = ''
}

function renderGraph(data) {
  const container = containerRef.value
  if (!container) return
  stopAllEffects()
  graphRef.value?.destroy()
  graphRef.value = null
  savedView = null
  if (!data?.nodes?.length) return

  const colors = buildTypeColors(data.nodes)
  const degree = {}
  for (const edge of data.edges) {
    degree[edge.source] = (degree[edge.source] || 0) + 1
    degree[edge.target] = (degree[edge.target] || 0) + 1
  }
  const radiusById = {}
  for (const node of data.nodes) {
    radiusById[node.id] = 12 + Math.min(degree[node.id] || 0, 12) * 1.5 + 22
  }
  const sortedDegrees = data.nodes
    .map((node) => degree[node.id] || 0)
    .sort((a, b) => b - a)
  const labelMinDegree =
    sortedDegrees.length > LABEL_BUDGET
      ? Math.max(sortedDegrees[LABEL_BUDGET], 1)
      : 0
  hubRippleSpec = [...data.nodes]
    .filter((node) => (degree[node.id] || 0) >= 6)
    .sort((a, b) => (degree[b.id] || 0) - (degree[a.id] || 0))
    .slice(0, 4)
    .map((node) => {
      const style = themeNodeStyle(
        vizTheme.value,
        colors[String(node.type || '').trim()] || FALLBACK_COLOR,
        degree[node.id] || 0,
      )
      return { id: node.id, color: style.fill, baseR: style.size / 2 }
    })

  const nameById = {}
  for (const node of data.nodes) nameById[node.id] = node.name
  const nodes = data.nodes.map((node) => ({
    id: node.id,
    data: {
      name: node.name,
      type: node.type || '',
      description: node.description || '',
      degree: degree[node.id] || 0,
      baseColor: colors[String(node.type || '').trim()] || FALLBACK_COLOR,
    },
  }))
  const edges = data.edges.map((edge) => ({
    id: `e_${edge.id}`,
    source: edge.source,
    target: edge.target,
    data: {
      label: edge.label || '',
      description: edge.description || '',
      sourceName: nameById[edge.source] || edge.source,
      targetName: nameById[edge.target] || edge.target,
    },
  }))
  const graphData = { nodes, edges }
  const styleOf = (datum) =>
    themeNodeStyle(
      vizTheme.value,
      String(datum.data?.baseColor ?? FALLBACK_COLOR),
      Number(datum.data?.degree ?? 0),
    )

  const graph = new Graph({
    container,
    autoResize: true,
    data: graphData,
    layout:
      layoutType.value === 'concentric'
        ? {
            type: 'concentric',
            sortBy: 'degree',
            preventOverlap: true,
            nodeSize: 60,
            equidistant: true,
          }
        : {
            type: 'd3-force',
            animation: false,
            manyBody: { strength: -150, distanceMax: 280, theta: 0.9 },
            link: { distance: 95, strength: 0.55 },
            collide: {
              radius: (node) => radiusById[node.id] ?? 34,
              strength: 1,
              iterations: 2,
            },
            x: { strength: 0.05 },
            y: { strength: 0.05 },
          },
    node: {
      style: {
        size: (datum) => styleOf(datum).size,
        fill: (datum) => styleOf(datum).fill,
        fillOpacity: (datum) => styleOf(datum).fillOpacity,
        stroke: (datum) => styleOf(datum).stroke,
        lineWidth: (datum) => styleOf(datum).lineWidth,
        shadowColor: (datum) => styleOf(datum).shadowColor,
        shadowBlur: (datum) => styleOf(datum).shadowBlur,
        shadowOffsetX: 0,
        shadowOffsetY: 0,
        opacity: 1,
        labelText: (datum) => String(datum.data?.name ?? ''),
        labelPlacement: 'bottom',
        labelFontSize: (datum) =>
          10 + Math.min(Number(datum.data?.degree ?? 0), 12) * 0.4,
        labelFontWeight: (datum) =>
          Number(datum.data?.degree ?? 0) >= 6 ? 600 : 400,
        labelFill: (datum) =>
          Number(datum.data?.degree ?? 0) >= 6 ? '#1E293B' : '#64748B',
        labelOpacity: (datum) =>
          Number(datum.data?.degree ?? 0) >= labelMinDegree ? 1 : 0,
        labelBackground: true,
        labelBackgroundFill: '#ffffff',
        labelBackgroundOpacity: (datum) =>
          Number(datum.data?.degree ?? 0) >= labelMinDegree ? 0.6 : 0,
        labelBackgroundRadius: 4,
      },
      state: {
        inactive: {
          opacity: 0.12,
          labelOpacity: 0,
          labelBackgroundOpacity: 0,
        },
        related: {
          labelOpacity: 1,
          labelBackgroundOpacity: 0.6,
        },
      },
    },
    edge: {
      type: 'quadratic',
      style: {
        stroke: EDGE_STROKE,
        lineWidth: 1,
        curveOffset: () => (edgeCurved.value ? EDGE_CURVE_OFFSET : 0),
        endArrow: () => edgeArrow.value,
        endArrowType: 'simple',
        endArrowSize: 6,
        opacity: EDGE_OPACITY,
        lineDash: 0,
      },
      state: {
        inactive: { opacity: 0.05 },
        flow: {
          stroke: '#6366F1',
          lineWidth: 1.5,
          lineDash: [6, 6],
          opacity: 0.95,
          endArrow: true,
        },
      },
    },
    behaviors: [
      { type: 'zoom-canvas', sensitivity: 1.6, trigger: ['Control'] },
      'drag-canvas',
      'drag-element',
    ],
    plugins: [
      {
        type: 'grid-line',
        follow: true,
        stroke: '#DDE3EB',
        lineWidth: 1,
        size: 20,
        border: false,
      },
      {
        type: 'minimap',
        size: [180, 120],
        padding: 8,
        maskStyle: {
          border: '1.5px solid #6366F1',
          background: 'rgba(99, 102, 241, 0.12)',
        },
        containerStyle: {
          borderRadius: '12px',
          border: '1px solid #E2E8F0',
          boxShadow: '0 6px 16px rgba(15, 23, 42, 0.10)',
          background: 'rgba(255, 255, 255, 0.92)',
          overflow: 'hidden',
        },
      },
      {
        type: 'tooltip',
        trigger: 'hover',
        enable: (event) => {
          if (!focusedId.value) return true
          const targetId = event?.target?.id
          if (targetId == null || !graphRef.value) return true
          try {
            return !(
              graphRef.value.getElementState(String(targetId)) || []
            ).includes('inactive')
          } catch {
            return true
          }
        },
        getContent: async (_event, items) => {
          const datum = items?.[0]?.data
          if (!datum) return ''
          if (datum.name !== undefined) {
            const name = escapeHtml(datum.name)
            const type = escapeHtml(entityTypeLabel(datum.type))
            const description = escapeHtml(datum.description)
            return `<div style="max-width:280px;padding:4px 2px">
              <div style="font-weight:600;color:#0f172a;margin-bottom:2px">${name}</div>
              ${type ? `<div style="font-size:12px;color:#6366f1;margin-bottom:4px">${type}</div>` : ''}
              ${description ? `<div style="font-size:12px;color:#475569;line-height:1.5;white-space:pre-line">${description}</div>` : ''}
            </div>`
          }
          if (datum.sourceName !== undefined) {
            const from = escapeHtml(datum.sourceName)
            const to = escapeHtml(datum.targetName)
            const detail = escapeHtml(datum.description || datum.label)
            return `<div style="max-width:280px;padding:4px 2px">
              <div style="font-size:11px;color:#94a3b8;margin-bottom:2px">关系</div>
              <div style="font-weight:600;color:#0f172a;margin-bottom:4px">${from} <span style="color:#6366f1">→</span> ${to}</div>
              ${detail ? `<div style="font-size:12px;color:#475569;line-height:1.5;white-space:pre-line">${detail}</div>` : ''}
            </div>`
          }
          return ''
        },
      },
    ],
  })

  graph.on(GraphEvent.AFTER_LAYOUT, () => {
    const settled =
      layoutType.value === 'd3-force'
        ? reshapeToViewport(graph).then(() => fitAllNodes(graph, false))
        : fitAllNodes(graph, false)
    void settled.then(() =>
      runEntrance(graph, () => {
        buildHubRipple(graph)
        startAmbient(graph)
      }),
    )
  })
  graph.on(GraphEvent.AFTER_TRANSFORM, () => {
    zoomPct.value = Math.round(graph.getZoom() * 100)
  })
  graph.on(NodeEvent.CLICK, (event) => {
    const id = event.target?.id
    if (id == null) return
    const nodeId = String(id)
    if (focusedId.value === nodeId) {
      clearFocus(graph)
      focusedId.value = ''
      focusName.value = ''
      return
    }
    applyFocus(graph, nodeId)
    focusedId.value = nodeId
    focusName.value = String(graph.getNodeData(nodeId)?.data?.name ?? nodeId)
  })
  graph.on(CanvasEvent.CLICK, () => {
    clearFocus(graph)
    focusedId.value = ''
    focusName.value = ''
  })
  graph.on(NodeEvent.DRAG_START, (event) => {
    ambientDragId = String(event.target?.id ?? '')
  })
  graph.on(NodeEvent.DRAG_END, (event) => {
    const id = String(event.target?.id ?? '')
    const item = ambientNodes.find((node) => node.id === id)
    if (item) {
      const position = graph.getElementPosition(id)
      item.baseX = Number(position[0])
      item.baseY = Number(position[1])
    }
    ambientDragId = ''
  })
  graphRef.value = graph
  void graph.render()
}

async function loadGraph(entity = activeEntity.value || undefined, overrides = {}) {
  loading.value = true
  errorMsg.value = ''
  try {
    const data = await getKnowledgeGraphApi({
      entity: entity || undefined,
      collection: scopeQuery.collection,
      doc: scopeQuery.doc,
      docId: scopeQuery.doc,
      depth: overrides.depth ?? depth.value,
      limit: overrides.limit ?? limit.value,
    })
    view.value = data || { nodes: [], edges: [], truncated: false }
    activeEntity.value = entity || ''
    focusedId.value = ''
    focusName.value = ''
    renderGraph(view.value)
  } catch (error) {
    errorMsg.value = error?.message || '加载图谱失败'
    view.value = null
    destroyGraph()
  } finally {
    loading.value = false
  }
}

async function loadKnowledgeBases() {
  try {
    const data = await getKnowledgeBasesApi({ current: 1, size: 100 })
    knowledgeBases.value = data?.records || []
  } catch {
    knowledgeBases.value = []
  }
}

async function loadDocuments(kbId) {
  docsLoading.value = true
  try {
    const data = await getKnowledgeDocumentsApi(kbId, { current: 1, size: 200 })
    documents.value = data?.records || []
  } catch {
    documents.value = []
  } finally {
    docsLoading.value = false
  }
}

async function fetchSuggestions() {
  try {
    suggestions.value = await getKnowledgeGraphEntitiesApi({
      keyword: keyword.value.trim() || undefined,
      limit: 10,
    })
  } catch {
    suggestions.value = []
  }
}

function handleKeywordInput() {
  suggestionsOpen.value = true
  window.clearTimeout(searchTimer)
  searchTimer = window.setTimeout(fetchSuggestions, 200)
}

function handleSuggestFocus() {
  window.clearTimeout(blurTimer)
  suggestionsOpen.value = true
  void fetchSuggestions()
}

function handleSuggestBlur() {
  window.clearTimeout(blurTimer)
  blurTimer = window.setTimeout(() => {
    suggestionsOpen.value = false
  }, 150)
}

function selectEntity(entity) {
  window.clearTimeout(blurTimer)
  keyword.value = entity
  suggestionsOpen.value = false
  void loadGraph(entity)
}

function handleSearch() {
  suggestionsOpen.value = false
  void loadGraph(keyword.value.trim())
}

function handleReset() {
  keyword.value = ''
  suggestionsOpen.value = false
  activeKb.value = null
  activeDoc.value = null
  documents.value = []
  scopeQuery = {}
  void loadGraph()
}

function selectKnowledgeBase(kb) {
  activeKb.value = kb
  activeDoc.value = null
  documents.value = []
  scopeQuery = { collection: kb?.collectionName }
  if (kb) void loadDocuments(kb.id)
  void loadGraph(activeEntity.value || undefined)
}

function selectDocument(doc) {
  activeDoc.value = doc
  scopeQuery = {
    collection: activeKb.value?.collectionName,
    doc: doc?.id,
  }
  void loadGraph(activeEntity.value || undefined)
}

function changeDepth(value) {
  depth.value = value
  void loadGraph(activeEntity.value || undefined, {
    depth: value,
    limit: limit.value,
  })
}

function changeLimit(value) {
  limit.value = value
  void loadGraph(activeEntity.value || undefined, {
    depth: depth.value,
    limit: value,
  })
}

function changeLayout(type) {
  layoutType.value = type
  if (view.value) renderGraph(view.value)
}

function changeTheme(theme) {
  if (graphRef.value) applyTheme(graphRef.value, theme)
}

function changeEdgeCurve(curved) {
  edgeCurved.value = curved
  if (graphRef.value) applyEdgeLook(graphRef.value)
}

function changeEdgeArrow(arrow) {
  edgeArrow.value = arrow
  if (graphRef.value) applyEdgeLook(graphRef.value)
}

function handleZoomIn() {
  void graphRef.value?.zoomBy(1.2, true)
}

function handleZoomOut() {
  void graphRef.value?.zoomBy(0.8, true)
}

function handleZoomReset() {
  void graphRef.value?.zoomTo(1, true)
}

function handleWheel(event) {
  const graph = graphRef.value
  if (!graph) return
  if (event.ctrlKey || event.metaKey) return
  event.preventDefault()
  void graph.translateBy([-event.deltaX, -event.deltaY], false)
}

function handleKeydown(event) {
  if (event.key === 'Escape' && graphRef.value) {
    clearFocus(graphRef.value)
    focusedId.value = ''
    focusName.value = ''
  }
}

function handleDocumentMouseDown(event) {
  const target = event.target
  if (settingsOpen.value && settingsRef.value && !settingsRef.value.contains(target)) {
    settingsOpen.value = false
  }
  if (scopeOpen.value && scopeRef.value && !scopeRef.value.contains(target)) {
    scopeOpen.value = false
  }
}

function toggleScope() {
  scopeOpen.value = !scopeOpen.value
  if (scopeOpen.value) settingsOpen.value = false
}

function toggleSettings() {
  settingsOpen.value = !settingsOpen.value
  if (settingsOpen.value) scopeOpen.value = false
}

onMounted(async () => {
  await nextTick()
  document.addEventListener('keydown', handleKeydown)
  document.addEventListener('mousedown', handleDocumentMouseDown)
  containerRef.value?.addEventListener('wheel', handleWheel, { passive: false })
  await Promise.all([loadKnowledgeBases(), loadGraph()])
})

onBeforeUnmount(() => {
  window.clearTimeout(searchTimer)
  window.clearTimeout(blurTimer)
  document.removeEventListener('keydown', handleKeydown)
  document.removeEventListener('mousedown', handleDocumentMouseDown)
  containerRef.value?.removeEventListener('wheel', handleWheel)
  destroyGraph()
})
</script>

<template>
  <div class="knowledge-graph-page">
    <div ref="containerRef" class="graph-canvas" />

    <div class="top-toolbar-wrap">
      <div class="top-toolbar">
        <div class="entity-search">
          <Search class="search-icon" :size="16" />
          <input
            v-model="keyword"
            autocomplete="off"
            placeholder="搜索实体，回车聚焦其子图..."
            @input="handleKeywordInput"
            @focus="handleSuggestFocus"
            @blur="handleSuggestBlur"
            @keydown.enter.prevent="handleSearch"
          />
          <div
            v-if="suggestionsOpen && suggestions.length"
            class="suggestion-popover"
            @mousedown.prevent
          >
            <button
              v-for="item in suggestions"
              :key="item"
              type="button"
              @mousedown.prevent="selectEntity(item)"
            >
              {{ item }}
            </button>
          </div>
        </div>

        <div ref="scopeRef" class="popover-anchor">
          <button
            type="button"
            class="toolbar-button"
            :class="{ active: scopeOpen }"
            title="按知识库或文档筛选"
            @click="toggleScope"
          >
            <Library :size="16" />
            <span class="scope-label">{{ scopeLabel }}</span>
          </button>
          <div v-if="scopeOpen" class="popover scope-popover">
            <section>
              <h4>知识库</h4>
              <div class="option-scroll">
                <button
                  type="button"
                  class="list-option"
                  :class="{ selected: !activeKb }"
                  @click="selectKnowledgeBase(null)"
                >
                  全部知识库
                </button>
                <button
                  v-for="kb in knowledgeBases"
                  :key="kb.id"
                  type="button"
                  class="list-option"
                  :class="{ selected: activeKb?.id === kb.id }"
                  @click="selectKnowledgeBase(kb)"
                >
                  {{ kb.name }}
                </button>
              </div>
            </section>
            <section v-if="activeKb">
              <h4>
                文档
                <Loader2 v-if="docsLoading" class="spin-icon" :size="13" />
              </h4>
              <div class="option-scroll">
                <button
                  type="button"
                  class="list-option"
                  :class="{ selected: !activeDoc }"
                  @click="selectDocument(null)"
                >
                  整个知识库
                </button>
                <button
                  v-for="doc in documents"
                  :key="doc.id"
                  type="button"
                  class="list-option"
                  :class="{ selected: activeDoc?.id === doc.id }"
                  @click="selectDocument(doc)"
                >
                  {{ doc.docName }}
                </button>
                <div v-if="!docsLoading && !documents.length" class="empty-option">
                  该知识库暂无文档
                </div>
              </div>
            </section>
          </div>
        </div>

        <button
          type="button"
          class="toolbar-button"
          title="重置为全图"
          :disabled="loading"
          @click="handleReset"
        >
          <RefreshCw :size="16" :class="{ 'spin-icon': loading }" />
          全图
        </button>

        <div ref="settingsRef" class="popover-anchor">
          <button
            type="button"
            class="icon-button"
            :class="{ active: settingsOpen }"
            title="显示设置"
            @click="toggleSettings"
          >
            <Settings :size="16" />
          </button>
          <div v-if="settingsOpen" class="popover settings-popover">
            <section>
              <h4>主题</h4>
              <div class="segmented four">
                <button
                  v-for="option in [
                    { key: 'outline', label: '描边' },
                    { key: 'pastel', label: '柔彩' },
                    { key: 'glass', label: '玻璃' },
                    { key: 'vivid', label: '鲜彩' },
                  ]"
                  :key="option.key"
                  type="button"
                  :class="{ selected: vizTheme === option.key }"
                  @click="changeTheme(option.key)"
                >
                  {{ option.label }}
                </button>
              </div>
            </section>
            <section>
              <h4>连线</h4>
              <div class="segmented">
                <button type="button" :class="{ selected: !edgeCurved }" @click="changeEdgeCurve(false)">直线</button>
                <button type="button" :class="{ selected: edgeCurved }" @click="changeEdgeCurve(true)">曲线</button>
              </div>
            </section>
            <section>
              <h4>箭头</h4>
              <div class="segmented">
                <button type="button" :class="{ selected: edgeArrow }" @click="changeEdgeArrow(true)">淡</button>
                <button type="button" :class="{ selected: !edgeArrow }" @click="changeEdgeArrow(false)">无</button>
              </div>
            </section>
            <section>
              <h4>布局</h4>
              <div class="segmented">
                <button type="button" :class="{ selected: layoutType === 'd3-force' }" @click="changeLayout('d3-force')">力导</button>
                <button type="button" :class="{ selected: layoutType === 'concentric' }" @click="changeLayout('concentric')">径向</button>
              </div>
            </section>
            <section>
              <h4>深度</h4>
              <div class="segmented">
                <button
                  v-for="value in [1, 2, 3]"
                  :key="value"
                  type="button"
                  :class="{ selected: depth === value }"
                  @click="changeDepth(value)"
                >
                  {{ value }}
                </button>
              </div>
            </section>
            <section>
              <h4>节点上限</h4>
              <div class="segmented">
                <button
                  v-for="value in [100, 200, 500]"
                  :key="value"
                  type="button"
                  :class="{ selected: limit === value }"
                  @click="changeLimit(value)"
                >
                  {{ value }}
                </button>
              </div>
            </section>
          </div>
        </div>
      </div>

      <span v-if="activeEntity" class="focus-query-pill">
        聚焦：{{ activeEntity }}
      </span>
    </div>

    <div v-if="stats" class="graph-stats">
      {{ stats.nodes }} 实体 · {{ stats.edges }} 关系
      <span v-if="view?.truncated"> · 已截断</span>
    </div>

    <div v-if="focusName" class="focus-hint">
      聚焦 <strong>{{ focusName }}</strong> · Esc 或点击空白退出
    </div>

    <div class="zoom-control">
      <button type="button" title="放大" @click="handleZoomIn">
        <Plus :size="16" />
      </button>
      <button type="button" class="zoom-value" title="重置为 100%" @click="handleZoomReset">
        {{ zoomPct }}%
      </button>
      <button type="button" title="缩小" @click="handleZoomOut">
        <Minus :size="16" />
      </button>
    </div>

    <div v-if="loading" class="loading-mask">
      <Loader2 :size="24" class="spin-icon loading-icon" />
    </div>

    <div v-else-if="errorMsg" class="empty-state">
      <Share2 :size="40" />
      <p>{{ errorMsg }}</p>
      <span>请确认已部署 LightRAG 图谱栈，并在后端开启知识图谱开关</span>
    </div>

    <div v-else-if="isEmpty" class="empty-state">
      <Share2 :size="40" />
      <p>暂无图谱数据</p>
      <span>导入并索引文档后，图谱将自动构建</span>
    </div>
  </div>
</template>

<style scoped>
.knowledge-graph-page {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  background: #fff;
  color: #334155;
}
.graph-canvas {
  width: 100%;
  height: 100%;
  background:
    radial-gradient(
      ellipse at 50% 42%,
      #ffffff 0%,
      #f4f6fa 58%,
      #e9edf4 100%
    );
}
.top-toolbar-wrap {
  position: absolute;
  left: 16px;
  top: 16px;
  z-index: 10;
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: calc(100% - 32px);
}
.top-toolbar {
  display: flex;
  align-items: center;
  gap: 4px;
  max-width: calc(100vw - 64px);
  padding: 6px;
  border: 1px solid #e2e8f0;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
  backdrop-filter: blur(8px);
}
.entity-search {
  position: relative;
  width: 256px;
}
.entity-search input {
  width: 100%;
  height: 36px;
  padding: 0 12px 0 36px;
  border: 1px solid transparent;
  border-radius: 12px;
  outline: none;
  background: transparent;
  color: #1e293b;
  font-size: 13px;
}
.entity-search input::placeholder {
  color: #94a3b8;
}
.search-icon {
  position: absolute;
  left: 12px;
  top: 10px;
  z-index: 1;
  color: #94a3b8;
  pointer-events: none;
}
.suggestion-popover {
  position: absolute;
  top: calc(100% + 5px);
  left: 0;
  z-index: 30;
  width: 100%;
  max-height: 256px;
  overflow-y: auto;
  padding: 4px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 12px 30px rgba(15, 23, 42, 0.14);
}
.suggestion-popover button {
  display: block;
  width: 100%;
  overflow: hidden;
  padding: 7px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #334155;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  cursor: pointer;
}
.suggestion-popover button:hover {
  background: #f8fafc;
}
.popover-anchor {
  position: relative;
}
.toolbar-button,
.icon-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 36px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: #64748b;
  font-size: 13px;
  cursor: pointer;
  transition: background 0.16s, color 0.16s;
}
.toolbar-button {
  gap: 5px;
  padding: 0 10px;
}
.icon-button {
  width: 36px;
  flex: 0 0 36px;
}
.toolbar-button:hover,
.icon-button:hover,
.toolbar-button.active,
.icon-button.active {
  background: #f1f5f9;
  color: #0f172a;
}
.toolbar-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}
.scope-label {
  max-width: 112px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.popover {
  position: absolute;
  top: calc(100% + 8px);
  z-index: 30;
  width: 256px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 14px 36px rgba(15, 23, 42, 0.14);
}
.scope-popover {
  left: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.settings-popover {
  right: 0;
  width: 224px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.popover section h4 {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 6px;
  color: #64748b;
  font-size: 12px;
  font-weight: 500;
}
.option-scroll {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 160px;
  overflow-y: auto;
}
.list-option {
  width: 100%;
  overflow: hidden;
  padding: 6px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #fff;
  color: #64748b;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  cursor: pointer;
}
.list-option:hover {
  background: #f8fafc;
}
.list-option.selected {
  border-color: #6366f1;
  background: #eef2ff;
  color: #4f46e5;
}
.empty-option {
  padding: 6px 10px;
  color: #94a3b8;
  font-size: 12px;
}
.segmented {
  display: flex;
  gap: 4px;
}
.segmented button {
  flex: 1;
  min-width: 0;
  padding: 5px 4px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #fff;
  color: #64748b;
  font-size: 12px;
  cursor: pointer;
}
.segmented button:hover {
  background: #f8fafc;
}
.segmented button.selected {
  border-color: #6366f1;
  background: #eef2ff;
  color: #4f46e5;
}
.focus-query-pill {
  align-self: flex-start;
  padding: 2px 10px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4f46e5;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  font-size: 12px;
}
.graph-stats {
  position: absolute;
  top: 16px;
  right: 16px;
  z-index: 10;
  padding: 5px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.9);
  color: #64748b;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
  backdrop-filter: blur(8px);
  font-size: 12px;
}
.graph-stats span {
  color: #d97706;
}
.focus-hint {
  position: absolute;
  bottom: 16px;
  left: 50%;
  z-index: 10;
  padding: 5px 12px;
  transform: translateX(-50%);
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.9);
  color: #64748b;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
  backdrop-filter: blur(8px);
  font-size: 12px;
  white-space: nowrap;
}
.focus-hint strong {
  color: #334155;
  font-weight: 500;
}
.zoom-control {
  position: absolute;
  right: 16px;
  bottom: 160px;
  z-index: 10;
  display: flex;
  width: 36px;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.08);
  backdrop-filter: blur(8px);
}
.zoom-control button {
  display: flex;
  width: 100%;
  height: 32px;
  align-items: center;
  justify-content: center;
  border: 0;
  background: transparent;
  color: #64748b;
  cursor: pointer;
}
.zoom-control button:hover {
  background: #f1f5f9;
}
.zoom-control .zoom-value {
  height: 26px;
  border-top: 1px solid #e2e8f0;
  border-bottom: 1px solid #e2e8f0;
  font-size: 10px;
  font-variant-numeric: tabular-nums;
}
.loading-mask {
  position: absolute;
  inset: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.6);
}
.loading-icon {
  color: #6366f1;
}
.empty-state {
  position: absolute;
  inset: 0;
  z-index: 9;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 7px;
  text-align: center;
  color: #cbd5e1;
  pointer-events: none;
}
.empty-state p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
}
.empty-state span {
  color: #94a3b8;
  font-size: 12px;
}
.spin-icon {
  animation: kg-spin 0.8s linear infinite;
}
@keyframes kg-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (max-width: 900px) {
  .top-toolbar {
    flex-wrap: wrap;
  }
  .entity-search {
    width: min(256px, calc(100vw - 200px));
  }
}
@media (prefers-reduced-motion: reduce) {
  .spin-icon {
    animation: none;
  }
}
</style>
