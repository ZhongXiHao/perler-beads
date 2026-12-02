<script setup lang="ts">
/** 用户头像：没有 icon 时用昵称第一个字，底色按用户 id 固定 */
import { computed } from 'vue'
import type { UserBrief } from '@/types/api'

const props = withDefaults(defineProps<{ user: UserBrief; size?: number }>(), { size: 32 })

const COLORS = ['#d94f3a', '#e59a2f', '#2a9d8f', '#3a5fcd', '#8e5bb5', '#c2557a', '#5a8f3c']
const bg = computed(() => COLORS[props.user.id % COLORS.length])
const initial = computed(() => props.user.nickName.trim().slice(0, 1) || '?')
</script>

<template>
  <el-avatar
    :size="size"
    :src="user.icon || undefined"
    :style="user.icon ? undefined : { background: bg, fontSize: `${Math.round(size * 0.45)}px` }"
  >
    {{ initial }}
  </el-avatar>
</template>
