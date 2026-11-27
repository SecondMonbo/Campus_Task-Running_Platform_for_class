package edu.campus.taskplatform.task;

/**
 * 任务发布复核状态。任务原有的业务状态（待接单/进行中等）保持不变，复核状态独立控制可见性：
 * <ul>
 *   <li>{@link #PENDING_REVIEW}：低分用户发布，等待管理员复核，不进入公开待接单列表；</li>
 *   <li>{@link #APPROVED}：复核通过，公开展示；历史任务与正常发布任务默认为此状态；</li>
 *   <li>{@link #REJECTED}：复核驳回，任务转为已取消并解冻冻结报酬。</li>
 * </ul>
 */
public enum TaskReviewStatus {
    PENDING_REVIEW,
    APPROVED,
    REJECTED
}
