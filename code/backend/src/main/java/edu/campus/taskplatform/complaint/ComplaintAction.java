package edu.campus.taskplatform.complaint;

/**
 * 投诉处理方式。当前开放留痕类（提醒警告、记入记录、线下移交）与投诉成立扣分；
 * 账务处理、功能限制、冻结账号仍属未开放边界。
 */
public enum ComplaintAction {
	WARNING,
	CREDIT_ADJUSTMENT,
	FINANCIAL_ADJUSTMENT,
	FUNCTION_RESTRICTION,
	ACCOUNT_FREEZE,
	LOG_ONLY,
	OFFLINE_REFERRAL;

	/** 仅留痕、不触发任何处罚动作的处理方式。 */
	public boolean supportsRecordOnly() {
		return this == WARNING || this == LOG_ONLY || this == OFFLINE_REFERRAL;
	}

	/** 本阶段服务端已开放执行的处理方式。 */
	public boolean isOpen() {
		return supportsRecordOnly() || this == CREDIT_ADJUSTMENT;
	}
}
