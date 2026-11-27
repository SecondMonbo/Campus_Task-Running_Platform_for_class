export const complaintActions = {
  WARNING: '记录提醒与警告',
  CREDIT_ADJUSTMENT: '扣除信用分',
  FINANCIAL_ADJUSTMENT: '账务处理',
  FUNCTION_RESTRICTION: '限制功能',
  ACCOUNT_FREEZE: '冻结账号',
  LOG_ONLY: '记入处理记录',
  OFFLINE_REFERRAL: '记录线下移交',
}

export const recordOnlyActions = ['WARNING', 'LOG_ONLY', 'OFFLINE_REFERRAL']
export const penaltyActions = ['CREDIT_ADJUSTMENT']

/** 投诉成立扣分档位：轻微 -2、一般 -5、严重 -10，与后端校验口径一致。 */
export const complaintPenaltyLevels = [
  { value: -2, label: '轻微（-2 分）' },
  { value: -5, label: '一般（-5 分）' },
  { value: -10, label: '严重（-10 分）' },
]

const supportedActions = [...recordOnlyActions, ...penaltyActions]

/**
 * 校验投诉处理表单。开放留痕方式与投诉扣分；账务处理、功能限制、冻结账号暂未开放。
 */
export function validateComplaintDecision({ actions, creditAdjustment, decisionNote }) {
  if (!Array.isArray(actions) || !actions.length) return '请至少选择一种处理方式。'
  if (actions.some((action) => !supportedActions.includes(action))) return '该处理方式暂未开放。'
  if (new Set(actions).size !== actions.length) return '处理方式不能重复。'
  const deducts = actions.includes('CREDIT_ADJUSTMENT')
  if (deducts) {
    if (!complaintPenaltyLevels.some((level) => level.value === creditAdjustment))
      return '请选择有效的投诉扣分档位（-2 / -5 / -10）。'
  } else if (creditAdjustment != null) {
    return '未选择扣分时不能填写扣分值。'
  }
  if (!decisionNote?.trim()) return '请填写处理说明。'
  if (decisionNote.trim().length > 1000) return '处理说明不能超过 1000 字。'
  return ''
}

/** 校验管理员复核调整信用分表单：幅度 -100 到 100 的非零整数，说明必填。 */
export function validateCreditAdjustment({ delta, reason }) {
  if (!Number.isSafeInteger(delta) || delta === 0 || delta < -100 || delta > 100)
    return '调整幅度必须是 -100 到 100 之间的非零整数。'
  if (!reason?.trim()) return '请填写复核调整说明。'
  if (reason.trim().length > 200) return '说明不能超过 200 字。'
  return ''
}

/** 校验发布复核驳回表单：驳回原因必填。 */
export function validateReviewReject({ reason }) {
  if (!reason?.trim()) return '请填写驳回原因。'
  if (reason.trim().length > 200) return '驳回原因不能超过 200 字。'
  return ''
}
