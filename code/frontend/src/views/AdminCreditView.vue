<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api } from '../api/index.js'
import { revision, session, usePaged, useResource } from '../composables/state.js'
import { creditEvents, creditLevels, isUserId, signedCredit } from '../domain/credit.js'
import { formatDate } from '../domain/tasks.js'
import AppIcon from '../components/AppIcon.vue'
import AsyncPanel from '../components/AsyncPanel.vue'
import CreditReviewModal from '../components/CreditReviewModal.vue'
import PublicationReviewQueue from '../components/PublicationReviewQueue.vue'
import PageControls from '../components/PageControls.vue'

const route = useRoute()
const tab = ref(route.query.section === 'publications' ? 'publications' : 'users')
const exactId = ref(typeof route.query.userId === 'string' ? route.query.userId : '')
const selectedId = ref(isUserId(exactId.value) ? exactId.value : '')
const keyword = ref('')
const filters = ref({ keyword: '' })
const lookupError = ref('')
const operation = ref(null)
const denied = () => Promise.reject(new Error('当前账号没有信用管理权限。'))
const list = usePaged((pagination, signal) => session.value?.role === 'ADMIN'
  ? api.adminCredits({ ...pagination, ...filters.value }, signal) : denied(), [filters])
const detail = useResource((signal) => session.value?.role !== 'ADMIN' ? denied() :
  selectedId.value ? api.adminCredit(selectedId.value, signal) : Promise.resolve(null), [selectedId, revision])
const credit = computed(() => !detail.loading.value && !detail.error.value &&
  detail.data.value?.userId === selectedId.value ? detail.data.value : null)
const records = usePaged((pagination, signal) => session.value?.role !== 'ADMIN' ? denied() :
  credit.value ? api.adminCreditRecords(selectedId.value, pagination, signal) :
    Promise.resolve({ items: [], total: 0, ...pagination }), [() => credit.value?.userId, selectedId])
