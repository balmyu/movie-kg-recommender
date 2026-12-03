<script setup>
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import {
  drag,
  forceCenter,
  forceCollide,
  forceLink,
  forceManyBody,
  forceSimulation,
  select,
  zoom,
  zoomIdentity
} from 'd3'

const props = defineProps({
  movieId: { type: Number, default: null },
  movieTitle: { type: String, default: '' },
  refreshKey: { type: Number, default: 0 }
})

const graphWrap = ref(null)
const svgElement = ref(null)
const loading = ref(false)
const errorMessage = ref('')
const graphData = ref({ nodes: [], links: [] })
const selectedNode = ref(null)
const expandingNodeId = ref('')
const expansionMessage = ref('点击任意节点，可继续探索相关关系')

let simulation
let resizeObserver
let requestController
let zoomBehavior
const positionCache = new Map()

const nodeColors = {
  movie: '#f1b84b',
  genre: '#6c8cff',
  tag: '#c874ff',
  rating: '#4fd6a0',
  user: '#ff7e8a',
  person: '#4ecdc4'
}

function nodeRadius(node) {
  if (node.type === 'movie') return node.id === `movie:${props.movieId}` ? 40 : 29
  if (node.type === 'genre') return 25
  if (node.type === 'tag') return 21
  if (node.type === 'user') return 23
  if (node.type === 'person') return 23
  return 19
}

function shortLabel(label, type) {
  const max = type === 'movie' ? 20 : 12
  return label.length > max ? `${label.slice(0, max)}…` : label
}

async function loadGraph() {
  if (!props.movieId) return

  requestController?.abort()
  requestController = new AbortController()
  loading.value = true
  errorMessage.value = ''
  selectedNode.value = null
  expandingNodeId.value = ''
  expansionMessage.value = '点击任意节点，可继续探索相关关系'
  positionCache.clear()

  try {
    const response = await fetch(`/api/graph/${props.movieId}`, {
      signal: requestController.signal
    })
    if (!response.ok) throw new Error(`HTTP ${response.status}`)

    graphData.value = await response.json()
    await nextTick()
    renderGraph()
  } catch (error) {
    if (error.name !== 'AbortError') {
      errorMessage.value = `图谱加载失败（${error.message}）`
    }
  } finally {
    loading.value = false
  }
}

function linkNodeId(endpoint) {
  return typeof endpoint === 'object' ? endpoint.id : endpoint
}

function mergeGraph(fragment, anchor) {
  const previousNodeIds = new Set(graphData.value.nodes.map((node) => node.id))
  const nodeMap = new Map(graphData.value.nodes.map((node) => [node.id, node]))
  const linkMap = new Map(
    graphData.value.links.map((link) => [
      `${linkNodeId(link.source)}|${link.type}|${linkNodeId(link.target)}`,
      { ...link, source: linkNodeId(link.source), target: linkNodeId(link.target) }
    ])
  )

  fragment.nodes.forEach((node, index) => {
    nodeMap.set(node.id, node)
    if (!previousNodeIds.has(node.id) && Number.isFinite(anchor.x) && Number.isFinite(anchor.y)) {
      const angle = index * 2.399
      const distance = 75 + (index % 3) * 24
      positionCache.set(node.id, {
        x: anchor.x + Math.cos(angle) * distance,
        y: anchor.y + Math.sin(angle) * distance
      })
    }
  })

  fragment.links.forEach((link) => {
    const source = linkNodeId(link.source)
    const target = linkNodeId(link.target)
    linkMap.set(`${source}|${link.type}|${target}`, { ...link, source, target })
  })

  const previousNodeCount = graphData.value.nodes.length
  const previousLinkCount = graphData.value.links.length
  graphData.value = { nodes: [...nodeMap.values()], links: [...linkMap.values()] }
  return {
    nodes: graphData.value.nodes.length - previousNodeCount,
    links: graphData.value.links.length - previousLinkCount
  }
}

