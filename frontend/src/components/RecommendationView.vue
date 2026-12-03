<script setup>
import { computed, onMounted, ref, watch } from 'vue'

const props = defineProps({
  userId: { type: Number, required: true },
  userName: { type: String, required: true }
})

const emit = defineEmits(['open-movie'])

const recommendations = ref([])
const metrics = ref(null)
const loading = ref(false)
const metricsLoading = ref(false)
const errorMessage = ref('')
const metricsError = ref('')

const metricCards = computed(() => [
  {
    key: 'recall',
    label: `Recall@${metrics.value?.cutoff ?? 10}`,
    value: formatMetric(metrics.value?.recallAtK),
    detail: '留出电影被召回的比例'
  },
  {
    key: 'hit-rate',
    label: `HitRate@${metrics.value?.cutoff ?? 10}`,
    value: formatMetric(metrics.value?.hitRateAtK),
    detail: '推荐列表命中目标的用户比例'
  },
  {
    key: 'ndcg',
    label: `NDCG@${metrics.value?.cutoff ?? 10}`,
    value: formatMetric(metrics.value?.ndcgAtK),
    detail: metrics.value
      ? `热门基线 ${formatMetric(metrics.value.popularityNdcgAtK)}`
      : '越靠前命中，指标越高'
  },
  {
    key: 'diversity',
    label: '列表内多样性',
    value: formatMetric(metrics.value?.intraListDiversity),
    detail: '类型差异越丰富，指标越高'
  },
  {
    key: 'coverage',
    label: '目录覆盖率',
    value: formatMetric(metrics.value?.catalogCoverage),
    detail: metrics.value
      ? `${metrics.value.uniqueRecommendedMovies} / ${metrics.value.catalogSize} 部电影`
      : '推荐结果覆盖电影目录的比例'
  },
  {
    key: 'lift',
    label: '相对热门基线',
    value: formatLift(metrics.value?.ndcgLiftOverPopularity),
    detail: '混合推荐的 NDCG 相对提升'
  }
])

async function loadRecommendations() {
  if (!props.userId) return
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await fetch(`/api/users/${props.userId}/recommendations?limit=12`)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    recommendations.value = await response.json()
  } catch (error) {
    recommendations.value = []
    errorMessage.value = `推荐结果加载失败（${error.message}）`
  } finally {
    loading.value = false
  }
}

async function loadMetrics(refresh = false) {
  metricsLoading.value = true
  metricsError.value = ''
  try {
    const response = await fetch(`/api/recommendations/metrics?sample=20&k=10&refresh=${refresh}`)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    metrics.value = await response.json()
  } catch (error) {
    metrics.value = null
    metricsError.value = `评估指标加载失败（${error.message}）`
  } finally {
    metricsLoading.value = false
  }
}

async function refreshAll() {
  await Promise.all([loadRecommendations(), loadMetrics(true)])
}

function formatMetric(value) {
  if (value === null || value === undefined || !metrics.value?.evaluatedUsers) return '—'
  return `${(Number(value) * 100).toFixed(1)}%`
}

function formatScore(value) {
  return `${Math.round(Math.max(0, Math.min(1, Number(value || 0))) * 100)}%`
}

function formatLift(value) {
  if (value === null || value === undefined || !metrics.value?.evaluatedUsers) return '—'
  const number = Number(value)
  return `${number > 0 ? '+' : ''}${(number * 100).toFixed(1)}%`
}

function ratingText(value) {
  return value === null || value === undefined ? '暂无' : Number(value).toFixed(1)
}

function movieMark(title) {
  return (title || 'M').replace(/[^A-Za-z0-9\u4e00-\u9fa5]/g, '').slice(0, 2).toUpperCase()
}

watch(() => props.userId, loadRecommendations, { immediate: true })
onMounted(() => loadMetrics())
</script>

