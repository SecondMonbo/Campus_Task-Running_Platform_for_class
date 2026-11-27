package edu.campus.taskplatform.credit;

import edu.campus.taskplatform.auth.CurrentUser;
import edu.campus.taskplatform.auth.CurrentUserService;
import edu.campus.taskplatform.common.ApiResponse;
import edu.campus.taskplatform.common.ErrorCode;
import edu.campus.taskplatform.common.TaskException;
import edu.campus.taskplatform.credit.dto.AdminCreditAdjustRequest;
import edu.campus.taskplatform.credit.dto.MyCreditDto;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端信用分复核调整接口。仅管理员可操作；调整记录写入“管理员复核调整”事件并追溯操作管理员。
 */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminCreditController {

    private final CreditScoreService creditScoreService;
    private final CurrentUserService currentUserService;

    public AdminCreditController(CreditScoreService creditScoreService,
                                 CurrentUserService currentUserService) {
        this.creditScoreService = creditScoreService;
        this.currentUserService = currentUserService;
    }

    @PostMapping("/{userId}/credit-adjustment")
    public ApiResponse<MyCreditDto> adjust(@PathVariable String userId,
                                           @RequestBody @jakarta.validation.Valid
                                           AdminCreditAdjustRequest request) {
        CurrentUser admin = currentUserService.requireAdmin();
        long targetUserId;
        try {
            targetUserId = Long.parseLong(userId);
        } catch (NumberFormatException e) {
            throw new TaskException(ErrorCode.VALIDATION_ERROR, "用户编号格式不正确");
        }
        creditScoreService.adminReviewAdjust(admin.userId(), targetUserId,
                request.delta(), request.reason());
        return ApiResponse.ok(creditScoreService.myCredit(targetUserId, 0, 10));
    }
}
