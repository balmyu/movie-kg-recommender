<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  userId: { type: Number, required: true }
})

const emit = defineEmits(['open-movie'])

const profile = ref(null)
const loading = ref(false)
const errorMessage = ref('')

const maxGenreCount = computed(() => {
  return Math.max(1, ...(profile.value?.favoriteGenres ?? []).map((genre) => genre.movieCount))
})

async function loadProfile() {
  if (!props.userId) return
  loading.value = true
  errorMessage.value = ''

  try {
    const response = await fetch(`/api/users/${props.userId}/profile`)
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    profile.value = await response.json()
  } catch (error) {
    profile.value = null
    errorMessage.value = `个人信息加载失败（${error.message}）`
  } finally {
    loading.value = false
  }
}

function score(value) {
  return Number(value || 0).toFixed(1)
}

function formatRatingDate(timestamp) {
  if (!timestamp) return '时间未知'
  return new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'short', day: 'numeric' })
    .format(new Date(timestamp * 1000))
}

function formatVoteDate(timestamp) {
  if (!timestamp) return '刚刚投票'
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit'
  }).format(new Date(timestamp))
}

watch(() => props.userId, loadProfile, { immediate: true })
</script>

<template>
  <main class="profile-page">
    <section class="profile-hero">
      <div class="profile-identity">
        <span class="profile-avatar">U{{ userId }}</span>
        <div>
          <span class="profile-kicker">MOVIELENS USER PROFILE</span>
          <h1>{{ profile?.username || `用户 ${userId}` }}</h1>
          <p>根据评分行为生成的电影兴趣画像与投票记录</p>
        </div>
      </div>
      <button type="button" :disabled="loading" @click="loadProfile">
        {{ loading ? '更新中…' : '刷新数据' }}
      </button>
    </section>

    <section v-if="errorMessage" class="profile-state">
      <strong>暂时无法读取个人中心</strong>
      <span>{{ errorMessage }}</span>
      <button type="button" @click="loadProfile">重新加载</button>
    </section>

    <section v-else-if="loading && !profile" class="profile-state">
      <span class="profile-loader"></span>
      正在分析用户的评分关系…
    </section>

    <template v-else-if="profile">
      <section class="metric-grid" aria-label="用户数据概览">
        <article>
          <span>评分电影</span>
          <strong>{{ profile.ratingCount }}</strong>
          <small>MovieLens 历史评分</small>
        </article>
        <article>
          <span>平均打分</span>
          <strong>{{ score(profile.averageScore) }}</strong>
          <small>满分 5.0</small>
        </article>
        <article>
          <span>高分电影</span>
          <strong>{{ profile.highRatingCount }}</strong>
          <small>评分不低于 4.0</small>
        </article>
        <article>
          <span>我的投票</span>
          <strong>{{ profile.voteCount }}</strong>
          <small>已写入 Neo4j</small>
        </article>
      </section>

      <section class="profile-grid">
        <article class="profile-card genre-card">
          <header>
            <div>
              <span>INTEREST GRAPH</span>
              <h2>偏好类型</h2>
            </div>
            <small>基于高分电影</small>
          </header>
          <div v-if="profile.favoriteGenres.length" class="genre-list">
            <div v-for="genre in profile.favoriteGenres" :key="genre.name" class="genre-item">
              <div><strong>{{ genre.name }}</strong><span>{{ genre.movieCount }} 部</span></div>
              <i><b :style="{ width: `${(genre.movieCount / maxGenreCount) * 100}%` }"></b></i>
            </div>
          </div>
          <p v-else class="empty-copy">该用户还没有足够的高分记录。</p>
        </article>

        <article class="profile-card rating-card">
          <header>
            <div>
              <span>RATING HISTORY</span>
              <h2>最近评分</h2>
            </div>
            <small>最近 10 条</small>
          </header>
          <div class="activity-list">
            <button
              v-for="rating in profile.recentRatings"
              :key="`${rating.movieId}-${rating.timestamp}`"
              type="button"
              @click="emit('open-movie', rating)"
            >
              <span class="activity-score">★ {{ score(rating.score) }}</span>
              <span class="activity-copy">
                <strong>{{ rating.title }}</strong>
                <small>{{ rating.released || '年份未知' }} · {{ formatRatingDate(rating.timestamp) }}</small>
              </span>
              <span class="activity-arrow">›</span>
            </button>
          </div>
        </article>

        <article class="profile-card vote-card">
          <header>
            <div>
              <span>VOTE RECORDS</span>
              <h2>我的投票记录</h2>
            </div>
            <small>{{ profile.votes.length }} 条记录</small>
          </header>
          <div v-if="profile.votes.length" class="vote-grid">
            <button
              v-for="vote in profile.votes"
              :key="vote.movieId"
              type="button"
              @click="emit('open-movie', vote)"
            >
              <span class="vote-mark">V</span>
              <span>
                <strong>{{ vote.title }}</strong>
                <small>{{ vote.released || '年份未知' }} · {{ formatVoteDate(vote.timestamp) }}</small>
              </span>
              <em>已投票</em>
            </button>
          </div>
          <div v-else class="vote-empty">
            <span>✓</span>
            <div>
              <strong>还没有投票记录</strong>
              <p>回到电影页面，为你喜欢的电影投出第一票。</p>
            </div>
          </div>
        </article>
      </section>
    </template>
  </main>
