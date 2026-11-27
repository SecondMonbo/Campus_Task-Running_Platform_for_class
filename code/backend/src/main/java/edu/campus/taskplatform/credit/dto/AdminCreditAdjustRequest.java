package edu.campus.taskplatform.credit.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 管理员复核调整信用分请求。
 * {@code delta} 为请求变动值，最终分值由服务端截断在 0–100；{@code reason} 必填，作为调整依据留痕。
 */
public record AdminCreditAdjustRequest(
        @NotNull @Min(-100) @Max(100) Integer delta,
        @NotBlank @Size(max = 200) String reason) {
}
