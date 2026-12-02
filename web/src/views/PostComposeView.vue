<script setup lang="ts">
/**
 * 发帖。图片分两步：选中后逐张 POST /uploads/images 拿到 url，发帖时把 url 放进 images。
 * 字段规则随类型变化（见 utils/postType.ts），前端先校验，后端仍会兜底。
 * 「发布图纸」选了自己的草稿时，发帖前先调 POST /patterns/{id}/publish（后端不会顺带发布）。
 *
 * 地址栏参数：?type=SHOWCASE&patternId=12，从图纸详情页「发帖分享」「晒成品」进来时预填。
 */
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, Plus, RefreshRight } from '@element-plus/icons-vue'
import { ACCEPTED_IMAGE_TYPES, createPost, MAX_IMAGE_BYTES, uploadImage } from '@/api/post'
import { getPattern, publishPattern } from '@/api/pattern'
import { hasCode, isApiError } from '@/api/http'
import type { PostType } from '@/types/api'
import { isPostType, MAX_POST_IMAGES, POST_TYPE_KEYS, POST_TYPES, type PickedPattern } from '@/utils/postType'
import { STATUS_TAG, STATUS_TEXT } from '@/utils/format'
import { useAuthStore } from '@/stores/auth'
import PatternPicker from '@/components/PatternPicker.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const type = ref<PostType>(isPostType(route.query.type) ? route.query.type : 'SHOWCASE')
const title = ref('')
const content = ref('')
const pattern = ref<PickedPattern | null>(null)
const shopId = ref<number | undefined>(undefined)
const pickerVisible = ref(false)
const submitting = ref(false)
let submitted = false

const meta = computed(() => POST_TYPES[type.value])

// ---------- 图片 ----------

interface UploadItem {
  key: number
  file: File
  /** 本地预览（object URL），上传完成前也能看到图 */
  preview: string
  status: 'waiting' | 'uploading' | 'done' | 'error'
  url?: string
  error?: string
}

const images = ref<UploadItem[]>([])
let nextKey = 1
/** 逐张上传：后一张等前一张完成，避免同时占满带宽、也让顺序和选择顺序一致 */
let queue: Promise<void> = Promise.resolve()
const fileInput = ref<HTMLInputElement>()
const ACCEPTED = ACCEPTED_IMAGE_TYPES.split(',')

const uploading = computed(() => images.value.some((i) => i.status === 'waiting' || i.status === 'uploading'))
const failed = computed(() => images.value.filter((i) => i.status === 'error').length)
const uploadedUrls = computed(() => images.value.filter((i) => i.status === 'done').map((i) => i.url!))

function addFiles(list: FileList | File[] | null | undefined) {
  if (!list) return
  const skipped: string[] = []
  for (const file of Array.from(list)) {
    if (images.value.length >= MAX_POST_IMAGES) {
      ElMessage.warning(`最多 ${MAX_POST_IMAGES} 张图片`)
      break
    }
    if (!ACCEPTED.includes(file.type)) {
      skipped.push(`${file.name}（只支持 JPG、PNG、WebP）`)
      continue
    }
    if (file.size > MAX_IMAGE_BYTES) {
      skipped.push(`${file.name}（超过 5MB）`)
      continue
    }
    const item = reactive<UploadItem>({ key: nextKey++, file, preview: URL.createObjectURL(file), status: 'waiting' })
    images.value.push(item)
    enqueue(item)
  }
  if (skipped.length) ElMessage.warning(`已跳过：${skipped.join('、')}`)
  if (fileInput.value) fileInput.value.value = ''
}

function enqueue(item: UploadItem) {
  item.status = 'waiting'
  item.error = undefined
  queue = queue.then(() => uploadOne(item))
}

async function uploadOne(item: UploadItem) {
  // 排队期间被移除了就跳过
  if (!images.value.some((i) => i.key === item.key)) return
  item.status = 'uploading'
  try {
    const res = await uploadImage(item.file, { quiet: true })
    item.url = res.url
    item.status = 'done'
  } catch (e) {
    item.status = 'error'
    // 413 没有 code，http.ts 按状态码给了中文提示；UPLOAD_FILE_INVALID 用后端的 detail
    item.error = isApiError(e) ? e.userMessage : '上传失败'
    ElMessage.error(`${item.file.name}：${item.error}`)
  }
}

function removeImage(item: UploadItem) {
  URL.revokeObjectURL(item.preview)
  images.value = images.value.filter((i) => i.key !== item.key)
}

function onDrop(e: DragEvent) {
  addFiles(e.dataTransfer?.files)
}

onBeforeUnmount(() => images.value.forEach((i) => URL.revokeObjectURL(i.preview)))

// ---------- 图纸 / 店铺 ----------

