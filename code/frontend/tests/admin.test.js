import test from 'node:test'
import assert from 'node:assert/strict'
import { effectScope, nextTick, ref } from 'vue'
import { usePaged } from '../src/composables/state.js'
import {
  validateComplaintDecision,
  validateCreditAdjustment,
  validateReviewReject,
} from '../src/domain/admin.js'

const settle = async () => {
  await nextTick()
  await new Promise((resolve) => setImmediate(resolve))
  await nextTick()
}

test('投诉处理接受留痕方式与成立扣分，并校验档位与说明', () => {
  assert.equal(validateComplaintDecision({ actions: ['LOG_ONLY', 'WARNING'], decisionNote: '处理依据' }), '')
  assert.equal(
    validateComplaintDecision({ actions: ['CREDIT_ADJUSTMENT'], creditAdjustment: -5, decisionNote: '一般违约' }),
    '',
  )
  for (const body of [
    { actions: [], decisionNote: '说明' },
    { actions: ['LOG_ONLY'], decisionNote: '   ' },
    { actions: ['LOG_ONLY'], decisionNote: '字'.repeat(1001) },
    { actions: ['LOG_ONLY', 'LOG_ONLY'], decisionNote: '说明' },
    ...['FINANCIAL_ADJUSTMENT', 'FUNCTION_RESTRICTION', 'ACCOUNT_FREEZE'].map((action) => ({
      actions: [action],
      decisionNote: '说明',
    })),
    { actions: ['CREDIT_ADJUSTMENT'], decisionNote: '未选档位' },
    { actions: ['CREDIT_ADJUSTMENT'], creditAdjustment: -3, decisionNote: '档位错误' },
    { actions: ['LOG_ONLY'], creditAdjustment: -2, decisionNote: '未选扣分动作' },
  ]) assert.ok(validateComplaintDecision(body))
})

test('管理员复核调分与复核驳回表单按规则校验', () => {
  assert.equal(validateCreditAdjustment({ delta: 3, reason: '复核恢复' }), '')
  assert.equal(validateCreditAdjustment({ delta: 0, reason: '零调整' }), '调整幅度必须是 -100 到 100 之间的非零整数。')
  assert.equal(validateCreditAdjustment({ delta: 101, reason: '超界' }), '调整幅度必须是 -100 到 100 之间的非零整数。')
  assert.equal(validateCreditAdjustment({ delta: -5, reason: '   ' }), '请填写复核调整说明。')
  assert.equal(validateReviewReject({ reason: '信息虚假' }), '')
  assert.equal(validateReviewReject({ reason: '   ' }), '请填写驳回原因。')
})

test('管理列表分页从 0/10 开始，切换筛选和每页条数返回首页', async () => {
  const calls = []
  const filter = ref('PENDING')
  const scope = effectScope()
  const list = scope.run(() => usePaged(async (query) => {
    calls.push({ ...query, status: filter.value })
    return { ...query, items: [{}], total: 100 }
  }, [filter]))
  try {
    await settle()
    assert.deepEqual(calls.at(-1), { page: 0, size: 10, status: 'PENDING' })
    list.page.value = 2
    await settle()
    filter.value = 'PROCESSED'
    await settle()
    assert.deepEqual(calls.at(-1), { page: 0, size: 10, status: 'PROCESSED' })
    list.page.value = 1
    await settle()
    list.size.value = 50
    await settle()
    assert.deepEqual(calls.at(-1), { page: 0, size: 50, status: 'PROCESSED' })
  } finally { scope.stop() }
})

test('处理后末页消失时请求最后有效页，空列表保持成功', async () => {
  let total = 11
  const calls = []
  const scope = effectScope()
  const list = scope.run(() => usePaged(async (query) => {
    calls.push(query.page)
    const remaining = Math.max(0, Math.min(query.size, total - query.page * query.size))
    return { ...query, items: Array.from({ length: remaining }, () => ({})), total }
  }))
  try {
    await settle()
    list.page.value = 1
    await settle()
    assert.equal(list.items.value.length, 1)
    total = 10
    list.reload()
    await settle()
    assert.equal(list.page.value, 0)
    assert.equal(calls.at(-1), 0)
    assert.equal(list.items.value.length, 10)
    total = 0
    list.reload()
    await settle()
    assert.deepEqual(list.items.value, [])
    assert.equal(list.error.value, null)
  } finally { scope.stop() }
})

test('切换管理查询会取消旧请求，延迟响应不能覆盖新筛选', async () => {
  const filter = ref('first')
  const pending = []
  const scope = effectScope()
  const list = scope.run(() => usePaged((query, signal) => new Promise((resolve) => {
    pending.push({ query, signal, resolve })
  }), [filter]))
  try {
    await nextTick()
    filter.value = 'second'
    await nextTick()
    assert.equal(pending[0].signal.aborted, true)
    pending[1].resolve({ page: 0, size: 10, items: [{ id: 'current' }], total: 1 })
    await settle()
    pending[0].resolve({ page: 0, size: 10, items: [{ id: 'stale' }], total: 1 })
    await settle()
    assert.equal(list.items.value[0].id, 'current')
  } finally { scope.stop() }
})
