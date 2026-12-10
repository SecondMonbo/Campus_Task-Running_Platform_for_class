<script setup>
import { computed, ref } from 'vue'
import { api } from '../api/index.js'
import { changed, notify, session } from '../composables/state.js'
import { taskPermissions, validateTaskDraft } from '../domain/tasks.js'
import AppModal from './AppModal.vue'
import { useCurrentCredit } from '../composables/credit.js'

const props = defineProps({ task: { type: Object, required: true }, compact: Boolean })
const emit = defineEmits(['refresh'])
const permissions = computed(() => taskPermissions(props.task, session.value))
const currentCredit = useCurrentCredit()
const publicationBlocked = computed(() => ['PENDING_REVIEW', 'REJECTED'].includes(props.task.publicationReviewStatus))
const acceptBlocked = computed(() => currentCredit.loading.value ||
  publicationBlocked.value || (currentCredit.data.value || currentCredit.lastKnown.value)?.canAcceptNormalTasks === false)
const action = ref('')
const busy = ref(false)
const error = ref('')
const form = ref({})
const receipt = ref(null)
const titles = {
  accept: '确认接取任务',
  deliver: '确认任务已送达',
  complete: '验收并确认完成',
  edit: '编辑任务',
  withdraw: '撤回任务',
  review: '评价跑腿员',
  cancel: '申请取消任务',
  appeal: '提交任务申诉',
  complain: '提交投诉',
  report: '举报非法任务',
}
const copy = {
  accept: '接取后请按约定完成任务；你可以在“我接取的”中查看执行进度。',
  deliver: '请确认已完成约定的取送事项。送达后，任务进入待验收，报酬继续冻结。',
  complete: '请确认已验收无误。完成后，冻结的任务报酬将全额结算给跑腿员。',
  edit: '仅待接单任务可修改。修改报酬时，按差额补冻结或解冻。',
  withdraw: '撤回后任务将取消，冻结的报酬全额退回。撤回后不可恢复。',
  review: '请基于本次任务体验为跑腿员评分（1-5 星）。每条任务仅可评价一次。',
  cancel: '申请提交后由对方应答，任务不会立即取消。对方拒绝后将转管理员裁决。',
  appeal: '申诉不会撤销任务完成状态或原结算。每位参与者对同一任务最多提交一次。',
  complain: '请如实描述任务中的问题，提交后由管理员处理。',
  report: '发现任务含违规或违法内容？举报将提交给平台管理员核实，恶意举报可能影响账号信用。',
}
function toLocalInput(iso) {
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(
    date.getHours(),
  )}:${pad(date.getMinutes())}`
}
function open(kind) {
  if (kind === 'accept' && acceptBlocked.value) return
  action.value = kind
  error.value = ''
  if (kind === 'edit') {
    form.value = {
      title: props.task.title,
      description: props.task.description,
      reward: props.task.reward,
      deadline: toLocalInput(props.task.deadline),
      pickupLocation: props.task.pickupLocation,
      deliveryLocation: props.task.deliveryLocation,
    }
  } else if (kind === 'review') {
    form.value = { score: 0, content: '' }
  } else if (kind === 'withdraw') {
    form.value = { reason: '' }
  } else {
    form.value = { reason: '', description: '', category: '' }
  }
}
async function submit() {
  if (busy.value) return
  error.value = ''
  if (action.value === 'accept' && acceptBlocked.value) {
    error.value = '当前信用状态不允许接取普通任务，请刷新信用状态后核对。'
    return
  }
  if (action.value === 'edit') {
    const draft = {
      title: form.value.title,
      description: form.value.description,
      reward: form.value.reward,
      deadline: form.value.deadline,
      pickupLocation: form.value.pickupLocation,
      deliveryLocation: form.value.deliveryLocation,
    }
    const validation = validateTaskDraft(draft)
    if (validation) {
      error.value = validation
      return
    }
  }
  if (action.value === 'withdraw' && !form.value.reason.trim()) {
    error.value = '请填写撤回原因。'
    return
  }
  if (action.value === 'review' && !form.value.score) {
    error.value = '请选择评分。'
    return
  }
  if (action.value === 'cancel' && !form.value.reason.trim()) {
    error.value = '请填写取消原因。'
    return
  }
  if (['appeal', 'complain', 'report'].includes(action.value) && !form.value.description.trim()) {
    error.value = '请填写具体说明。'
    return
  }
  busy.value = true
  const kind = action.value
  try {
    let result
    if (['accept', 'deliver', 'complete'].includes(kind))
      result = await api[kind](props.task.taskId)
    if (kind === 'edit')
      result = await api.updateTask(props.task.taskId, {
        title: form.value.title.trim(),
        description: form.value.description.trim(),
        reward: form.value.reward,
        deadline: new Date(form.value.deadline).toISOString(),
        pickupLocation: form.value.pickupLocation.trim(),
        deliveryLocation: form.value.deliveryLocation.trim(),
      })
    if (kind === 'withdraw')
      result = await api.withdraw(props.task.taskId, { reason: form.value.reason.trim() })
    if (kind === 'review') {
      const content = form.value.content.trim()
      result = await api.review(props.task.taskId, {
        score: form.value.score,
        ...(content ? { content } : {}),
      })
    }
    if (kind === 'cancel')
      result = await api.cancel(props.task.taskId, { reason: form.value.reason.trim() })
    if (kind === 'appeal')
      result = await api.appeal(props.task.taskId, {
        reason: form.value.reason,
        description: form.value.description.trim(),
      })
    if (kind === 'complain')
      result = await api.complain({
        taskId: props.task.taskId,
        targetUserId:
          String(props.task.publisherId) === String(session.value.userId)
            ? props.task.runnerId
            : props.task.publisherId,
        category: form.value.category,
        description: form.value.description.trim(),
      })
    // 举报非法任务：复用同一个 complaint 接口，仅关联任务、不指定被投诉用户，
    // 因此任意登录用户均可提交（后端按“任务内容举报”受理）。
    if (kind === 'report')
      result = await api.complain({
        taskId: props.task.taskId,
        category: form.value.category,
        description: form.value.description.trim(),
      })
    const messages = {
      accept: '接单成功。',
      deliver: '已送达，等待发布者验收。',
      complete: '任务已完成，报酬已结算。',
      edit: '任务已更新。',
      withdraw: '任务已撤回，报酬已退回。',
      review: '评价已提交。',
      cancel: '取消申请已提交。',
      appeal: '申诉已提交，等待管理员处理。',
      complain: '投诉已提交，等待管理员处理。',
      report: '举报已提交，管理员将尽快核实。',
    }
    receipt.value =
      kind === 'cancel'
        ? { label: '取消申请编号', id: result.requestId }
        : kind === 'appeal'
          ? { label: '申诉编号', id: result.appealId }
          : kind === 'complain'
            ? { label: '投诉编号', id: result.complaintId }
            : kind === 'report'
              ? { label: '举报编号', id: result.complaintId }
              : kind === 'review'
                ? { label: '评价编号', id: result.reviewId }
                : null
    notify(messages[kind])
    action.value = ''
    changed()
    emit('refresh')
  } catch (failure) {
    error.value = failure.message
    if ((kind === 'accept' && failure.status === 403) || ['CREDIT_RESTRICTED', 'CREDIT_STATE_CHANGED'].includes(failure.code)) currentCredit.reload()
    if (failure.status === 409) {
      notify(`${failure.message} 正在刷新任务信息。`, 'error')
      action.value = ''
      changed()
      emit('refresh')
    }
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="task-actions">
    <button v-if="permissions.accept" class="button primary" :disabled="acceptBlocked" @click="open('accept')">
      {{ publicationBlocked ? '待发布复核，暂不可接取' : currentCredit.loading.value ? '正在确认信用状态…' : acceptBlocked ? '信用受限，暂不可接单' : '接取任务' }}
    </button>
    <button v-if="permissions.deliver" class="button primary" @click="open('deliver')">
      确认送达
    </button>
    <button v-if="permissions.complete" class="button primary" @click="open('complete')">
      验收并完成
    </button>
    <template v-if="!compact">
      <button v-if="permissions.edit" class="button secondary" @click="open('edit')">
        编辑任务
      </button>
      <button v-if="permissions.withdraw" class="button text-button" @click="open('withdraw')">
        撤回任务
      </button>
      <button v-if="permissions.review" class="button secondary" @click="open('review')">
        评价跑腿员
      </button>
      <button v-if="permissions.cancel" class="button secondary" @click="open('cancel')">
        申请取消
      </button>
      <button v-if="permissions.appeal" class="button secondary" @click="open('appeal')">
        提交申诉
      </button>
      <button v-if="permissions.complain" class="button text-button" @click="open('complain')">
        投诉
      </button>
      <button v-if="permissions.report" class="button text-button" @click="open('report')">
        举报任务
      </button>
    </template>
  </div>
  <p v-if="receipt && !compact" class="receipt">
    {{ receipt.label }}：
    <strong>{{ receipt.id }}</strong>
    。请保留编号以便查询和沟通。
  </p>
  <AppModal v-if="action" :title="titles[action]" :busy="busy" @close="action = ''">
    <form class="modal-body" @submit.prevent="submit">
      <p class="modal-task-title">{{ task.title }}</p>
      <p class="muted">{{ copy[action] }}</p>
      <template v-if="action === 'edit'">
        <label class="field">
          标题
          <input v-model="form.title" required maxlength="100" placeholder="一句话说明要送什么" />
        </label>
        <label class="field">
          任务说明
          <textarea
            v-model="form.description"
            required
            maxlength="2000"
            rows="3"
            placeholder="补充取送要求与注意事项"
          />
        </label>
        <div class="form-columns">
          <label class="field">
            报酬
            <input v-model.number="form.reward" type="number" min="1" max="1000" required />
          </label>
          <label class="field">
            截止时间
            <input v-model="form.deadline" type="datetime-local" required />
          </label>
        </div>
        <label class="field">
          取件地点
          <input v-model="form.pickupLocation" required maxlength="200" placeholder="哪里取" />
        </label>
        <label class="field">
          送件地点
          <input v-model="form.deliveryLocation" required maxlength="200" placeholder="送到哪" />
        </label>
      </template>
      <template v-if="action === 'withdraw'">
        <label class="field">
          撤回原因
          <textarea
            v-model="form.reason"
            required
            maxlength="200"
            rows="3"
            placeholder="请说明撤回原因"
          />
        </label>
      </template>
      <template v-if="action === 'review'">
        <label class="field">
          评分
          <div class="rating" role="radiogroup" aria-label="评分">
            <button
              v-for="score in [1, 2, 3, 4, 5]"
              :key="score"
              type="button"
              class="rating-star"
              :class="{ active: form.score >= score }"
              :aria-pressed="form.score === score"
              @click="form.score = score"
            >
              ★
            </button>
            <span v-if="form.score" class="small muted">{{ form.score }} / 5</span>
          </div>
        </label>
        <label class="field">
          评价内容
          <textarea
            v-model="form.content"
            maxlength="200"
            rows="3"
            placeholder="选填，说说本次体验"
          />
        </label>
      </template>
      <label v-if="action === 'cancel'" class="field">
        取消原因
        <textarea
          v-model="form.reason"
          required
          maxlength="200"
          rows="3"
          placeholder="请说明取消原因"
        />
      </label>
      <template v-if="action === 'appeal'">
        <label class="field">
          申诉理由
          <select v-model="form.reason" required>
            <option disabled value="">请选择理由</option>
            <option value="FULFILLMENT_ISSUE">履约问题</option>
            <option value="SETTLEMENT_ISSUE">结算问题</option>
            <option value="OTHER">其他</option>
          </select>
        </label>
        <label class="field">
          申诉说明
          <textarea
            v-model="form.description"
            required
            maxlength="500"
            rows="4"
            placeholder="请填写具体问题与诉求"
          />
        </label>
      </template>
      <template v-if="action === 'complain'">
        <label class="field">
          投诉类型
          <select v-model="form.category" required>
            <option disabled value="">请选择类型</option>
            <option>对方违约</option>
            <option>失联</option>
            <option>物品损坏</option>
            <option>其他</option>
          </select>
        </label>
        <label class="field">
          投诉内容
          <textarea
            v-model="form.description"
            required
            maxlength="2000"
            rows="4"
            placeholder="请描述事情经过"
          />
        </label>
      </template>
      <template v-if="action === 'report'">
        <label class="field">
          举报类型
          <select v-model="form.category" required>
            <option disabled value="">请选择类型</option>
            <option>违规内容</option>
            <option>虚假信息</option>
            <option>违法违规</option>
            <option>其他</option>
          </select>
        </label>
        <label class="field">
          举报说明
          <textarea
            v-model="form.description"
            required
            maxlength="2000"
            rows="4"
            placeholder="请说明该任务违规或违法的具体内容"
          />
        </label>
      </template>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <footer class="modal-footer">
        <button type="button" class="button secondary" :disabled="busy" @click="action = ''">
          返回
        </button>
        <button class="button primary" :disabled="busy">{{ busy ? '正在提交…' : '确定' }}</button>
      </footer>
    </form>
  </AppModal>
</template>
