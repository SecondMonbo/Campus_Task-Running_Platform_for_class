package edu.campus.taskplatform.task;

import edu.campus.taskplatform.common.ApiResponse;
import edu.campus.taskplatform.common.PageResult;
import edu.campus.taskplatform.task.dto.TaskReviewRejectRequest;
import edu.campus.taskplatform.task.dto.TaskView;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端发布复核队列接口；HTTP 层已限定 ADMIN 角色，服务层再次校验会话角色。 */
@RestController
@RequestMapping("/api/v1/admin/task-reviews")
public class AdminTaskReviewController {

    private final AdminTaskReviewService service;

    public AdminTaskReviewController(AdminTaskReviewService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<PageResult<TaskView>> list(
            @RequestParam(required = false) TaskReviewStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(service.list(status, page, size));
    }

    @PostMapping("/{taskId}/approve")
    public ApiResponse<TaskView> approve(@PathVariable String taskId) {
        return ApiResponse.ok(service.approve(taskId));
    }

    @PostMapping("/{taskId}/reject")
    public ApiResponse<TaskView> reject(@PathVariable String taskId,
                                        @Valid @RequestBody TaskReviewRejectRequest request) {
        return ApiResponse.ok(service.reject(taskId, request));
    }
}
