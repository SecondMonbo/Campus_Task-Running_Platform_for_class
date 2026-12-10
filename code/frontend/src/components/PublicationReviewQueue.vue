<script setup>
import { ref } from 'vue'
import { api } from '../api/index.js'
import { changed, notify, session, usePaged } from '../composables/state.js'
import { publicationReviewStatuses } from '../domain/credit.js'
import { formatDate, formatNumber } from '../domain/tasks.js'
import AppModal from './AppModal.vue'
import AsyncPanel from './AsyncPanel.vue'
import PageControls from './PageControls.vue'

const status = ref('PENDING_REVIEW')
const list = usePaged((pagination, signal) => session.value?.role === 'ADMIN'
  ? api.publicationReviews({ ...pagination, status: status.value }, signal)
  : Promise.reject(new Error('当前账号没有发布复核权限。')), [status])
const selected = ref(null)
const decision = ref('')
const note = ref('')
const busy = ref(false)
const error = ref('')
function open(task) { selected.value = task; decision.value = ''; note.value = ''; error.value = '' }
async function submit() {
  if (busy.value) return
  error.value = ''
  if (!['APPROVE', 'REJECT'].includes(decision.value)) { error.value = '请选择复核结论。'; return }
  if (!note.value.trim() || note.value.trim().length > 500) { error.value = '请填写不超过 500 字的复核说明。'; return }
  busy.value = true
  try {
    await api.decidePublicationReview(selected.value.taskId, { decision: decision.value, note: note.value.trim() })
    notify(decision.value === 'APPROVE' ? '发布复核已批准，任务可以公开。' : '发布复核已驳回，任务已取消并解冻报酬。')
    changed()
    selected.value = null
  } catch (failure) {
    error.value = failure.message
    if (failure.status === 409 || failure.code === 'INVALID_RESPONSE') {
      notify('复核状态可能已变化，请刷新队列核对。', 'error')
      list.reload()
      selected.value = null
    }
  } finally { busy.value = false }
}
</script>
<template>
  <section class="panel" aria-label="任务发布复核队列">
    <div class="admin-filters">
      <label class="inline-field">发布复核状态<select v-model="status" aria-label="发布复核状态"><option v-for="(label, value) in publicationReviewStatuses" :key="value" :value="value">{{ label }}</option></select></label>
      <button class="button secondary small" @click="list.reload">刷新复核队列</button>
    </div>
    <AsyncPanel :loading="list.loading.value" :error="list.error.value" :empty="!list.items.value.length" empty-text="暂无符合条件的发布复核任务" @retry="list.reload">
      <div class="table-wrap credit-table"><table>
        <thead><tr><th>任务</th><th>发布者</th><th>报酬</th><th>复核状态</th><th>提交时间</th><th>操作</th></tr></thead>
        <tbody><tr v-for="item in list.items.value" :key="item.taskId">
          <td><RouterLink class="text-link" :to="{ name: 'task-detail', params: { taskId: item.taskId } }">{{ item.title }}</RouterLink><small>#{{ item.taskId }}</small></td>
          <td><RouterLink class="text-link" :to="{ name: 'admin-credit', query: { userId: item.publisherId } }">用户 #{{ item.publisherId }}</RouterLink></td>
          <td>{{ formatNumber(item.reward) }}</td><td>{{ publicationReviewStatuses[item.publicationReviewStatus] }}</td><td>{{ formatDate(item.createdAt) }}</td>
          <td><button v-if="item.publicationReviewStatus === 'PENDING_REVIEW'" class="button secondary small" @click="open(item)">处理发布复核</button><span v-else>已处理</span></td>
        </tr></tbody>
      </table></div>
    </AsyncPanel>
    <PageControls v-if="!list.loading.value && !list.error.value" v-model:page="list.page.value" v-model:size="list.size.value" :total="list.total.value" />
    <AppModal v-if="selected" title="处理任务发布复核" :busy="busy" @close="selected = null">
      <form class="modal-body" @submit.prevent="submit">
        <p class="notice">{{ selected.title }} · 冻结报酬 {{ formatNumber(selected.reward) }} 虚拟币</p>
        <label class="field">发布复核结论<select v-model="decision" required :disabled="busy" aria-label="发布复核结论"><option disabled value="">请选择结论</option><option value="APPROVE">批准发布</option><option value="REJECT">驳回并退还冻结报酬</option></select></label>
        <label class="field">发布复核说明<textarea v-model="note" required maxlength="500" rows="4" :disabled="busy" /></label>
        <p v-if="decision === 'REJECT'" class="notice">驳回后任务转为已取消，冻结报酬全额解冻；该操作由服务端重新校验当前状态。</p>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
        <footer class="modal-footer"><button type="button" class="button secondary" :disabled="busy" @click="selected = null">返回</button><button class="button primary" :disabled="busy">{{ busy ? '正在提交…' : '确认发布复核' }}</button></footer>
      </form>
    </AppModal>
  </section>
</template>
