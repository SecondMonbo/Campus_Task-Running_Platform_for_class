<script setup>
import { ref } from 'vue'
import { api } from '../api/index.js'
import { changed, notify } from '../composables/state.js'
import { validateCreditAdjustment } from '../domain/admin.js'
import AppModal from './AppModal.vue'

const props = defineProps({ record: Object })
const emit = defineEmits(['close'])
const busy = ref(false)
const error = ref('')
const form = ref({ delta: 0, reason: '' })

async function submit() {
  if (busy.value) return
  error.value = ''
  const body = { delta: Number(form.value.delta), reason: form.value.reason.trim() }
  error.value = validateCreditAdjustment(body)
  if (error.value) return
  busy.value = true
  try {
    await api.adminAdjustCredit(props.record.userId, body)
    notify('信用分复核调整已保存。')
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
  <AppModal title="复核调整信用分" :busy="busy" @close="$emit('close')">
    <form class="modal-body" @submit.prevent="submit">
      <dl class="info-grid compact-info">
        <div>
          <dt>用户</dt>
          <dd>{{ record.displayName }}</dd>
        </div>
        <div>
          <dt>编号</dt>
          <dd>#{{ record.userId }}</dd>
        </div>
      </dl>
      <label class="field">
        调整幅度（正为加分，负为扣分）
        <input v-model.number="form.delta" type="number" step="1" min="-100" max="100" required />
      </label>
      <label class="field">
        复核说明
        <textarea
          v-model="form.reason"
          required
          maxlength="200"
          rows="3"
          placeholder="记录复核结论与调整依据，将写入变更记录"
        />
      </label>
      <p class="notice">调整后分值截断在 0–100；每次调整独立留痕，不覆盖历史记录。</p>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <footer class="modal-footer">
        <button type="button" class="button secondary" :disabled="busy" @click="$emit('close')">
          返回
        </button>
        <button class="button primary" :disabled="busy">确认调整</button>
      </footer>
    </form>
  </AppModal>
</template>