</template>

<style scoped>
.profile-page { padding: 54px clamp(22px, 7vw, 112px) 80px; }
.profile-hero { display: flex; align-items: center; justify-content: space-between; gap: 28px; margin-bottom: 28px; }
.profile-identity { display: flex; align-items: center; gap: 22px; }
.profile-avatar { width: 82px; height: 82px; display: grid; place-items: center; flex: 0 0 auto; border: 1px solid rgba(241,184,75,.35); border-radius: 24px; color: #18130a; background: linear-gradient(145deg, #ffd984, #d89c32); box-shadow: 0 18px 55px rgba(216,156,50,.16); font-size: 22px; font-weight: 900; }
.profile-kicker, .profile-card header span { color: var(--accent); font-size: 10px; font-weight: 750; letter-spacing: .18em; }
.profile-hero h1 { margin: 7px 0 4px; font-size: 38px; }
.profile-hero p { margin: 0; color: var(--muted); font-size: 13px; }
.profile-hero > button, .profile-state button { border: 1px solid var(--line); border-radius: 11px; padding: 11px 16px; color: #dbe0e8; background: rgba(255,255,255,.045); cursor: pointer; }
.profile-hero > button:hover, .profile-state button:hover { border-color: rgba(241,184,75,.45); color: var(--accent); }
.profile-hero > button:disabled { opacity: .55; }
.profile-state { min-height: 210px; display: flex; align-items: center; justify-content: center; gap: 13px; border: 1px solid var(--line); border-radius: 18px; color: var(--muted); background: rgba(20,26,37,.8); }
.profile-state strong { color: #fff; }
.profile-loader { width: 20px; height: 20px; border: 2px solid rgba(241,184,75,.2); border-top-color: var(--accent); border-radius: 50%; animation: spin .8s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
.metric-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-bottom: 18px; }
.metric-grid article { padding: 20px; border: 1px solid var(--line); border-radius: 16px; background: linear-gradient(145deg, rgba(28,36,51,.94), rgba(18,24,34,.9)); }
.metric-grid span, .metric-grid strong, .metric-grid small { display: block; }
.metric-grid span { color: var(--muted); font-size: 11px; }
.metric-grid strong { margin: 8px 0 5px; font-size: 29px; }
.metric-grid small { color: #697382; font-size: 10px; }
.profile-grid { display: grid; grid-template-columns: minmax(280px,.75fr) minmax(420px,1.25fr); gap: 18px; }
.profile-card { border: 1px solid var(--line); border-radius: 18px; background: rgba(20,26,37,.84); overflow: hidden; }
.profile-card header { min-height: 74px; display: flex; align-items: center; justify-content: space-between; gap: 20px; padding: 17px 20px; border-bottom: 1px solid var(--line); }
.profile-card header h2 { margin: 5px 0 0; font-size: 18px; }
.profile-card header small { color: var(--muted); font-size: 10px; }
.genre-list { display: grid; gap: 18px; padding: 22px; }
.genre-item > div { display: flex; justify-content: space-between; margin-bottom: 8px; font-size: 12px; }
.genre-item span { color: var(--muted); }
.genre-item i { height: 4px; display: block; overflow: hidden; border-radius: 10px; background: rgba(255,255,255,.07); }
.genre-item b { height: 100%; display: block; border-radius: inherit; background: linear-gradient(90deg, #5e82ff, #9a7cff); }
.activity-list button { width: 100%; min-height: 66px; display: grid; grid-template-columns: 58px minmax(0,1fr) 20px; align-items: center; gap: 13px; padding: 11px 18px; border: 0; border-bottom: 1px solid var(--line); text-align: left; background: transparent; cursor: pointer; }
.activity-list button:last-child { border-bottom: 0; }
.activity-list button:hover, .vote-grid button:hover { background: rgba(255,255,255,.04); }
.activity-score { color: var(--accent); font-size: 12px; font-weight: 750; }
.activity-copy strong, .activity-copy small { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.activity-copy strong { font-size: 12px; }
.activity-copy small { margin-top: 5px; color: var(--muted); font-size: 10px; }
.activity-arrow { color: #596474; font-size: 23px; }
.vote-card { grid-column: 1 / -1; }
.vote-grid { display: grid; grid-template-columns: repeat(2, 1fr); }
.vote-grid button { min-width: 0; min-height: 76px; display: grid; grid-template-columns: 40px minmax(0,1fr) auto; align-items: center; gap: 13px; padding: 13px 18px; border: 0; border-right: 1px solid var(--line); border-bottom: 1px solid var(--line); text-align: left; background: transparent; cursor: pointer; }
.vote-mark { width: 38px; height: 44px; display: grid; place-items: center; border-radius: 9px; color: #ffda88; background: #26344d; font-weight: 850; }
.vote-grid strong, .vote-grid small { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vote-grid strong { font-size: 12px; }
.vote-grid small { margin-top: 5px; color: var(--muted); font-size: 10px; }
.vote-grid em { color: #56d69b; font-size: 10px; font-style: normal; }
.vote-empty { min-height: 130px; display: flex; align-items: center; justify-content: center; gap: 16px; color: var(--muted); }
.vote-empty > span { width: 42px; height: 42px; display: grid; place-items: center; border-radius: 50%; color: #56d69b; background: rgba(86,214,155,.1); }
.vote-empty strong { color: #fff; font-size: 13px; }
.vote-empty p, .empty-copy { margin: 6px 0 0; color: var(--muted); font-size: 11px; }
.empty-copy { padding: 24px; }
@media (max-width: 900px) {
  .metric-grid { grid-template-columns: repeat(2, 1fr); }
  .profile-grid { grid-template-columns: 1fr; }
  .vote-card { grid-column: auto; }
  .vote-grid { grid-template-columns: 1fr; }
}
@media (max-width: 620px) {
  .profile-page { padding-top: 34px; }
  .profile-hero, .profile-identity { align-items: flex-start; }
  .profile-hero { flex-direction: column; }
  .profile-avatar { width: 62px; height: 62px; border-radius: 18px; font-size: 17px; }
  .profile-hero h1 { font-size: 28px; }
  .metric-grid { grid-template-columns: 1fr 1fr; gap: 9px; }
  .metric-grid article { padding: 15px; }
}
</style>
