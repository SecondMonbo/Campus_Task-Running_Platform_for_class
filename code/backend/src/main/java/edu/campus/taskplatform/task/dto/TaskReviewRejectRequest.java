package edu.campus.taskplatform.task.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 驳回发布复核请求；驳回原因必填，随任务取消一并留痕。 */
public record TaskReviewRejectRequest(
        @NotBlank @Size(max = 200) String reason) {
}
