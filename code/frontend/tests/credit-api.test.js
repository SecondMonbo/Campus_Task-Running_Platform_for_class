import test from 'node:test'
import assert from 'node:assert/strict'
import { createApiClient } from '../src/api/client.js'
import { createCreditApi } from '../src/api/credit.js'

const now = '2026-12-01T00:00:00Z'
const admin = { userId: '1', score: 65, tier: 'WARNING', restricted: true, canAcceptTasks: false,
  publishRequiresReview: true, consecutiveCompletedTasks: 3, restrictionNotice: '仍然受限', recoveryCondition: '恢复 75 分解除' }
const own = { score: 65, tier: 'WARNING', tierLabel: '预警', permissionHint: '信用受限，恢复至 75 分解除。',
  recoveryHint: '连续履约恢复', records: { items: [], page: 0, size: 10, total: 0 } }
const envelope = (data) => Response.json({ code: 'OK', message: 'success', data })
function setup(reply) {
  const calls = []
  const client = createApiClient({ fetchImpl: async (url, options) => {
    calls.push({ url, ...options })
    if (url.endsWith('/auth/csrf')) return Response.json({ headerName: 'X-XSRF-TOKEN', token: 'test-csrf' })
    return reply(url, options)
  } })
  return { api: createCreditApi(client), calls }
}

test('管理员用户查询使用 /admin/users 和真实 keyword 分页，不伪造全局档位筛选', async () => {
  const row = { userId: '1', username: 'test', displayName: '测试用户', creditScore: 65, creditTier: 'WARNING', creditRestricted: true, createdAt: now }
  const { api, calls } = setup(() => envelope({ items: [row], page: 0, size: 20, total: 1 }))
  const result = await api.adminCredits({ page: 0, size: 20, keyword: 'test' })
  assert.equal(calls[0].url, '/api/v1/admin/users?page=0&size=20&keyword=test')
  assert.equal(result.items[0].restrictionActive, true)
  await assert.rejects(api.adminCredits({ page: 0, size: 20, creditLevel: 'WARNING' }), (error) => error.code === 'VALIDATION_ERROR')
  assert.equal(calls.length, 1)
})

test('管理员摘要使用实际路径和 score/tier/restricted 字段，保留 65 分历史限制', async () => {
  const { api, calls } = setup(() => envelope(admin))
  assert.equal((await api.adminCredit('1')).canAcceptNormalTasks, false)
  assert.equal(calls[0].url, '/api/v1/admin/users/1/credit')
  await assert.rejects(api.adminCredit('2'), (error) => error.code === 'INVALID_RESPONSE')
})

test('本人查询保持前端 A 的原始 MyCredit DTO，提醒状态不解析中文授予权限', async () => {
  const { api, calls } = setup(() => envelope(own))
  assert.equal((await api.myCredit({ page: 0, size: 10 })).score, 65)
  const state = await api.currentCredit(undefined, '1')
  assert.equal(state.permissionHint, own.permissionHint)
  assert.equal(state.userId, '1')
  assert.equal(state.restrictionActive, null)
  assert.equal(state.canAcceptNormalTasks, null)
  assert.equal(calls[0].url, '/api/v1/users/me/credit?page=0&size=10')
})

test('管理员记录使用 /credit/records 和真实 Delta 字段，不要求未返回的来源或管理员 ID', async () => {
  const record = { recordId: 'r1', eventType: 'INITIALIZATION', eventLabel: '初始化', reason: '初始化',
    requestedDelta: 0, actualDelta: 0, scoreBefore: null, scoreAfter: 80, createdAt: now }
  const { api, calls } = setup(() => envelope({ items: [record], page: 1, size: 50, total: 51 }))
  assert.equal((await api.adminCreditRecords('9223372036854775807', { page: 1, size: 50 })).items[0].scoreAfter, 80)
  assert.equal(calls[0].url, '/api/v1/admin/users/9223372036854775807/credit/records?page=1&size=50')
})

test('调整提交 delta/reason 并解析同步摘要，不发送没有后端支持的幂等键或操作者', async () => {
  const { api, calls } = setup(() => envelope({ ...admin, score: 75, tier: 'GOOD', restricted: false, canAcceptTasks: true, publishRequiresReview: false }))
  const result = await api.adjustCredit('1', { delta: 10, reason: ' 事实依据 ', role: 'ADMIN' })
  assert.equal(result.creditScore, 75)
  const write = calls.find((call) => call.method === 'POST')
  assert.equal(write.url, '/api/v1/admin/users/1/credit-adjustments')
  assert.deepEqual(JSON.parse(write.body), { delta: 10, reason: '事实依据' })
  assert.equal(write.headers['X-XSRF-TOKEN'], 'test-csrf')
  assert.equal(write.headers['Idempotency-Key'], undefined)
  assert.equal(write.credentials, 'include')
})

test('信用调整超时或服务器失败只发送一次，不能假定幂等并自动重试', async () => {
  const { api, calls } = setup(() => Response.json({ code: 'INTERNAL_ERROR', message: '结果未知', data: null }, { status: 500 }))
  await assert.rejects(api.adjustCredit('1', { delta: 5, reason: '依据' }), (error) => error.status === 500)
  assert.equal(calls.filter((call) => call.method === 'POST').length, 1)
})

test('发布复核使用 PENDING_REVIEW 与 decision/note，驳回回执必须为已取消', async () => {
  const task = { taskId: 'task-1', publisherId: '1', title: '测试任务', publicationReviewStatus: 'PENDING_REVIEW', status: 'WAITING_FOR_TAKER' }
  const list = setup(() => envelope({ items: [task], page: 0, size: 10, total: 1 }))
  await list.api.publicationReviews({ page: 0, size: 10, status: 'PENDING_REVIEW' })
  assert.equal(list.calls[0].url, '/api/v1/admin/task-publication-reviews?page=0&size=10&status=PENDING_REVIEW')
  const reject = setup(() => envelope({ ...task, publicationReviewStatus: 'REJECTED', status: 'CANCELLED' }))
  await reject.api.decidePublicationReview('task-1', { decision: 'REJECT', note: '核对依据' })
  assert.deepEqual(JSON.parse(reject.calls.find((call) => call.method === 'POST').body), { decision: 'REJECT', note: '核对依据' })
  await assert.rejects(setup(() => envelope({ ...task, publicationReviewStatus: 'REJECTED' })).api
    .decidePublicationReview('task-1', { decision: 'REJECT', note: '依据' }), (error) => error.code === 'INVALID_RESPONSE')
})

test('无效分数和分页响应显式失败，不回退为默认分或空列表', async () => {
  await assert.rejects(setup(() => envelope({ ...own, score: null })).api.currentCredit(undefined, '1'), (error) => error.code === 'INVALID_RESPONSE')
  await assert.rejects(setup(() => envelope({ items: [], total: 0, page: 1, size: 10 })).api
    .adminCreditRecords('1', { page: 0, size: 10 }), (error) => error.code === 'INVALID_RESPONSE')
})
