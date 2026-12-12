<script setup lang="ts">
/**
 * 关注列表、粉丝列表、共同关注的一项。
 * 取关后这一行留在列表里，点错了能马上关注回来；刷新后才消失。
 */
import type { FollowResult, UserCard } from '@/types/api'
import UserAvatar from './UserAvatar.vue'
import FollowButton from './FollowButton.vue'

const props = defineProps<{ user: UserCard }>()
const emit = defineEmits<{ change: [] }>()

function onFollow(res: FollowResult) {
  // user 是列表持有的响应式对象，直接更新这一项（和 PostCard 的点赞一样）
  Object.assign(props.user, { followed: res.followed })
  emit('change')
}
</script>

<template>
  <li class="row">
    <RouterLink :to="{ name: 'user', params: { id: user.id } }" class="user">
      <UserAvatar :user="user" :size="40" />
      <span class="name">{{ user.nickName }}</span>
    </RouterLink>
    <FollowButton :user-id="user.id" :followed="user.followed" :nick-name="user.nickName" @change="onFollow" />
  </li>
</template>

<style scoped>
.row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 18px;
}

.row + .row {
  border-top: 1px solid var(--app-border);
}

.user {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
}

.name {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user:hover .name {
  color: var(--el-color-primary);
}
</style>
