import test from 'node:test'
import assert from 'node:assert/strict'
import { effectScope, nextTick, ref } from 'vue'
import { validateComplaintDecision } from '../src/domain/admin.js'
import { adjustmentPreview, canReviewComplaint, creditLevelForScore, creditNotice,
  creditTierLabel, creditTiers, formatCreditDelta, isComplaintCreditReceipt,
  isCreditRecord, isCreditSummary, isUserId, parseAdjustment, validateCreditDecision } from '../src/domain/credit.js'
import { createCurrentCreditResource } from '../src/composables/credit.js'

const now = '2026-12-01T00:00:00Z'
const summary = (creditScore = 80, extra = {}) => ({ userId: '1', source: 'admin', creditScore,
  creditLevel: creditLevelForScore(creditScore), restrictionActive: creditScore < 60,
  canAcceptNormalTasks: creditScore >= 60, requiresPublishReview: creditScore < 60, ...extra })
const settle = async () => { await nextTick(); await new Promise((resolve) => setImmediate(resolve)); await nextTick() }

test('信用档位与个人中心公共辅助保持兼容，覆盖全部边界', () => {
  assert.deepEqual(creditTiers, { EXCELLENT: '优秀', GOOD: '良好', WARNING: '预警', RESTRICTED: '受限' })
  assert.equal(creditTierLabel('UNKNOWN'), '未知档位')
  for (const [value, level] of [[0, 'RESTRICTED'], [59, 'RESTRICTED'], [60, 'WARNING'], [74, 'WARNING'],
    [75, 'GOOD'], [89, 'GOOD'], [90, 'EXCELLENT'], [100, 'EXCELLENT']]) assert.equal(creditLevelForScore(value), level)
  for (const value of [null, undefined, '80', NaN, -1, 101, 59.5]) assert.equal(creditLevelForScore(value), null)
  assert.equal(formatCreditDelta(2), '+2')
  assert.equal(formatCreditDelta(-3), '-3')
  assert.equal(formatCreditDelta(null), '0')
  assert.equal(formatCreditDelta(NaN), '0')
})

test('管理员摘要以持久化限制状态为准，65 分也可以仍然受限', () => {
  const restricted = summary(65, { restrictionActive: true, canAcceptNormalTasks: false, requiresPublishReview: true })
  assert.equal(isCreditSummary(restricted), true)
  assert.equal(creditNotice(restricted).tone, 'restricted')
  assert.equal(creditNotice(summary(60)).tone, 'warning')
  assert.equal(creditNotice(summary(75)), null)
  assert.equal(isCreditSummary(summary(59, { restrictionActive: false })), false)
})

test('本人 DTO 缺少机器权限字段时原样展示服务端文案，不解析中文或把 65 分判为已解禁', () => {
  const own = summary(65, { source: 'self', restrictionActive: null, canAcceptNormalTasks: null,
    requiresPublishReview: null, permissionHint: '信用受限，恢复至 75 分解除限制。', recoveryHint: '连续履约可恢复。' })
  assert.equal(isCreditSummary(own), true)
  assert.equal(creditNotice(own).message, own.permissionHint)
  assert.equal(own.canAcceptNormalTasks, null)
  assert.equal(isCreditSummary({ ...own, permissionHint: '' }), false)
})

test('用户编号保持字符串，支持 BIGINT 最大值，拒绝零与溢出', () => {
  assert.equal(isUserId('9223372036854775807'), true)
  for (const value of ['9223372036854775808', '0', '-1', '1.1', '01', '1e3', 1, null]) assert.equal(isUserId(value), false)
})

test('投诉扣分不依赖草案能力字段，只允许实际支持的三档和明确被投诉人', () => {
  const record = { status: 'PENDING', targetUserId: '2' }
  const body = { actions: ['CREDIT_ADJUSTMENT'], creditAdjustment: -2, decisionNote: '核实事实与证据' }
  for (const creditAdjustment of [-2, -5, -10]) assert.equal(validateComplaintDecision({ ...body, creditAdjustment }, record), '')
  for (const change of [{ creditAdjustment: '-2' }, { creditAdjustment: -3 }, { creditAdjustment: null },
    { decisionNote: '   ' }, { decisionNote: '字'.repeat(1001) }]) assert.ok(validateComplaintDecision({ ...body, ...change }, record))
  assert.ok(validateComplaintDecision(body, { ...record, targetUserId: null }))
  assert.ok(validateComplaintDecision(body, { ...record, status: 'PROCESSED' }))
  assert.ok(validateComplaintDecision({ ...body, actions: ['ACCOUNT_FREEZE'] }, record))
})