async function expandNode(item) {
  selectedNode.value = item

  if (expandingNodeId.value) return

  let url
  if (item.type === 'movie') {
    const movieId = item.id.replace('movie:', '')
    url = `/api/graph/${encodeURIComponent(movieId)}`
  } else if (item.type === 'genre' || item.type === 'tag') {
    const params = new URLSearchParams({ type: item.type, value: item.label, limit: '8' })
    url = `/api/graph/expand?${params}`
  } else if (item.type === 'rating' || item.type === 'user' || item.type === 'person') {
    const value = item.id.slice(item.id.indexOf(':') + 1)
    const params = new URLSearchParams({ type: item.type, value, limit: '8' })
    url = `/api/graph/expand?${params}`
  } else {
    return
  }

  expandingNodeId.value = item.id
  expansionMessage.value = `正在展开“${item.label}”的相邻节点…`

  try {
    const response = await fetch(url)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)

    const fragment = await response.json()
    const added = mergeGraph(fragment, item)
    await nextTick()
    renderGraph()
    expansionMessage.value = added.nodes || added.links
      ? `已新增 ${added.nodes} 个节点、${added.links} 条关系`
      : '相关节点已经显示在当前图谱中'
  } catch (error) {
    expansionMessage.value = `展开失败（${error.message}）`
  } finally {
    expandingNodeId.value = ''
  }
}

function renderGraph() {
  if (!svgElement.value || !graphWrap.value || !graphData.value.nodes.length) return

  simulation?.stop()

  const width = Math.max(graphWrap.value.clientWidth, 680)
  const height = 580
  const nodes = graphData.value.nodes.map((node) => ({ ...node, ...(positionCache.get(node.id) || {}) }))
  const links = graphData.value.links.map((link) => ({ ...link }))
  const svg = select(svgElement.value)

  svg.selectAll('*').remove()
  svg.attr('viewBox', `0 0 ${width} ${height}`)

  const canvas = svg.append('g').attr('class', 'graph-canvas')
  zoomBehavior = zoom().scaleExtent([0.45, 2.6]).on('zoom', (event) => {
    canvas.attr('transform', event.transform)
  })
  svg.call(zoomBehavior)

  const link = canvas
    .append('g')
    .attr('class', 'graph-links')
    .selectAll('line')
    .data(links)
    .join('line')
    .attr('class', (item) => `graph-link link-${item.type.toLowerCase()}`)

  const linkLabel = canvas
    .append('g')
    .attr('class', 'graph-link-labels')
    .selectAll('text')
    .data(links)
    .join('text')
    .text((item) => item.label)

  const node = canvas
    .append('g')
    .attr('class', 'graph-nodes')
    .selectAll('g')
    .data(nodes)
    .join('g')
    .attr('class', (item) => `graph-node node-${item.type}`)
    .attr('tabindex', 0)
    .attr('role', 'button')
    .attr('aria-label', (item) => `${item.label}，${item.detail}`)
    .on('click', (_, item) => expandNode(item))
    .on('keydown', (event, item) => {
      if (event.key === 'Enter' || event.key === ' ') {
        event.preventDefault()
        expandNode(item)
      }
    })

  node
    .append('circle')
    .attr('r', nodeRadius)
    .attr('fill', (item) => nodeColors[item.type])
    .attr('stroke', (item) => `${nodeColors[item.type]}66`)

  node
    .append('text')
    .attr('class', 'node-label')
    .attr('y', (item) => nodeRadius(item) + 17)
    .text((item) => shortLabel(item.label, item.type))

  node
    .filter((item) => item.type === 'movie')
    .append('text')
    .attr('class', 'node-symbol')
    .attr('dy', '0.35em')
    .text('M')

  node
    .filter((item) => item.type !== 'movie')
    .append('text')
    .attr('class', 'node-symbol small')
    .attr('dy', '0.35em')
    .text((item) => ({ genre: 'G', tag: 'T', rating: '★', user: 'U', person: 'P' })[item.type])

  node.append('title').text((item) => `${item.label}\n${item.detail}`)

  simulation = forceSimulation(nodes)
    .force('link', forceLink(links).id((item) => item.id).distance((item) => item.type === 'HAS_RATING' ? 145 : 125).strength(0.72))
    .force('charge', forceManyBody().strength((item) => item.type === 'movie' ? -780 : -310))
    .force('center', forceCenter(width / 2, height / 2))
    .force('collision', forceCollide().radius((item) => nodeRadius(item) + 34))
    .on('tick', () => {
      link
        .attr('x1', (item) => item.source.x)
        .attr('y1', (item) => item.source.y)
        .attr('x2', (item) => item.target.x)
        .attr('y2', (item) => item.target.y)

      linkLabel
        .attr('x', (item) => (item.source.x + item.target.x) / 2)
        .attr('y', (item) => (item.source.y + item.target.y) / 2 - 5)

      node.attr('transform', (item) => `translate(${item.x},${item.y})`)
      nodes.forEach((item) => positionCache.set(item.id, { x: item.x, y: item.y }))
    })

  node.call(
    drag()
      .on('start', (event, item) => {
        if (!event.active) simulation.alphaTarget(0.3).restart()
        item.fx = item.x
        item.fy = item.y
      })
      .on('drag', (event, item) => {
        item.fx = event.x
        item.fy = event.y
      })
      .on('end', (event, item) => {
        if (!event.active) simulation.alphaTarget(0)
        item.fx = null
        item.fy = null
      })
  )
}

