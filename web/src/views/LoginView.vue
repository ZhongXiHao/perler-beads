<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { sendCode } from '@/api/user'
import { hasCode } from '@/api/http'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const formRef = ref<FormInstance>()
const form = reactive({ phone: '', code: '' })
const PHONE_RE = /^1[3-9]\d{9}$/

const rules: FormRules = {
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: PHONE_RE, message: '手机号格式不正确', trigger: 'blur' },
  ],
  code: [
    { required: true, message: '请输入验证码', trigger: 'blur' },
    { pattern: /^\d{6}$/, message: '验证码是 6 位数字', trigger: 'blur' },
  ],
}

const sending = ref(false)
const countdown = ref(0)
const logging = ref(false)
const codeError = ref('')
let timer = 0

const canSend = computed(() => PHONE_RE.test(form.phone) && countdown.value === 0 && !sending.value)

async function onSendCode() {
  sending.value = true
  try {
    await sendCode({ phone: form.phone })
    ElMessage.success('验证码已发送')
    countdown.value = 60
    timer = window.setInterval(() => {
      countdown.value--
      if (countdown.value <= 0) window.clearInterval(timer)
    }, 1000)
  } catch {
    // 拦截器已提示
  } finally {
    sending.value = false
  }
}

async function onLogin() {
  codeError.value = ''
  if (!(await formRef.value?.validate().catch(() => false))) return
  logging.value = true
  try {
    await auth.login(form.phone, form.code)
    ElMessage.success(`欢迎回来，${auth.me?.nickName ?? ''}`)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/mine'
    router.replace(redirect)
  } catch (e) {
    if (hasCode(e, 'USER_CODE_INVALID')) codeError.value = e.detail
  } finally {
    logging.value = false
  }
}

function useSeed(phone: string) {
  form.phone = phone
}

onBeforeUnmount(() => window.clearInterval(timer))
</script>

<template>
  <div class="login-page">
    <div class="card panel">
      <h1>登录拼豆社区</h1>
      <p class="muted sub">手机号验证码登录，首次登录自动注册</p>

      <el-alert type="info" :closable="false" show-icon class="dev-tip">
        <template #title>开发阶段不发短信，验证码在后端日志里</template>
        <div>
          搜索 <code>[开发] 登录验证码</code>，或执行
          <code>docker exec perler-beads-redis redis-cli get login:code:手机号</code>
        </div>
      </el-alert>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" size="large" @submit.prevent="onLogin">
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" maxlength="11" placeholder="11 位手机号" autocomplete="tel" />
        </el-form-item>
        <el-form-item label="验证码" prop="code" :error="codeError">
          <div class="code-row">
            <el-input v-model="form.code" maxlength="6" placeholder="6 位数字" autocomplete="one-time-code" />
            <el-button :disabled="!canSend" :loading="sending" @click="onSendCode">
              {{ countdown > 0 ? `${countdown} 秒后重发` : '获取验证码' }}
            </el-button>
          </div>
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="logging" class="submit">登录</el-button>
      </el-form>

      <div class="seeds muted">
        测试账号：
        <el-link type="primary" @click="useSeed('13800000001')">13800000001（拼豆小白）</el-link>
        <el-link type="primary" @click="useSeed('13800000002')">13800000002（像素画师）</el-link>
      </div>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  justify-content: center;
  padding: 56px 16px;
}

.card {
  width: 100%;
  max-width: 440px;
  padding: 32px;
}

h1 {
  margin: 0;
  font-size: 22px;
}

.sub {
  margin: 6px 0 20px;
}

.dev-tip {
  margin-bottom: 20px;
}

.dev-tip code {
  font-size: 12px;
  background: rgba(0, 0, 0, 0.05);
  padding: 1px 4px;
  border-radius: 3px;
  word-break: break-all;
}

.code-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.code-row .el-button {
  width: 120px;
  flex: none;
}

.submit {
  width: 100%;
  margin-top: 8px;
}

.seeds {
  margin-top: 20px;
  font-size: 13px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  align-items: center;
}

@media (max-width: 640px) {
  .card {
    padding: 24px 18px;
  }
}
</style>