// 换类型时去掉新类型不允许的字段
watch(type, (t) => {
  const m = POST_TYPES[t]
  if (pattern.value && (m.pattern === 'forbidden' || (m.patternMustBeOwn && !pattern.value.mine))) {
    if (m.pattern !== 'forbidden') ElMessage.info('「发布图纸」只能选自己的图纸，已清除选择')
    pattern.value = null
  }
  if (pattern.value && !m.patternMustBeOwn && pattern.value.status !== 'PUBLISHED') pattern.value = null
  if (m.shop === 'forbidden') shopId.value = undefined
})

/** 从图纸详情页进来时预填图纸 */
async function prefillPattern() {
  const id = Number(route.query.patternId)
  if (!Number.isInteger(id) || id <= 0) return
  try {
    const [p, me] = await Promise.all([getPattern(id, { quiet: true }), auth.ensureMe()])
    const picked: PickedPattern = { ...p, mine: p.author.id === me?.id }
    if (POST_TYPES[type.value].patternMustBeOwn && !picked.mine) type.value = 'SHOWCASE'
    if (POST_TYPES[type.value].pattern !== 'forbidden') pattern.value = picked
  } catch {
    // 图纸看不到了就不预填
  }
}
prefillPattern()

// ---------- 发帖 ----------

function validate(): boolean {
  const t = title.value.trim()
  if (!t) return warn('请填写标题')
  if (t.length > 64) return warn('标题最多 64 个字')
  if (uploading.value) return warn('图片还在上传，请稍等')
  if (failed.value) return warn('有图片上传失败，请重试或移除')
  const m = meta.value
  if (m.pattern === 'required' && !pattern.value) return warn(`「${m.label}」需要选择一张图纸`)
  if (m.shop === 'required' && !shopId.value) return warn(`「${m.label}」需要填写店铺`)
  if (uploadedUrls.value.length < m.minImages) return warn(`「${m.label}」至少需要 ${m.minImages} 张图片`)
  return true
}

function warn(msg: string): false {
  ElMessage.warning(msg)
  return false
}

/** 「发布图纸」引用自己的草稿：先确认并发布图纸 */
async function ensurePatternPublished(): Promise<boolean> {
  const p = pattern.value
  if (!p || p.status === 'PUBLISHED') return true
  const ok = await ElMessageBox.confirm(
    `「${p.title}」还是草稿。发帖前需要先发布它，发布后所有人都能看到这张图纸。`,
    '发布图纸',
    { confirmButtonText: '发布并发帖', cancelButtonText: '取消', type: 'info' },
  ).catch(() => false)
  if (!ok) return false
  try {
    const res = await publishPattern(p.id, { quiet: ['PATTERN_EMPTY'] })
    p.status = res.status
    return true
  } catch (e) {
    if (hasCode(e, 'PATTERN_EMPTY')) ElMessage.warning('这张图纸还是空的，不能发布。先去编辑器画几颗豆子吧')
    return false
  }
}

async function submit() {
  if (submitting.value || !validate()) return
  submitting.value = true
  try {
    if (!(await ensurePatternPublished())) return
    const m = meta.value
    const post = await createPost({
      type: type.value,
      title: title.value.trim(),
      content: content.value,
      images: uploadedUrls.value,
      patternId: m.pattern === 'forbidden' ? null : (pattern.value?.id ?? null),
      shopId: m.shop === 'forbidden' ? null : (shopId.value ?? null),
    })
    submitted = true
    ElMessage.success('发布成功')
    router.replace(`/posts/${post.id}`)
  } catch {
    // 拦截器已提示 detail（POST_FIELDS_INVALID / POST_PATTERN_INVALID / POST_SHOP_INVALID 等）
  } finally {
    submitting.value = false
  }
}

const hasInput = computed(() => !!(title.value.trim() || content.value.trim() || images.value.length || pattern.value))

onBeforeRouteLeave(() => {
  if (submitted || !hasInput.value) return true
  return ElMessageBox.confirm('帖子还没发出去，离开后内容会丢失。', '离开发帖', {
    confirmButtonText: '离开',
    cancelButtonText: '留下',
    type: 'warning',
  })
    .then(() => true)
    .catch(() => false)
})
</script>