test('真实投诉回执只证明处理和请求扣分已保存，不要求不存在的异步记分状态', () => {
  const value = { complaintId: 'c1', targetUserId: '2', status: 'PROCESSED', actions: ['CREDIT_ADJUSTMENT'], creditAdjustment: -10 }
  assert.equal(isComplaintCreditReceipt(value, 'c1', -10, '2'), true)
  assert.equal(isComplaintCreditReceipt({ ...value, creditAdjustment: -5 }, 'c1', -10, '2'), false)
  assert.equal(isComplaintCreditReceipt(value, 'c1', -10, '3'), false)
  assert.equal(canReviewComplaint(value), true)
  assert.equal(canReviewComplaint({ ...value, targetUserId: null }), false)
})

test('管理员调整按真实 delta/reason 契约校验 -100 到 100、非零与 500 字说明', () => {
  assert.equal(validateCreditDecision({ delta: 5, reason: '依据' }), '')
  assert.equal(validateCreditDecision({ delta: -100, reason: '字'.repeat(500) }), '')
  for (const body of [{ delta: 0, reason: '依据' }, { delta: 101, reason: '依据' },
    { delta: 1.5, reason: '依据' }, { delta: 5, reason: ' ' }, { delta: 5, reason: '字'.repeat(501) }])
    assert.ok(validateCreditDecision(body))
  assert.deepEqual(adjustmentPreview(99, '5'), { before: 99, after: 100, actual: 1 })
  assert.deepEqual(adjustmentPreview(3, '-10'), { before: 3, after: 0, actual: -3 })
  for (const value of ['', ' ', '1e2', '0.5', '101', '-101']) assert.equal(Number.isNaN(parseAdjustment(value)), true)
})

test('信用记录读取真实 requestedDelta/actualDelta，接受初始化和零分事件', () => {
  const record = { recordId: 'r1', eventType: 'INITIALIZATION', eventLabel: '初始化', reason: '信用初始化',
    requestedDelta: 0, actualDelta: 0, scoreBefore: null, scoreAfter: 80, createdAt: now }
  assert.equal(isCreditRecord(record), true)
  assert.equal(isCreditRecord({ ...record, scoreBefore: 80 }), false)
  assert.equal(isCreditRecord({ ...record, eventType: 'REVIEW_NEUTRAL', scoreBefore: 80 }), true)
  assert.equal(isCreditRecord({ ...record, eventType: 'ADMIN_REVIEW_ADJUSTMENT', scoreBefore: 79, actualDelta: 0 }), false)
})

test('退出和切换账号立刻隐藏旧信用，旧请求不能覆盖新用户', async () => {
  const currentSession = ref({ userId: '1' }), revision = ref(0), pending = []
  const scope = effectScope()
  const resource = scope.run(() => createCurrentCreditResource((signal, userId) => new Promise((resolve) => {
    pending.push({ signal, userId, resolve })
  }), currentSession, revision))
  try {
    await nextTick()
    currentSession.value = { userId: '2' }
    assert.equal(resource.data.value, null)
    await nextTick()
    assert.equal(pending[0].signal.aborted, true)
    pending[1].resolve(summary(75, { userId: '2' }))
    await settle()
    pending[0].resolve(summary(0))
    await settle()
    assert.equal(resource.data.value.userId, '2')
    currentSession.value = null
    assert.equal(resource.data.value, null)
    assert.equal(resource.lastKnown.value, null)
  } finally { scope.stop() }
})

test('读取失败保持未知，不能把错误改为默认 80 分或解除旧限制', async () => {
  let fail = false
  const scope = effectScope()
  const resource = scope.run(() => createCurrentCreditResource(async () => {
    if (fail) throw new Error('信用读取失败')
    return summary(59)
  }, ref({ userId: '1' }), ref(0)))
  try {
    await settle()
    fail = true
    resource.reload()
    await settle()
    assert.equal(resource.data.value, null)
    assert.equal(resource.lastKnown.value.canAcceptNormalTasks, false)
    assert.ok(resource.error.value)
  } finally { scope.stop() }
})
