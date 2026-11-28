<script setup lang="ts">
/** 「我的图纸」一行的操作按钮，表格（电脑）和卡片（手机）共用 */
import { useRouter } from 'vue-router'
import type { PatternSummary } from '@/types/api'

defineProps<{ row: PatternSummary; busy: boolean }>()
const emit = defineEmits<{ publish: []; unpublish: []; delete: [] }>()
const router = useRouter()
</script>

<template>
  <div class="actions">
    <el-button link type="primary" @click="router.push({ name: 'editor', params: { id: row.id } })">编辑</el-button>
    <el-button link @click="router.push(`/patterns/${row.id}`)">查看</el-button>
    <el-button v-if="row.status === 'DRAFT'" link type="success" :loading="busy" @click="emit('publish')">
      发布
    </el-button>
    <el-button v-else-if="row.status === 'PUBLISHED'" link type="warning" :loading="busy" @click="emit('unpublish')">
      撤回
    </el-button>
    <el-tooltip v-else content="平台下架的图纸不能自己重新发布" placement="top">
      <el-button link disabled>发布</el-button>
    </el-tooltip>
    <el-button link type="danger" :disabled="busy" @click="emit('delete')">删除</el-button>
  </div>
</template>

<style scoped>
.actions {
  display: flex;
  flex-wrap: nowrap;
}

.actions .el-button + .el-button {
  margin-left: 10px;
}
</style>
