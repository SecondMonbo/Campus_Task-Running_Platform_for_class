<script setup>
import { computed, ref } from 'vue'
import { api } from '../api/index.js'
import { changed, notify, session, useResource } from '../composables/state.js'
import { adjustmentPreview, canReviewComplaint, creditLevels, isUserId, parseAdjustment, signedCredit, validateCreditDecision } from '../domain/credit.js'
import AppModal from './AppModal.vue'
import AsyncPanel from './AsyncPanel.vue'

const props = defineProps({ mode: { type: String, default: 'adjustment' }, record: { type: Object, required: true } })
const emit = defineEmits(['close', 'verify'])
const userId = props.mode === 'complaint' ? props.record.targetUserId : props.record.userId
const busy = ref(false)
const error = ref('')
const uncertain = ref(false)
const form = ref({ delta: '', reason: '' })
const reasonPrefix = props.mode === 'complaint' ? `投诉复核 #${props.record.complaintId}：` : ''
const user = useResource((signal) => session.value?.role === 'ADMIN' && isUserId(userId)
  ? api.adminCredit(userId, signal) : Promise.reject(new Error('无法访问该用户的信用信息。')))
const allowed = computed(() => !user.loading.value && !user.error.value && user.data.value &&
  session.value?.role === 'ADMIN' && (props.mode !== 'complaint' || canReviewComplaint(props.record)))
const preview = computed(() => user.loading.value || user.error.value ? null : adjustmentPreview(user.data.value?.creditScore, form.value.delta))

function verify() {
  changed()
  emit('verify', userId)
  emit('close')
}
async function submit() {
  if (busy.value || uncertain.value) return
  error.value = ''
  if (!allowed.value) { error.value = '当前记录暂不可调整，请刷新后核对。'; return }
  const body = { delta: parseAdjustment(form.value.delta), reason: reasonPrefix + form.value.reason.trim() }
  error.value = !form.value.reason.trim() ? '请填写复核说明与事实依据。' : validateCreditDecision(body)
  if (error.value) return
  busy.value = true
  try {
    const result = await api.adjustCredit(userId, body)
    notify(`信用调整已保存，当前为 ${result.creditScore} 分。实际变动请核对信用记录。`)
    changed()
    emit('close')
  } catch (failure) {
    error.value = failure.message
    // 真实调整接口不支持幂等键；结果未知时不能直接重放写请求。
    if (![400, 401, 403, 404].includes(failure.status)) uncertain.value = true
  } finally { busy.value = false }
}
</script>
<template>
  <AppModal :title="mode === 'complaint' ? '复核投诉信用分' : '管理员复核调整'" :busy="busy" @close="$emit('close')">
    <form class="modal-body" @submit.prevent="submit">
      <AsyncPanel :loading="user.loading.value" :error="user.error.value" @retry="user.reload">
        <dl v-if="user.data.value" class="info-grid compact-info">
          <div><dt>被复核用户</dt><dd>#{{ userId }}</dd></div>
          <div><dt>当前信用</dt><dd>{{ user.data.value.creditScore }} 分 · {{ creditLevels[user.data.value.creditLevel] }}</dd></div>
        </dl>
      </AsyncPanel>
      <p v-if="mode === 'complaint'" class="notice preserve-lines">
        原投诉 #{{ record.complaintId }}，请求扣分 {{ signedCredit(record.creditAdjustment) }}。
        请先核对信用历史中的实际变动，再手工填写本次调整；不能按投诉档位自动返还分数。
      </p>
      <label class="field">本次分数调整
        <input v-model="form.delta" aria-label="本次分数调整" aria-describedby="credit-adjustment-hint" inputmode="numeric" pattern="[+-]?[0-9]+" maxlength="4" required :disabled="busy || uncertain" placeholder="-100 到 100 的非零整数" />
        <span id="credit-adjustment-hint" class="field-hint">填写整数增减值，最终分数限制在 0–100。</span>
      </label>
      <p v-if="preview" class="credit-preview">预计 {{ preview.before }} → {{ preview.after }} 分，预计实际变动 {{ signedCredit(preview.actual) }}。</p>
      <label class="field">复核说明与事实依据
        <textarea v-model="form.reason" aria-label="复核说明与事实依据" required :maxlength="500 - reasonPrefix.length" rows="4" :disabled="busy || uncertain" />
        <span v-if="reasonPrefix" class="field-hint">说明会附带原投诉编号，总长不超过 500 字。</span>
      </label>
      <p class="notice">调整只追加新信用记录，不删除原记录。提交结果未确认时，请先查看变更记录再决定是否需要新的调整。</p>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="uncertain" class="notice" role="status">调整结果尚未确认，已停止重复提交。请先核对信用变更记录。</p>
      <footer class="modal-footer">
        <button type="button" class="button secondary" :disabled="busy" @click="$emit('close')">返回</button>
        <button v-if="uncertain" type="button" class="button primary" @click="verify">查看信用记录</button>
        <button v-else class="button primary" :disabled="busy || !allowed">{{ busy ? '正在提交…' : '提交信用调整' }}</button>
      </footer>
    </form>
  </AppModal>
</template>
