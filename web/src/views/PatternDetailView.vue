<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Camera, CopyDocument, Edit, Share } from '@element-plus/icons-vue'
import { getPattern, getPatternColors } from '@/api/pattern'
import { hasCode } from '@/api/http'
import type { ColorUsage, FavoriteResult, PatternDetail, PatternStatus } from '@/types/api'
import { decodeGrid } from '@/utils/grid'
import { formatTime, STATUS_TAG, STATUS_TEXT } from '@/utils/format'
import { useAuthStore } from '@/stores/auth'
import PatternCanvas from '@/components/PatternCanvas.vue'
import FavoriteButton from '@/components/FavoriteButton.vue'
import UserAvatar from '@/components/UserAvatar.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const pattern = ref<PatternDetail | null>(null)
const grid = shallowRef<Uint8Array>(new Uint8Array(0))
const usage = ref<ColorUsage | null>(null)
const loading = ref(true)
const notFound = ref(false)
const showGrid = ref(true)
const showCodes = ref(true)

const isOwner = computed(() => !!pattern.value && auth.me?.id === pattern.value.author.id)
const purchaseTotal = computed(() => usage.value?.items.reduce((s, i) => s + i.purchase, 0) ?? 0)

async function load(id: number) {
  loading.value = true
  notFound.value = false
  pattern.value = null
  usage.value = null
  try {
    // 详情和用色统计并行请求
    const [p, u] = await Promise.all([
      getPattern(id, { quiet: ['PATTERN_NOT_FOUND'] }),
      getPatternColors(id, { quiet: ['PATTERN_NOT_FOUND'] }),
      auth.ensureMe(),
    ])
    grid.value = decodeGrid(p.grid)
    pattern.value = p
    usage.value = u
  } catch (e) {
    if (hasCode(e, 'PATTERN_NOT_FOUND')) notFound.value = true
  } finally {
    loading.value = false
  }
}

watch(
  () => route.params.id,
  (id) => {
    // 点作者去用户主页时 params.id 会先变成用户 id，不能拿去请求
    if (id && route.name === 'pattern-detail') load(Number(id))
  },
  { immediate: true },
)

function onFavorite(res: FavoriteResult) {
  if (!pattern.value) return
  pattern.value.favorited = res.favorited
  pattern.value.favorites = res.favorites
}

async function copyList() {
  if (!usage.value || !pattern.value) return
  const lines = [
    `${pattern.value.title}（${pattern.value.width} × ${pattern.value.height}，${pattern.value.brand}）`,
    ...usage.value.items.map((i) => `${i.code}\t用量 ${i.count}\t建议购买 ${i.purchase}`),
    `合计\t用量 ${usage.value.beadCount}\t建议购买 ${purchaseTotal.value}`,
  ]
  try {
    await navigator.clipboard.writeText(lines.join('\n'))
    ElMessage.success('采购清单已复制')
  } catch {
    ElMessage.error('复制失败，浏览器不允许访问剪贴板')
  }
}
</script>

