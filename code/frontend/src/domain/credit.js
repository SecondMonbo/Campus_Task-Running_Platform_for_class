export const creditLevels = { EXCELLENT: '优秀', GOOD: '良好', WARNING: '预警', RESTRICTED: '受限' }
// 保留个人中心与公开主页共用的展示约定。
export const creditTiers = creditLevels
export const creditTierLabel = (tier) => creditTiers[tier] || '未知档位'
export function formatCreditDelta(delta) {
  const value = Number(delta)
  return Number.isFinite(value) ? (value > 0 ? `+${value}` : String(value)) : '0'
}
export const creditEvents = {
  INITIALIZATION: '初始化', REVIEW_5_STAR: '收到 5 星评价', REVIEW_NEUTRAL: '收到 3–4 星评价',
  REVIEW_LOW_STAR: '收到 1–2 星评价', ON_TIME_COMPLETION: '按时完成任务',
  COMPLETION_IN_GRACE: '截止后 24 小时内完成', OVERTIME_DELIVERY: '超时送达',
  RESPONSIBLE_CANCELLATION: '有责取消', COMPLAINT_UPHELD: '投诉成立',
  CONSECUTIVE_COMPLETION_RECOVERY: '连续履约恢复', ADMIN_REVIEW_ADJUSTMENT: '管理员复核调整',
}
export const publicationReviewStatuses = { PENDING_REVIEW: '待发布复核', APPROVED: '已批准', REJECTED: '已驳回' }
export const complaintPenalties = {
  '-2': { label: '轻微 · 扣 2 分', basis: '一次、轻微且无实质损失的违规' },
  '-5': { label: '一般 · 扣 5 分', basis: '一般违约、重复不履约或造成可说明的实际影响' },
  '-10': { label: '严重 · 扣 10 分', basis: '有证据支持的故意欺诈、重大财物损毁或人身安全风险' },
}
export const hasText = (value) => typeof value === 'string' && value.trim().length > 0
export const validScore = (value) => Number.isInteger(value) && value >= 0 && value <= 100
export function isUserId(value) {
  return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value) && BigInt(value) <= 9223372036854775807n
}
export function creditLevelForScore(value) {
  if (!validScore(value)) return null
  return value >= 90 ? 'EXCELLENT' : value >= 75 ? 'GOOD' : value >= 60 ? 'WARNING' : 'RESTRICTED'
}
export function isCreditRecord(value) {
  if (!value || !hasText(value.recordId) || !hasText(value.eventType) || !hasText(value.eventLabel) ||
    !hasText(value.reason) || !Number.isInteger(value.requestedDelta) || !Number.isInteger(value.actualDelta) ||
    !validScore(value.scoreAfter) || !hasText(value.createdAt) || !Number.isFinite(Date.parse(value.createdAt))) return false
  if (value.eventType === 'INITIALIZATION') return value.scoreBefore === null && value.scoreAfter === 80 &&
    value.requestedDelta === 0 && value.actualDelta === 0
  return validScore(value.scoreBefore) && value.actualDelta === value.scoreAfter - value.scoreBefore
}
export function isCreditSummary(value) {
  if (!value || !isUserId(value.userId) || !validScore(value.creditScore) ||
    value.creditLevel !== creditLevelForScore(value.creditScore)) return false
  const flags = ['restrictionActive', 'canAcceptNormalTasks', 'requiresPublishReview'].map((key) => value[key])
  // 本人 DTO 没有机器权限标志，60–74 分不能只按档位或解析中文文案推断是否解除历史限制。
  if (value.source === 'self' && value.creditScore >= 60 && value.creditScore < 75)
    return flags.every((flag) => flag === null) && hasText(value.permissionHint) && hasText(value.recoveryHint)
  if (!flags.every((flag) => typeof flag === 'boolean')) return false
  return value.canAcceptNormalTasks === !value.restrictionActive &&
    value.requiresPublishReview === value.restrictionActive &&
    (value.creditScore >= 60 || value.restrictionActive) &&
    (value.creditScore < 75 || !value.restrictionActive)
}
export function creditNotice(value) {
  if (!isCreditSummary(value)) return null
  if (value.source === 'self' && value.creditScore < 75) return {
    tone: value.creditScore < 60 ? 'restricted' : 'warning',
    title: value.creditScore < 60 ? '信用受限' : '信用状态提示',
    message: value.permissionHint, recovery: value.recoveryHint,
  }
  if (value.restrictionActive) return { tone: 'restricted', title: '信用受限',
    message: value.restrictionNotice || '暂不能接取普通任务，新任务需发布复核；恢复至 75 分解除低分限制。' }
  if (value.creditLevel === 'WARNING') return { tone: 'warning', title: '履约预警',
    message: value.restrictionNotice || '信用处于预警档，请留意履约风险。' }
  return null
}
export function parseAdjustment(value) {
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^[+-]?\d+$/.test(value.trim()))) return NaN
  const parsed = Number(value)
  return Number.isInteger(parsed) && parsed >= -100 && parsed <= 100 ? parsed : NaN
}
export function validateCreditDecision(body) {
  if (!hasText(body?.reason)) return '请填写复核说明与事实依据。'
  if (body.reason.trim().length > 500) return '复核说明不能超过 500 字。'
  if (!Number.isInteger(body.delta) || body.delta === 0 || body.delta < -100 || body.delta > 100)
    return '调整值必须是 -100 到 100 之间的非零整数。'
  return ''
}
export function adjustmentPreview(currentScore, adjustment) {
  const delta = parseAdjustment(adjustment)
  if (!validScore(currentScore) || !Number.isInteger(delta)) return null
  const after = Math.min(100, Math.max(0, currentScore + delta))
  return { before: currentScore, after, actual: after - currentScore }
}
export function canReviewComplaint(record) {
  return Boolean(record?.status === 'PROCESSED' && isUserId(record.targetUserId) &&
    record.actions?.includes('CREDIT_ADJUSTMENT') && [-2, -5, -10].includes(record.creditAdjustment))
}
export function isComplaintCreditReceipt(value, complaintId, adjustment, userId) {
  return Boolean(value?.complaintId === complaintId && value.status === 'PROCESSED' &&
    isUserId(value.targetUserId) && (!userId || value.targetUserId === userId) &&
    Array.isArray(value.actions) && value.actions.includes('CREDIT_ADJUSTMENT') && value.creditAdjustment === adjustment)
}
export const signedCredit = (value) => Number.isInteger(value) ? `${value > 0 ? '+' : ''}${value}` : '—'