<template>
  <main class="recommendation-page">
    <section class="recommendation-hero">
      <div>
        <span class="eyebrow">EXPLAINABLE HYBRID RECOMMENDATION</span>
        <h1>为 {{ userName }} 找到下一部好电影</h1>
        <p>通过类型、标签、主创、相似用户和热门口碑多路召回，再经混合排序与多样性重排生成结果。</p>
      </div>
      <button type="button" class="recommendation-refresh" :disabled="loading || metricsLoading" @click="refreshAll">
        <span aria-hidden="true">↻</span>
        {{ loading || metricsLoading ? '正在计算…' : '重新计算' }}
      </button>
    </section>

    <section class="evaluation-section" aria-labelledby="evaluation-heading">
      <div class="recommendation-heading">
        <div>
          <span class="section-kicker">GLOBAL OFFLINE EVALUATION</span>
          <h2 id="evaluation-heading">全局推荐效果评估</h2>
        </div>
        <div class="evaluation-meta">
          <strong>{{ metrics?.evaluatedUsers ?? 0 }}</strong>
          <span>位有效评估用户</span>
        </div>
      </div>

      <div class="metric-card-grid" :class="{ loading: metricsLoading }">
        <article v-for="metric in metricCards" :key="metric.key" class="metric-card">
          <span>{{ metric.label }}</span>
          <strong>{{ metricsLoading ? '···' : metric.value }}</strong>
          <small>{{ metric.detail }}</small>
        </article>
      </div>

      <p v-if="metricsError" class="recommendation-error">{{ metricsError }}</p>
      <div v-else class="evaluation-protocol">
        <span>评估协议</span>
        <p>{{ metrics?.protocol ?? '正在读取评估配置…' }}</p>
        <small>这是针对推荐算法的全局离线指标，与顶部当前用户无关；切换用户只会更新下方推荐列表。</small>
      </div>
    </section>

    <section class="recommendation-results" aria-labelledby="recommendation-heading">
      <div class="recommendation-heading">
        <div>
          <span class="section-kicker">PERSONALIZED FOR YOU</span>
          <h2 id="recommendation-heading">本次推荐</h2>
        </div>
        <span class="recommendation-count">{{ recommendations.length }} 部 · 混合图推荐</span>
      </div>

      <div v-if="errorMessage" class="state-card error-state" role="alert">
        <span class="state-icon">!</span>
        <div><strong>暂时无法生成推荐</strong><p>{{ errorMessage }}</p></div>
        <button type="button" @click="loadRecommendations">重新加载</button>
      </div>

      <div v-else-if="loading" class="recommendation-grid" aria-label="正在生成推荐">
        <article v-for="index in 6" :key="index" class="recommendation-card recommendation-skeleton">
          <span class="skeleton recommendation-poster-skeleton"></span>
          <span class="skeleton recommendation-text-skeleton"></span>
          <span class="skeleton recommendation-reason-skeleton"></span>
        </article>
      </div>

      <div v-else-if="recommendations.length" class="recommendation-grid">
        <article v-for="(movie, index) in recommendations" :key="movie.movieId" class="recommendation-card">
          <div class="recommendation-card-top">
            <span class="recommendation-rank">#{{ String(index + 1).padStart(2, '0') }}</span>
            <span class="recommendation-score"><strong>{{ formatScore(movie.score) }}</strong> 匹配</span>
          </div>

          <div class="recommendation-movie">
            <div class="recommendation-poster" aria-hidden="true">
              <span>{{ movieMark(movie.title) }}</span>
              <small>{{ movie.released || '—' }}</small>
            </div>
            <div>
              <span class="recommendation-strategy">TWO-STAGE HYBRID GRAPH</span>
              <h3>{{ movie.title }}</h3>
              <p><b>★ {{ ratingText(movie.averageRating) }}</b> · {{ movie.ratingCount }} 条评分 · {{ movie.votes }} 票</p>
            </div>
          </div>

          <div class="genre-chips">
            <span v-for="genre in movie.genres.slice(0, 4)" :key="genre">{{ genre }}</span>
            <span v-if="!movie.genres.length">综合口碑</span>
          </div>

          <div class="reason-panel">
            <span>推荐原因</span>
            <ul>
              <li v-for="reason in movie.reasons" :key="reason">{{ reason }}</li>
            </ul>
          </div>

          <button type="button" class="open-recommendation" @click="emit('open-movie', movie)">
            查看电影与知识图谱 <span aria-hidden="true">→</span>
          </button>
        </article>
      </div>

      <div v-else class="state-card empty-state">
        <span class="state-icon">◇</span>
        <div>
          <strong>还没有可推荐的电影</strong>
          <p>先为几部电影评分，系统就能建立更准确的兴趣画像。</p>
        </div>
      </div>
    </section>
  </main>
</template>