watch(() => route.query.userId, (value) => { if (isUserId(value)) { exactId.value = value; selectedId.value = value; tab.value = 'users' } })
watch(() => route.query.section, (value) => { if (value === 'publications') tab.value = 'publications' })
function lookup() {
  lookupError.value = ''
  const value = exactId.value.trim()
  if (!isUserId(value)) { lookupError.value = '用户编号必须是有效的正整数编号。'; return }
  selectedId.value = value
  operation.value = null
  detail.reload()
}
function verify(userId) {
  selectedId.value = userId
  detail.reload()
  records.reload()
}
function refresh() { list.reload(); detail.reload(); records.reload() }
</script>
<template>
  <section>
    <div class="page-heading">
      <div><p class="eyebrow">CREDIT ADMINISTRATION</p><h1>信用分管理<span class="heading-dot">.</span></h1><p class="page-subtitle">核对信用历史、复核调整，以及受限用户的任务发布申请。</p></div>
      <div class="heading-actions"><RouterLink to="/admin" class="button secondary">管理工作台</RouterLink><button class="button secondary" @click="refresh"><AppIcon name="refresh" :size="16" />刷新信用查询</button></div>
    </div>
    <nav class="filter-tabs" aria-label="信用管理模块">
      <button :class="{ active: tab === 'users' }" :aria-pressed="tab === 'users'" @click="tab = 'users'">信用分查询</button>
      <button :class="{ active: tab === 'publications' }" :aria-pressed="tab === 'publications'" @click="tab = 'publications'">任务发布复核</button>
    </nav>
    <PublicationReviewQueue v-if="tab === 'publications'" />
    <template v-else>
      <section class="panel">
        <form class="admin-filters" @submit.prevent="filters = { keyword: keyword.trim() }">
          <label class="inline-field">用户关键字<input v-model="keyword" maxlength="100" placeholder="账号、显示名或手机号" /></label>
          <button class="button secondary small">查询用户列表</button>
          <button type="button" class="button text-button small" @click="keyword = ''; filters = { keyword: '' }">清空筛选</button>
        </form>
        <form class="admin-filters" @submit.prevent="lookup">
          <label class="inline-field">信用用户编号<input v-model="exactId" inputmode="numeric" maxlength="19" placeholder="精确查看用户信用" /></label>
          <button class="button secondary small">按编号查看</button>
          <p v-if="lookupError" class="form-error" role="alert">{{ lookupError }}</p>
        </form>
        <AsyncPanel :loading="list.loading.value" :error="list.error.value" :empty="!list.items.value.length" empty-text="暂无符合条件的用户" @retry="list.reload">
          <div class="table-wrap credit-table"><table>
            <thead><tr><th>用户</th><th>信用分 / 档位</th><th>当前权限</th><th>注册时间</th><th>操作</th></tr></thead>
            <tbody><tr v-for="item in list.items.value" :key="item.userId">
              <td><strong>{{ item.displayName }}</strong><small>#{{ item.userId }} · {{ item.username }}</small></td>
              <td><strong class="credit-score">{{ item.creditScore }}</strong><span class="credit-badge" :class="item.creditLevel">{{ creditLevels[item.creditLevel] }}</span></td>
              <td>{{ item.canAcceptNormalTasks ? '可接普通任务' : '不能接普通任务' }}<small>{{ item.requiresPublishReview ? '新发布任务需复核' : '新任务按常规流程' }}</small></td>
              <td>{{ formatDate(item.createdAt) }}</td>
              <td><button class="button small secondary" @click="selectedId = item.userId; operation = null">查看信用记录</button></td>
            </tr></tbody>
          </table></div>
        </AsyncPanel>
        <PageControls v-if="!list.loading.value && !list.error.value" v-model:page="list.page.value" v-model:size="list.size.value" :total="list.total.value" />
      </section>
      <section v-if="selectedId" class="panel credit-detail" aria-label="用户信用详情">
        <div class="panel-heading"><h2>用户 #{{ selectedId }} 的信用记录</h2><button class="button text-button small" @click="selectedId = ''">收起详情</button></div>
        <AsyncPanel :loading="detail.loading.value" :error="detail.error.value" @retry="detail.reload">
          <template v-if="credit">
            <div class="credit-summary">
              <div><span class="credit-score large">{{ credit.creditScore }}</span><span class="credit-badge" :class="credit.creditLevel">{{ creditLevels[credit.creditLevel] }}</span><p>连续履约 {{ credit.consecutiveCompletedCount }} 单</p></div>
              <div><strong>{{ credit.restrictionActive ? '低分限制生效中' : '当前未受低分限制' }}</strong><p>{{ credit.restrictionNotice || '当前可按常规流程发布和接取任务。' }}</p><p>{{ credit.recoveryCondition }}</p></div>
              <button class="button secondary" @click="operation = credit">管理员复核调整</button>
            </div>
            <p class="notice">信用记录包含请求与实际变动。调整只追加记录，不覆盖历史；提交结果未知时请先核对记录，不要直接重复调分。</p>
            <AsyncPanel :loading="records.loading.value" :error="records.error.value" :empty="!records.items.value.length" empty-text="暂无信用变更记录" @retry="records.reload">
              <div class="table-wrap credit-table"><table>
                <thead><tr><th>信用事件 / 记录编号</th><th>原因</th><th>请求 / 实际变动</th><th>变更前 → 后</th><th>发生时间</th></tr></thead>
                <tbody><tr v-for="item in records.items.value" :key="item.recordId">
                  <td>{{ item.eventLabel || creditEvents[item.eventType] || item.eventType }}<small>记录 #{{ item.recordId }}</small></td>
                  <td class="record-description preserve-lines">{{ item.reason }}</td>
                  <td>{{ signedCredit(item.requestedDelta) }} / <strong>{{ signedCredit(item.actualDelta) }}</strong></td>
                  <td>{{ item.scoreBefore ?? '初始化' }} → {{ item.scoreAfter }}</td><td>{{ formatDate(item.createdAt) }}</td>
                </tr></tbody>
              </table></div>
            </AsyncPanel>
            <PageControls v-if="!records.loading.value && !records.error.value" v-model:page="records.page.value" v-model:size="records.size.value" :total="records.total.value" />
          </template>
        </AsyncPanel>
      </section>
    </template>
    <CreditReviewModal v-if="operation" :record="operation" @close="operation = null" @verify="verify" />
  </section>
</template>
