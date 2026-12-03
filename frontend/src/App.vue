<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import KnowledgeGraph from './components/KnowledgeGraph.vue'
import UserProfileView from './components/UserProfileView.vue'
import RecommendationView from './components/RecommendationView.vue'

const query = ref('')
const submittedQuery = ref('')
const movies = ref([])
const selectedMovieId = ref(null)
const loading = ref(false)
const errorMessage = ref('')
const activeView = ref('explore')
const users = ref([])
const selectedUserId = ref(Number(localStorage.getItem('movie-current-user')) || 1)
const usersLoading = ref(false)
const voteLoading = ref(false)
const hasVoted = ref(false)
const voteMessage = ref('')
const ratingLoading = ref(false)
const hasRated = ref(false)
const userRating = ref(4)
const ratingMessage = ref('')
const graphRevision = ref(0)
let voteCheckSequence = 0
let ratingCheckSequence = 0

const selectedMovie = computed(() => {
  return movies.value.find((movie) => movie.movieId === selectedMovieId.value) ?? movies.value[0] ?? null
})

const resultTitle = computed(() => {
  if (!submittedQuery.value) return '热门电影'
  return `“${submittedQuery.value}”的搜索结果`
})

const selectedUser = computed(() => {
  return users.value.find((user) => user.userId === selectedUserId.value)
    ?? { userId: selectedUserId.value, username: `用户 ${selectedUserId.value}` }
})

function unwrapMovie(row) {
  return row?.movie ?? row
}

async function searchMovies() {
  const keyword = query.value.trim()
  loading.value = true
  errorMessage.value = ''

  try {
    const response = await fetch(`/search?q=${encodeURIComponent(keyword)}`)
    if (!response.ok) {
      throw new Error(`请求失败（HTTP ${response.status}）`)
    }

    const data = await response.json()
    movies.value = Array.isArray(data) ? data.map(unwrapMovie).filter(Boolean) : []
    submittedQuery.value = keyword
    selectedMovieId.value = movies.value[0]?.movieId ?? null
  } catch (error) {
    movies.value = []
    selectedMovieId.value = null
    errorMessage.value = `${error.message}。请确认 Spring Boot 已在 8080 端口启动。`
  } finally {
    loading.value = false
  }
}

function resetSearch() {
  activeView.value = 'explore'
  query.value = ''
  searchMovies()
}

function selectMovie(movie) {
  selectedMovieId.value = movie.movieId
}

async function loadUsers() {
  usersLoading.value = true
  try {
    const response = await fetch('/api/users?limit=1000')
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    users.value = await response.json()
    if (users.value.length && !users.value.some((user) => user.userId === selectedUserId.value)) {
      selectedUserId.value = users.value[0].userId
    }
  } catch (error) {
    console.error('用户列表加载失败', error)
  } finally {
    usersLoading.value = false
  }
}

async function checkVoteStatus() {
  const userId = selectedUserId.value
  const movieId = selectedMovieId.value
  const sequence = ++voteCheckSequence
  hasVoted.value = false
  voteMessage.value = ''
  if (!userId || !movieId) return

  try {
    const response = await fetch(`/api/users/${userId}/votes/${movieId}`)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    const status = await response.json()
    if (sequence === voteCheckSequence) hasVoted.value = status.voted
  } catch (error) {
    if (sequence === voteCheckSequence) voteMessage.value = '暂时无法读取投票状态'
  }
}

async function voteForSelectedMovie() {
  if (!selectedMovie.value || !selectedUserId.value || voteLoading.value || hasVoted.value) return
  voteLoading.value = true
  voteMessage.value = ''

  try {
    const response = await fetch(`/api/users/${selectedUserId.value}/votes/${selectedMovie.value.movieId}`, {
      method: 'POST'
    })
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    const result = await response.json()
    hasVoted.value = true
    selectedMovie.value.votes = result.movieVotes
    graphRevision.value += 1
    voteMessage.value = result.created ? '投票成功，记录已写入 Neo4j' : '你已经为这部电影投过票了'
  } catch (error) {
    voteMessage.value = `投票失败（${error.message}）`
  } finally {
    voteLoading.value = false
  }
}

