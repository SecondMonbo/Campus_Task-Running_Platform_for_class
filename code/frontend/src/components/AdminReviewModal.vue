<script setup>
import { ref } from 'vue'
import { api } from '../api/index.js'
import { changed, notify } from '../composables/state.js'
import { validateReviewReject } from '../domain/admin.js'
import { formatNumber } from '../domain/tasks.js'
import AppModal from './AppModal.vue'

const props = defineProps({ record: Object })
const emit = defineEmits(['close'])
const busy = ref(false)
const error = ref('')
const decision = ref('approve')
const reason = ref('')

async function submit() {
  if (busy.value) return
  error.value = ''
  if (decision.value === 'reject') {
    const body = { reason: reason.value.trim() }
    error.value = validateReviewReject(body)
    if (error.value) return
    busy.value = true
    try {
      await api.rejectTaskReview(props.record.taskId, body)
      notify('任务已驳回，冻结报酬已退回发布者。')
      changed()
      emit('close')
    } catch (failure) {
      error.value = failure.message
    } finally {
      busy.value = false
    }
    return
  }
  busy.value = true
  try {
    await api.approveTaskReview(props.record.taskId)
    notify('任务已通过复核并公开展示。')
    changed()
    emit('close')
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <AppModal title="发布复核" :busy="busy" @close="$emit('close')">
    <form class="modal-body" @submit.prevent="submit">
      <dl class="info-grid compact-info">
        <div>
          <dt>任务</dt>
          <dd>{{ record.title }}</dd>
        </div>
        <div>
          <dt>发布者</dt>
          <dd>#{{ record.publisherId }}</dd>
        </div>
        <div>
          <dt>报酬</dt>
          <dd>{{ formatNumber(record.reward) }} 虚拟币</dd>
        </div>
      </dl>
      <label class="field">
        复核结论
        <select v-model="decision">
          <option value="approve">批准通过，任务公开</option>
          <option value="reject">驳回，任务取消并解冻报酬</option>
        </select>
      </label>
      <label v-if="decision === 'reject'" class="field">
        驳回原因
        <textarea
          v-model="reason"
          required
          maxlength="200"
          rows="3"
          placeholder="说明驳回依据，将通知发布者"
        />
      </label>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <footer class="modal-footer">
        <button type="button" class="button secondary" :disabled="busy" @click="$emit('close')">
          返回
        </button>
        <button class="button primary" :disabled="busy">确认提交</button>
      </footer>
    </form>
  </AppModal>
</template>