<template>
  <div class="page narrow">
    <div class="page-head">
      <h1>发帖</h1>
    </div>

    <div class="panel form">
      <section>
        <div class="label">类型</div>
        <el-radio-group v-model="type">
          <el-radio-button v-for="t in POST_TYPE_KEYS" :key="t" :value="t">{{ POST_TYPES[t].label }}</el-radio-button>
        </el-radio-group>
        <p class="muted hint">{{ meta.hint }}</p>
      </section>

      <section>
        <div class="label">标题 <span class="req">*</span></div>
        <el-input v-model="title" maxlength="64" show-word-limit placeholder="一句话说说你的作品" />
      </section>

      <section>
        <div class="label">正文</div>
        <el-input
          v-model="content"
          type="textarea"
          :autosize="{ minRows: 4, maxRows: 12 }"
          maxlength="2048"
          show-word-limit
          placeholder="用了多少颗豆、熨了几遍、踩了什么坑…"
        />
      </section>

      <section>
        <div class="label">
          图片
          <span v-if="meta.minImages > 0" class="req">*</span>
          <span class="muted small">{{ images.length }} / {{ MAX_POST_IMAGES }}，JPG / PNG / WebP，单张不超过 5MB，可以拖进来</span>
        </div>
        <div class="images" @dragover.prevent @drop.prevent="onDrop">
          <div v-for="img in images" :key="img.key" class="tile" :class="img.status">
            <img :src="img.preview" alt="" />
            <div v-if="img.status === 'waiting' || img.status === 'uploading'" class="overlay">
              {{ img.status === 'waiting' ? '排队中' : '上传中…' }}
            </div>
            <div v-else-if="img.status === 'error'" class="overlay error" :title="img.error">
              <span>上传失败</span>
              <el-button size="small" :icon="RefreshRight" circle title="重试" @click="enqueue(img)" />
            </div>
            <button class="remove" title="移除" @click="removeImage(img)">
              <el-icon><Close /></el-icon>
            </button>
          </div>
          <label v-if="images.length < MAX_POST_IMAGES" class="tile add">
            <el-icon :size="22"><Plus /></el-icon>
            <span>添加图片</span>
            <input
              ref="fileInput"
              type="file"
              :accept="ACCEPTED_IMAGE_TYPES"
              multiple
              hidden
              @change="addFiles(($event.target as HTMLInputElement).files)"
            />
          </label>
        </div>
      </section>

      <section v-if="meta.pattern !== 'forbidden'">
        <div class="label">
          关联图纸
          <span v-if="meta.pattern === 'required'" class="req">*</span>
          <span v-else class="muted small">可选</span>
        </div>
        <div v-if="pattern" class="picked">
          <div class="picked-info">
            <span class="picked-title">{{ pattern.title }}</span>
            <span class="muted small">{{ pattern.width }} × {{ pattern.height }} · {{ pattern.beadCount }} 颗</span>
            <el-tag v-if="pattern.status !== 'PUBLISHED'" :type="STATUS_TAG[pattern.status]" size="small">
              {{ STATUS_TEXT[pattern.status] }}，发帖前会先发布
            </el-tag>
          </div>
          <el-button size="small" @click="pickerVisible = true">更换</el-button>
          <el-button v-if="meta.pattern === 'optional'" size="small" text @click="pattern = null">移除</el-button>
        </div>
        <el-button v-else @click="pickerVisible = true">选择图纸</el-button>
      </section>

      <section v-if="meta.shop !== 'forbidden'">
        <div class="label">店铺 <span v-if="meta.shop === 'required'" class="req">*</span></div>
        <el-input-number v-model="shopId" :min="1" :step="1" step-strictly controls-position="right" placeholder="店铺 id" />
        <p class="muted hint">后端还没有店铺列表接口（第 6 天做商户模块），先直接填店铺 id，种子数据里是 1~5。</p>
      </section>

      <div class="actions">
        <el-button @click="router.back()">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="uploading" @click="submit">
          {{ uploading ? '图片上传中…' : '发布' }}
        </el-button>
      </div>
    </div>

    <PatternPicker
      v-model="pickerVisible"
      :own-only="meta.patternMustBeOwn"
      :selected-id="pattern?.id"
      @select="(p) => (pattern = p)"
    />
  </div>
</template>

<style scoped>
.narrow {
  max-width: 760px;
}

.form {
  padding: 22px 24px;
  display: flex;
  flex-direction: column;
  gap: 22px;
}

section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

section > .el-input,
section > .el-textarea {
  width: 100%;
}

.label {
  font-weight: 600;
  font-size: 14px;
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}

.req {
  color: var(--el-color-danger);
}

.small {
  font-size: 12px;
  font-weight: 400;
}

.hint {
  margin: 0;
  font-size: 13px;
}

.images {
  display: grid;
  grid-template-columns: repeat(auto-fill, 104px);
  gap: 8px;
  width: 100%;
}

.tile {
  position: relative;
  width: 104px;
  height: 104px;
  border-radius: 8px;
  overflow: hidden;
  background: #efece6;
}

.tile img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.overlay {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  background: rgba(0, 0, 0, 0.45);
  color: #fff;
  font-size: 12px;
}

.overlay.error {
  background: rgba(180, 40, 30, 0.6);
}

.remove {
  position: absolute;
  top: 4px;
  right: 4px;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: none;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  padding: 0;
}

.tile.add {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border: 1.5px dashed #cfc9be;
  background: #faf9f6;
  color: var(--app-text-2);
  font-size: 12px;
  cursor: pointer;
}

.tile.add:hover {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
}

.picked {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: 10px;
  background: #fbfaf7;
  max-width: 100%;
}

.picked-info {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  min-width: 0;
}

.picked-title {
  font-weight: 600;
}

.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 6px;
  border-top: 1px solid var(--app-border);
}

@media (max-width: 640px) {
  .form {
    padding: 16px;
  }
  .images {
    grid-template-columns: repeat(3, 1fr);
  }
  .tile {
    width: 100%;
    height: auto;
    aspect-ratio: 1;
  }
}
</style>
