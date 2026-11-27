package edu.campus.taskplatform.credit;

/**
 * 信用分事件类型。每条变更记录以 (eventType, sourceId) 唯一，保证同一业务事件只记分一次。
 * 已接入初始化、评价、按时完成、超时送达、投诉成立扣分与管理员复核调整；取消责任与连续
 * 履约恢复已在文档中约定，但尚未接入。
 */
public enum CreditEventType {

    INITIALIZATION("初始化"),
    REVIEW_5_STAR("收到 5 星评价"),
    REVIEW_NEUTRAL("收到 3–4 星评价"),
    REVIEW_LOW_STAR("收到 1–2 星评价"),
    ON_TIME_COMPLETION("按时完成任务"),
    OVERTIME_DELIVERY("超时送达"),
    COMPLAINT_UPHELD("投诉成立扣分"),
    ADMIN_REVIEW_ADJUSTMENT("管理员复核调整");

    private final String label;

    CreditEventType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