<template>
  <div class="page">
    <el-skeleton v-if="loading" :rows="8" animated />

    <el-result v-else-if="notFound" icon="info" title="图纸暂不可见" sub-title="它可能已被作者撤回或删除">
      <template #extra>
        <el-button type="primary" @click="router.push('/patterns')">去图纸广场看看</el-button>
      </template>
    </el-result>

    <template v-else-if="pattern">
      <div class="page-head">
        <div class="head-left">
          <h1>{{ pattern.title }}</h1>
          <el-tag v-if="pattern.status !== 'PUBLISHED'" :type="STATUS_TAG[pattern.status as PatternStatus]">
            {{ STATUS_TEXT[pattern.status as PatternStatus] }}（仅自己可见）
          </el-tag>
        </div>
        <div class="head-actions">
          <!-- 只能收藏已发布的图纸：作者看自己的草稿 / 下架图纸时禁用，否则后端返回 409 -->
          <el-tooltip :disabled="pattern.status === 'PUBLISHED'" content="发布后才能收藏" placement="bottom">
            <span>
              <FavoriteButton
                :pattern-id="pattern.id"
                :favorited="pattern.favorited"
                :favorites="pattern.favorites"
                :disabled="pattern.status !== 'PUBLISHED'"
                label
                @change="onFavorite"
              />
            </span>
          </el-tooltip>
          <!-- 作者：发「发布图纸」帖（草稿会在发帖页先发布）；其他人：照着拼完了晒成品 -->
          <el-button
            v-if="isOwner && pattern.status !== 'OFF_SHELF'"
            :icon="Share"
            @click="router.push({ name: 'post-new', query: { type: 'PATTERN_SHARE', patternId: pattern.id } })"
          >
            发帖分享
          </el-button>
          <el-button
            v-if="pattern.status === 'PUBLISHED'"
            :icon="Camera"
            @click="router.push({ name: 'post-new', query: { type: 'SHOWCASE', patternId: pattern.id } })"
          >
            晒成品
          </el-button>
          <el-button v-if="isOwner" type="primary" :icon="Edit" @click="router.push({ name: 'editor', params: { id: pattern.id } })">
            编辑
          </el-button>
        </div>
      </div>

      <div class="layout">
        <div class="canvas-box panel">
          <PatternCanvas
            :width="pattern.width"
            :height="pattern.height"
            :grid="grid"
            :palette="pattern.palette"
            :show-grid="showGrid"
            :show-codes="showCodes"
          />
          <div class="canvas-opts">
            <el-checkbox v-model="showGrid" size="small">网格线</el-checkbox>
            <el-checkbox v-model="showCodes" size="small">色号</el-checkbox>
            <span class="muted hint">滚轮缩放，拖动平移</span>
          </div>
        </div>

        <aside class="side">
          <div class="panel info">
            <dl>
              <dt>作者</dt>
              <dd>
                <RouterLink :to="{ name: 'user', params: { id: pattern.author.id } }" class="author">
                  <UserAvatar :user="pattern.author" :size="20" />
                  <span>{{ pattern.author.nickName }}</span>
                </RouterLink>
              </dd>
              <dt>尺寸</dt>
              <dd>{{ pattern.width }} × {{ pattern.height }}</dd>
              <dt>品牌</dt>
              <dd>{{ pattern.brand }} · {{ pattern.beadSize === 'MINI' ? '迷你 2.6mm' : '标准 5mm' }}</dd>
              <dt>豆子</dt>
              <dd>{{ pattern.beadCount }} 颗 · {{ pattern.colorCount }} 色</dd>
              <dt>收藏</dt>
              <dd>{{ pattern.favorites }}</dd>
              <!-- 首次发布时间：撤回再发布不变；从没发布过的草稿为 null -->
              <dt>发布</dt>
              <dd v-if="pattern.publishTime">{{ formatTime(pattern.publishTime) }}</dd>
              <dd v-else class="muted">未发布（创建于 {{ formatTime(pattern.createTime) }}）</dd>
              <dt>更新</dt>
              <dd>{{ formatTime(pattern.updateTime) }}</dd>
            </dl>
          </div>

          <div class="panel usage">
            <div class="usage-head">
              <h3>用色统计与采购清单</h3>
              <el-button size="small" :icon="CopyDocument" :disabled="!usage?.items.length" @click="copyList">
                复制
              </el-button>
            </div>
            <el-table :data="usage?.items ?? []" size="small" max-height="420" empty-text="这张图纸还没有豆子">
              <el-table-column label="色号" min-width="90">
                <template #default="{ row }">
                  <span class="color-cell">
                    <span class="swatch" :style="{ background: row.hex }" />
                    {{ row.code }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column prop="count" label="用量" align="right" width="70" />
              <el-table-column prop="purchase" label="建议购买" align="right" width="90" />
            </el-table>
            <div v-if="usage?.items.length" class="usage-foot">
              <span>合计 {{ usage.items.length }} 色</span>
              <span>用量 {{ usage.beadCount }} · 建议购买 {{ purchaseTotal }}</span>
            </div>
            <p class="muted note">建议购买量按用量多备 5% 并向上取整。</p>
          </div>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped>
.head-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.head-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.head-actions .el-button + .el-button {
  margin-left: 0;
}

.head-left h1 {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 20px;
  align-items: start;
}

.canvas-box {
  overflow: hidden;
  display: flex;
  flex-direction: column;
  height: calc(100vh - var(--app-header-h) - 130px);
  min-height: 420px;
}

.canvas-box > :first-child {
  flex: 1;
  min-height: 0;
}

.canvas-opts {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 6px 14px;
  border-top: 1px solid var(--app-border);
}

.hint {
  margin-left: auto;
  font-size: 12px;
}

.side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.info {
  padding: 14px 18px;
}

dl {
  display: grid;
  grid-template-columns: 48px 1fr;
  gap: 8px 12px;
  margin: 0;
  font-size: 14px;
}

dt {
  color: var(--app-text-2);
}

dd {
  margin: 0;
}

.author {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.author:hover {
  color: var(--el-color-primary);
}

.usage {
  padding: 14px 18px;
}

.usage-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.usage-head h3 {
  margin: 0;
  font-size: 15px;
}

.color-cell {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-family: ui-monospace, Consolas, monospace;
}

.usage-foot {
  display: flex;
  justify-content: space-between;
  padding: 10px 0 0;
  font-size: 13px;
  font-weight: 600;
}

.note {
  margin: 8px 0 0;
  font-size: 12px;
}

@media (max-width: 900px) {
  .layout {
    grid-template-columns: 1fr;
  }
  .canvas-box {
    height: 60vh;
    min-height: 300px;
  }
}
</style>