function resetView() {
  if (!svgElement.value || !zoomBehavior) return
  select(svgElement.value).transition().duration(350).call(zoomBehavior.transform, zoomIdentity)
  simulation?.alpha(0.5).restart()
}

watch(() => [props.movieId, props.refreshKey], loadGraph, { immediate: true })

watch(graphWrap, (element) => {
  if (!element) return
  resizeObserver = new ResizeObserver(() => renderGraph())
  resizeObserver.observe(element)
})

onBeforeUnmount(() => {
  requestController?.abort()
  resizeObserver?.disconnect()
  simulation?.stop()
})
</script>

<template>
  <div class="knowledge-graph-card">
    <div class="graph-toolbar">
      <div>
        <span>当前中心节点</span>
        <strong>{{ movieTitle }}</strong>
      </div>
      <div class="graph-stats" v-if="graphData.nodes.length">
        <span>{{ graphData.nodes.length }} 个节点</span>
        <span>{{ graphData.links.length }} 条关系</span>
        <button type="button" @click="resetView">重置视图</button>
        <button type="button" @click="loadGraph">收起扩展</button>
      </div>
    </div>

    <div class="graph-legend" aria-label="节点图例">
      <span><i class="legend-movie"></i>电影</span>
      <span><i class="legend-genre"></i>类型</span>
      <span><i class="legend-tag"></i>标签</span>
      <span><i class="legend-rating"></i>平均评分</span>
      <span><i class="legend-user"></i>高分用户</span>
      <span><i class="legend-person"></i>影视人物</span>
    </div>

    <div ref="graphWrap" class="graph-wrap">
      <div v-if="loading" class="graph-state">
        <span class="graph-loader"></span>
        正在从 Neo4j 读取关系…
      </div>
      <div v-else-if="errorMessage" class="graph-state graph-error">
        {{ errorMessage }}
        <button type="button" @click="loadGraph">重试</button>
      </div>
      <svg ref="svgElement" aria-label="电影知识图谱"></svg>

      <div v-if="selectedNode" class="node-inspector">
        <button type="button" aria-label="关闭节点详情" @click="selectedNode = null">×</button>
        <span>{{ selectedNode.type.toUpperCase() }}</span>
        <strong>{{ selectedNode.label }}</strong>
        <small>{{ selectedNode.detail }}</small>
        <em v-if="expandingNodeId === selectedNode.id">正在读取相邻关系…</em>
        <em v-else-if="selectedNode.type === 'rating'">点击查看打出 4 分及以上的用户</em>
        <em v-else-if="selectedNode.type === 'user'">点击查看该用户的其他高分电影</em>
        <em v-else-if="selectedNode.type === 'person'">点击查看该人物参与的其他电影</em>
        <em v-else>点击该节点可继续展开</em>
      </div>
    </div>

    <p class="graph-hint">
      <span>{{ expansionMessage }}</span>
      <span>滚轮缩放 · 拖动画布 · 拖拽节点</span>
    </p>
  </div>
</template>

<style scoped>
.knowledge-graph-card {
  border: 1px solid rgba(255, 255, 255, 0.09);
  border-radius: 20px;
  overflow: hidden;
  background: rgba(16, 22, 32, 0.92);
  box-shadow: 0 28px 90px rgba(0, 0, 0, 0.2);
}