async function checkRatingStatus() {
  const userId = selectedUserId.value
  const movieId = selectedMovieId.value
  const sequence = ++ratingCheckSequence
  hasRated.value = false
  userRating.value = 4
  ratingMessage.value = ''
  if (!userId || !movieId) return

  try {
    const response = await fetch(`/api/users/${userId}/ratings/${movieId}`)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    const status = await response.json()
    if (sequence === ratingCheckSequence) {
      hasRated.value = status.rated
      userRating.value = status.score ?? 4
    }
  } catch (error) {
    if (sequence === ratingCheckSequence) ratingMessage.value = '暂时无法读取你的评分'
  }
}

async function saveRating() {
  if (!selectedMovie.value || !selectedUserId.value || ratingLoading.value) return
  ratingLoading.value = true
  ratingMessage.value = ''

  try {
    const response = await fetch(`/api/users/${selectedUserId.value}/ratings/${selectedMovie.value.movieId}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ score: userRating.value })
    })
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    const result = await response.json()
    hasRated.value = true
    selectedMovie.value.averageRating = result.averageRating
    selectedMovie.value.ratingCount = result.ratingCount
    graphRevision.value += 1
    ratingMessage.value = result.created
      ? `评分成功：${Number(result.score).toFixed(1)} 分`
      : `评分已更新为 ${Number(result.score).toFixed(1)} 分`
  } catch (error) {
    ratingMessage.value = `评分保存失败（${error.message}）`
  } finally {
    ratingLoading.value = false
  }
}

async function openMovieFromProfile(movie) {
  activeView.value = 'explore'
  query.value = movie.title
  await searchMovies()
  const target = movies.value.find((item) => item.movieId === movie.movieId)
  if (target) selectMovie(target)
  requestAnimationFrame(() => document.querySelector('.content-section')?.scrollIntoView({ behavior: 'smooth' }))
}

function ratingText(value) {
  if (value === null || value === undefined) return '暂无评分'
  return Number(value).toFixed(1)
}

function ratingPercent(value) {
  return Math.max(0, Math.min(100, (Number(value || 0) / 5) * 100))
}

function movieMark(title) {
  return (title || 'M').replace(/[^A-Za-z0-9\u4e00-\u9fa5]/g, '').slice(0, 2).toUpperCase()
}

watch(selectedUserId, (userId) => {
  localStorage.setItem('movie-current-user', String(userId))
  checkVoteStatus()
  checkRatingStatus()
})

watch(selectedMovieId, () => {
  checkVoteStatus()
  checkRatingStatus()
})

onMounted(() => {
  searchMovies()
  loadUsers()
})
</script>

<template>
  <div class="app-shell">
    <header class="topbar">
      <a class="brand" href="#" aria-label="返回首页" @click.prevent="resetSearch">
        <span class="brand-mark" aria-hidden="true">
          <svg viewBox="0 0 48 48" role="img">
            <circle cx="24" cy="24" r="20" />
            <circle cx="17" cy="18" r="3" />
            <circle cx="31" cy="18" r="3" />
            <circle cx="17" cy="30" r="3" />
            <circle cx="31" cy="30" r="3" />
            <circle cx="24" cy="24" r="3" />
          </svg>
        </span>
        <span>
          <strong>光影图谱</strong>
          <small>Graph Movie Explorer</small>
        </span>
      </a>

      <div class="topbar-actions">
        <nav class="main-nav" aria-label="主导航">
          <button type="button" :class="{ active: activeView === 'explore' }" @click="activeView = 'explore'">
            电影探索
          </button>
          <button type="button" :class="{ active: activeView === 'profile' }" @click="activeView = 'profile'">
            个人中心
          </button>
          <button type="button" :class="{ active: activeView === 'recommendations' }" @click="activeView = 'recommendations'">
            为你推荐
          </button>
        </nav>

        <label class="user-switcher">
          <span>当前用户</span>
          <select v-model.number="selectedUserId" :disabled="usersLoading" aria-label="选择当前用户">
            <option v-for="user in users" :key="user.userId" :value="user.userId">
              {{ user.username }}
            </option>
            <option v-if="!users.length" :value="selectedUserId">{{ selectedUser.username }}</option>
          </select>
        </label>

        <div class="system-status">
          <span class="status-dot"></span>
          Neo4j
        </div>
      </div>
    </header>

    <main v-if="activeView === 'explore'">
      <section class="hero">
        <div class="hero-copy">
          <span class="eyebrow">MOVIELENS KNOWLEDGE GRAPH</span>
          <h1>从图关系中，找到你的下一部电影</h1>
          <p>查询 MovieLens 电影数据，探索知识图谱，并以当前用户身份投票；所有行为记录都会进入 Neo4j。</p>
        </div>

        <form class="search-box" role="search" @submit.prevent="searchMovies">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-4-4" />
          </svg>
          <input
            v-model="query"
            type="search"
            name="movie-query"
            autocomplete="off"
            placeholder="输入电影名称，例如 Matrix、Toy Story"
            aria-label="电影名称"
          />
          <button type="submit" :disabled="loading">
            {{ loading ? '查询中…' : '搜索电影' }}
          </button>
        </form>

        <div class="quick-searches" aria-label="快捷搜索">
          <span>试试：</span>
          <button v-for="keyword in ['Matrix', 'Toy Story', 'Batman']" :key="keyword" @click="query = keyword; searchMovies()">
            {{ keyword }}
          </button>
        </div>
      </section>

      <section class="content-section">
        <div class="section-heading">
          <div>
            <span class="section-kicker">MOVIE CATALOG</span>
            <h2>{{ resultTitle }}</h2>
          </div>
          <span v-if="!loading && !errorMessage" class="result-count">{{ movies.length }} 条结果</span>
        </div>

        <div v-if="errorMessage" class="state-card error-state" role="alert">
          <span class="state-icon">!</span>
          <div>
            <strong>暂时无法读取电影数据</strong>
            <p>{{ errorMessage }}</p>
          </div>
          <button @click="searchMovies">重新连接</button>
        </div>

        <div v-else-if="loading" class="results-layout" aria-label="正在加载">
          <div class="movie-list">
            <div v-for="index in 5" :key="index" class="movie-row skeleton-row">
              <span class="skeleton poster-skeleton"></span>
              <span class="skeleton text-skeleton"></span>
            </div>
          </div>
          <div class="detail-panel skeleton-panel"></div>
        </div>

        <div v-else-if="movies.length" class="results-layout">
          <div class="movie-list" aria-label="电影搜索结果">
            <button
              v-for="movie in movies"
              :key="movie.movieId"
              class="movie-row"
              :class="{ active: selectedMovie?.movieId === movie.movieId }"
              @click="selectMovie(movie)"
            >
              <span class="mini-poster" aria-hidden="true">{{ movieMark(movie.title) }}</span>
              <span class="movie-primary">
                <strong>{{ movie.title }}</strong>
                <small>{{ movie.released || '年份未知' }} · MovieLens #{{ movie.movieId }}</small>
              </span>
              <span class="movie-rating">
                <strong><span>★</span> {{ ratingText(movie.averageRating) }}</strong>
                <small>{{ movie.ratingCount || 0 }} 人评分</small>
              </span>
              <svg class="row-arrow" viewBox="0 0 24 24" aria-hidden="true"><path d="m9 18 6-6-6-6" /></svg>
            </button>
          </div>

          <aside v-if="selectedMovie" class="detail-panel">
            <div class="detail-poster">
              <span>{{ movieMark(selectedMovie.title) }}</span>
              <small>MovieLens</small>
            </div>

            <span class="detail-label">SELECTED MOVIE</span>
            <h3>{{ selectedMovie.title }}</h3>
            <p class="detail-meta">{{ selectedMovie.released || '上映年份未知' }} · ID {{ selectedMovie.movieId }}</p>

            <div class="score-card">
              <div class="score-value">
                <strong>{{ ratingText(selectedMovie.averageRating) }}</strong>
                <span>/ 5.0</span>
              </div>
              <div class="score-summary">
                <span class="stars">★★★★★</span>
                <small>来自 {{ selectedMovie.ratingCount || 0 }} 条用户评分</small>
              </div>
              <div class="score-track" aria-hidden="true">
                <span :style="{ width: `${ratingPercent(selectedMovie.averageRating)}%` }"></span>
              </div>
            </div>

            <dl class="data-list">
              <div>
                <dt>IMDb 编号</dt>
                <dd>{{ selectedMovie.imdbId ? `tt${selectedMovie.imdbId}` : '暂无' }}</dd>
              </div>
              <div>
                <dt>TMDB 编号</dt>
                <dd>{{ selectedMovie.tmdbId || '暂无' }}</dd>
              </div>
              <div>
                <dt>数据来源</dt>
                <dd>MovieLens</dd>
              </div>
              <div>
                <dt>用户投票</dt>
                <dd>{{ selectedMovie.votes || 0 }} 票</dd>
              </div>
            </dl>

            <div class="user-rating-card">
              <div class="user-rating-heading">
                <div>
                  <span>我的评分</span>
                  <small>{{ hasRated ? '可以随时更新评分' : '评分将写入 Neo4j' }}</small>
                </div>
                <strong>{{ Number(userRating).toFixed(1) }}</strong>
              </div>
              <input
                v-model.number="userRating"
                type="range"
                min="0.5"
                max="5"
                step="0.5"
                aria-label="我的电影评分"
              />
              <div class="rating-scale" aria-hidden="true"><span>0.5</span><span>2.5</span><span>5.0</span></div>
              <button type="button" :disabled="ratingLoading" @click="saveRating">
                {{ ratingLoading ? '正在保存…' : hasRated ? '更新我的评分' : '提交评分' }}
              </button>
              <p v-if="ratingMessage" :class="{ success: hasRated }">{{ ratingMessage }}</p>
            </div>

            <div class="detail-actions">
              <button
                type="button"
                class="vote-action"
                :class="{ voted: hasVoted }"
                :disabled="voteLoading || hasVoted"
                @click="voteForSelectedMovie"
              >
                <span aria-hidden="true">{{ hasVoted ? '✓' : '▲' }}</span>
                {{ voteLoading ? '正在投票…' : hasVoted ? '已为该电影投票' : `以${selectedUser.username}身份投票` }}
              </button>
              <a
                v-if="selectedMovie.imdbId"
                :href="`https://www.imdb.com/title/tt${selectedMovie.imdbId}`"
                target="_blank"
                rel="noreferrer"
              >
                查看 IMDb
                <span aria-hidden="true">↗</span>
              </a>
              <span v-else class="disabled-action">暂无外部链接</span>
            </div>
            <p v-if="voteMessage" class="vote-message" :class="{ success: hasVoted }">{{ voteMessage }}</p>
          </aside>
        </div>

        <div v-else class="state-card empty-state">
          <span class="state-icon">⌕</span>
          <div>
            <strong>没有找到相关电影</strong>
            <p>换一个英文片名或减少关键词后再试试。</p>
          </div>
          <button @click="resetSearch">返回热门电影</button>
        </div>
      </section>

      <section v-if="selectedMovie" id="knowledge-graph" class="graph-section">
        <div class="section-heading graph-heading">
          <div>
            <span class="section-kicker">NEO4J RELATIONSHIP EXPLORER</span>
            <h2>电影知识图谱</h2>
          </div>
          <p>以当前电影为中心，展示全部类型、标签以及汇总后的平均评分关系。</p>
        </div>
        <KnowledgeGraph
          :movie-id="selectedMovie.movieId"
          :movie-title="selectedMovie.title"
          :refresh-key="graphRevision"
        />
      </section>
    </main>

    <RecommendationView
      v-else-if="activeView === 'recommendations'"
      :user-id="selectedUserId"
      :user-name="selectedUser.username"
      @open-movie="openMovieFromProfile"
    />

    <UserProfileView
      v-else
      :user-id="selectedUserId"
      @open-movie="openMovieFromProfile"
    />

    <footer>
      <span>基于 MovieLens 数据集构建</span>
      <span>Vue 3 · Spring Boot · Neo4j</span>
    </footer>
  </div>
</template>
