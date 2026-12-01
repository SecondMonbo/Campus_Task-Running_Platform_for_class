import { ApiError } from './client.js'
import { creditLevelForScore, hasText, isCreditRecord, isUserId, validateCreditDecision, validScore } from '../domain/credit.js'

const id = (value) => encodeURIComponent(String(value))
const invalid = () => new ApiError('信用服务返回的信息不完整，请刷新后核对结果。', 0, 'INVALID_RESPONSE')
function adminSummary(value, expectedUserId) {
  if (!value || !isUserId(value.userId) || (expectedUserId && value.userId !== expectedUserId) ||
    !validScore(value.score) || value.tier !== creditLevelForScore(value.score) ||
    !['restricted', 'canAcceptTasks', 'publishRequiresReview'].every((key) => typeof value[key] === 'boolean') ||
    value.canAcceptTasks !== !value.restricted || value.publishRequiresReview !== value.restricted ||
    (value.score < 60 && !value.restricted) || (value.score >= 75 && value.restricted) ||
    !Number.isInteger(value.consecutiveCompletedTasks) || value.consecutiveCompletedTasks < 0) throw invalid()
  return { ...value, source: 'admin', creditScore: value.score, creditLevel: value.tier,
    restrictionActive: value.restricted, canAcceptNormalTasks: value.canAcceptTasks,
    requiresPublishReview: value.publishRequiresReview, consecutiveCompletedCount: value.consecutiveCompletedTasks }
}
function checkedPage(value, query, check, defaultSize = 10) {
  if (!value || !Array.isArray(value.items) || !value.items.every(check) ||
    !Number.isSafeInteger(value.total) || value.total < 0 ||
    !Number.isInteger(value.page) || value.page < 0 ||
    value.page !== (query?.page ?? 0) || value.size !== (query?.size ?? defaultSize) ||
    ![10, 20, 50].includes(value.size)) throw invalid()
  return value
}
function publicationTask(value) {
  return Boolean(value && hasText(value.taskId) && hasText(value.title) && isUserId(value.publisherId) &&
    ['NOT_REQUIRED', 'PENDING_REVIEW', 'APPROVED', 'REJECTED'].includes(value.publicationReviewStatus) &&
    ['WAITING_FOR_TAKER', 'IN_PROGRESS', 'WAITING_FOR_ACCEPTANCE', 'COMPLETED', 'CANCELLED'].includes(value.status))
}

export function createCreditApi(client) {
  async function myCredit(query, signal) {
    const value = await client.request('/users/me/credit', { query, signal })
    if (!value || !validScore(value.score) || value.tier !== creditLevelForScore(value.score) ||
      !hasText(value.tierLabel) || !hasText(value.permissionHint) || !hasText(value.recoveryHint)) throw invalid()
    checkedPage(value.records, query, isCreditRecord, 20)
    return value
  }
  return {
    myCredit,
    async currentCredit(signal, userId) {
      if (!isUserId(userId)) throw invalid()
      const value = await myCredit({ page: 0, size: 10 }, signal)
      const restricted = value.score < 60 ? true : value.score >= 75 ? false : null
      return { ...value, userId, source: 'self', creditScore: value.score, creditLevel: value.tier,
        restrictionActive: restricted, canAcceptNormalTasks: restricted === null ? null : !restricted,
        requiresPublishReview: restricted, consecutiveCompletedCount: null }
    },
    async adminCredits(query, signal) {
      const { page = 0, size = 10, keyword = '', ...unsupported } = query ?? {}
      if (Object.keys(unsupported).length) throw new ApiError('用户列表仅支持关键字和分页查询。', 400, 'VALIDATION_ERROR')
      const value = await client.request('/admin/users', { query: { page, size, keyword }, signal })
      checkedPage(value, { page, size }, (item) => isUserId(item?.userId) && validScore(item.creditScore) &&
        item.creditTier === creditLevelForScore(item.creditScore) && typeof item.creditRestricted === 'boolean')
      return { ...value, items: value.items.map((item) => ({ ...item, creditLevel: item.creditTier,
        restrictionActive: item.creditRestricted, canAcceptNormalTasks: !item.creditRestricted,
        requiresPublishReview: item.creditRestricted })) }
    },
    async adminCredit(userId, signal) {
      return adminSummary(await client.request(`/admin/users/${id(userId)}/credit`, { signal }), userId)
    },
    async adminCreditRecords(userId, query, signal) {
      return checkedPage(await client.request(`/admin/users/${id(userId)}/credit/records`, { query, signal }), query, isCreditRecord)
    },
    async adjustCredit(userId, body) {
      const problem = validateCreditDecision(body)
      if (problem) throw new ApiError(problem, 400, 'VALIDATION_ERROR')
      return adminSummary(await client.request(`/admin/users/${id(userId)}/credit-adjustments`, {
        method: 'POST', body: { delta: body.delta, reason: body.reason.trim() },
      }), userId)
    },
    async publicationReviews(query, signal) {
      return checkedPage(await client.request('/admin/task-publication-reviews', { query, signal }), query, publicationTask)
    },
    async decidePublicationReview(taskId, body) {
      const value = await client.request(`/admin/task-publication-reviews/${id(taskId)}/decision`, { method: 'POST', body })
      if (!publicationTask(value) || value.taskId !== taskId ||
        value.publicationReviewStatus !== (body.decision === 'APPROVE' ? 'APPROVED' : 'REJECTED') ||
        (body.decision === 'REJECT' && value.status !== 'CANCELLED')) throw invalid()
      return value
    },
  }
}