.graph-toolbar {
  min-height: 74px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 15px 20px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.graph-toolbar span,
.graph-toolbar strong { display: block; }
.graph-toolbar span { color: #7e8999; font-size: 10px; letter-spacing: 0.1em; }
.graph-toolbar strong { max-width: 470px; margin-top: 5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 15px; }
.graph-stats { display: flex; align-items: center; gap: 14px; }
.graph-stats span { color: #aab2bf; letter-spacing: 0; font-size: 11px; }
.graph-stats button,
.graph-state button {
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 9px;
  padding: 8px 12px;
  color: #d8dde6;
  background: rgba(255, 255, 255, 0.04);
  cursor: pointer;
}
.graph-stats button:hover { border-color: rgba(241, 184, 75, 0.5); color: #f1b84b; }

.graph-legend { display: flex; flex-wrap: wrap; gap: 18px; padding: 12px 20px; border-bottom: 1px solid rgba(255, 255, 255, 0.06); color: #929baa; font-size: 11px; }
.graph-legend span { display: flex; align-items: center; gap: 7px; }
.graph-legend i { width: 8px; height: 8px; border-radius: 50%; }
.legend-movie { background: #f1b84b; }
.legend-genre { background: #6c8cff; }
.legend-tag { background: #c874ff; }
.legend-rating { background: #4fd6a0; }
.legend-user { background: #ff7e8a; }
.legend-person { background: #4ecdc4; }

.graph-wrap { position: relative; min-height: 580px; overflow: hidden; background: radial-gradient(circle at center, rgba(46, 61, 91, 0.22), transparent 48%), #0d121b; }
.graph-wrap::before { content: ''; position: absolute; inset: 0; pointer-events: none; opacity: 0.19; background-image: linear-gradient(rgba(255,255,255,.08) 1px, transparent 1px), linear-gradient(90deg, rgba(255,255,255,.08) 1px, transparent 1px); background-size: 38px 38px; }
.graph-wrap svg { position: relative; z-index: 1; width: 100%; height: 580px; display: block; cursor: grab; }
.graph-wrap svg:active { cursor: grabbing; }

.graph-state { position: absolute; inset: 0; z-index: 3; display: flex; align-items: center; justify-content: center; gap: 12px; color: #9ea7b5; background: rgba(13, 18, 27, 0.78); }
.graph-error { color: #ffaaa2; }
.graph-loader { width: 18px; height: 18px; border: 2px solid rgba(241,184,75,.2); border-top-color: #f1b84b; border-radius: 50%; animation: spin .8s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

.node-inspector { position: absolute; z-index: 4; right: 18px; bottom: 18px; min-width: 210px; padding: 16px; border: 1px solid rgba(255,255,255,.12); border-radius: 13px; background: rgba(22, 29, 42, .94); box-shadow: 0 18px 45px rgba(0,0,0,.28); }
.node-inspector button { position: absolute; right: 8px; top: 6px; border: 0; color: #778190; background: transparent; font-size: 20px; cursor: pointer; }
.node-inspector span, .node-inspector strong, .node-inspector small, .node-inspector em { display: block; }
.node-inspector span { color: #f1b84b; font-size: 9px; letter-spacing: .16em; }
.node-inspector strong { max-width: 230px; margin-top: 8px; font-size: 14px; }
.node-inspector small { margin-top: 6px; color: #929baa; }
.node-inspector em { margin-top: 11px; color: #6c8cff; font-size: 10px; font-style: normal; }
.graph-hint { display: flex; justify-content: space-between; gap: 16px; margin: 0; padding: 12px 20px; border-top: 1px solid rgba(255,255,255,.06); color: #687383; font-size: 10px; }
.graph-hint span:first-child { color: #aeb7c4; }

:deep(.graph-link) { stroke: rgba(150, 163, 183, 0.33); stroke-width: 1.2; }
:deep(.link-has_rating) { stroke: rgba(79, 214, 160, 0.48); }
:deep(.link-in_genre) { stroke: rgba(108, 140, 255, 0.45); }
:deep(.link-has_tag) { stroke: rgba(200, 116, 255, 0.38); }
:deep(.link-rated) { stroke: rgba(255, 126, 138, 0.48); }
:deep(.link-directed) { stroke: rgba(78, 205, 196, 0.60); }
:deep(.link-wrote) { stroke: rgba(78, 205, 196, 0.45); }
:deep(.link-acted_in) { stroke: rgba(78, 205, 196, 0.38); }
:deep(.graph-link-labels text) { fill: #667284; font-size: 8px; text-anchor: middle; pointer-events: none; }
:deep(.graph-node) { cursor: pointer; outline: none; }
:deep(.graph-node circle) { stroke-width: 8; transition: filter .18s ease, stroke-width .18s ease; }
:deep(.graph-node:hover circle), :deep(.graph-node:focus circle) { filter: brightness(1.15); stroke-width: 12; }
:deep(.node-label) { fill: #dce1e9; font-size: 10px; font-weight: 650; text-anchor: middle; pointer-events: none; }
:deep(.node-symbol) { fill: #17130b; font-size: 18px; font-weight: 900; text-anchor: middle; pointer-events: none; }
:deep(.node-symbol.small) { fill: rgba(8, 12, 18, .8); font-size: 11px; }

@media (max-width: 700px) {
  .graph-toolbar { align-items: flex-start; flex-direction: column; }
  .graph-stats { width: 100%; flex-wrap: wrap; }
  .graph-wrap, .graph-wrap svg { min-height: 500px; height: 500px; }
  .graph-link-labels { display: none; }
  .graph-hint { flex-direction: column; }
}
</style>
