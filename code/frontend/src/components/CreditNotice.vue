<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useCurrentCredit } from '../composables/credit.js'
import { creditLevels, creditNotice } from '../domain/credit.js'

const route = useRoute()
const current = useCurrentCredit()
const notice = computed(() => creditNotice(current.data.value))
const publishReview = computed(() => route.name === 'task-publish' && current.data.value?.requiresPublishReview === true)
</script>
<template>
  <aside v-if="current.loading.value" class="credit-notice neutral" role="status">正在确认信用状态…</aside>
  <aside v-else-if="current.error.value" class="credit-notice neutral" aria-label="信用状态暂不可用">
    <div><strong>暂时无法读取信用状态</strong><p>未获取到有效信用信息，请稍后刷新。业务操作仍由服务端校验。</p></div>
    <button type="button" class="button small secondary" @click="current.reload">刷新信用状态</button>
  </aside>
  <aside v-else-if="notice || publishReview" class="credit-notice" :class="notice?.tone || 'warning'" aria-label="信用提醒">
    <div>
      <strong>{{ notice?.title || '发布任务需要复核' }}</strong>
      <span class="credit-inline-score">{{ current.data.value.creditScore }} 分 · {{ creditLevels[current.data.value.creditLevel] }}</span>
      <p>{{ notice?.message || '新任务需经管理员复核，通过后才会出现在公开任务列表中。' }}</p>
      <p v-if="notice?.recovery" class="small">{{ notice.recovery }}</p>
      <p v-if="current.data.value.creditScore < 75" class="small">如需复核信用处分，请联系管理员核对变更记录。</p>
    </div>
    <button type="button" class="button small secondary" @click="current.reload">刷新信用状态</button>
  </aside>
</template>
