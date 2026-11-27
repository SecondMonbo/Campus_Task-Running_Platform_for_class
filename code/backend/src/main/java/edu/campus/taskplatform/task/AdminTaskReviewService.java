package edu.campus.taskplatform.task;

import edu.campus.taskplatform.accounting.AccountingService;
import edu.campus.taskplatform.accounting.InsufficientBalanceException;
import edu.campus.taskplatform.auth.CurrentUser;
import edu.campus.taskplatform.auth.CurrentUserService;
import edu.campus.taskplatform.common.ErrorCode;
import edu.campus.taskplatform.common.PageResult;
import edu.campus.taskplatform.common.TaskException;
import edu.campus.taskplatform.common.web.Pagination;
import edu.campus.taskplatform.notification.NotificationService;
import edu.campus.taskplatform.task.dto.TaskReviewRejectRequest;
import edu.campus.taskplatform.task.dto.TaskView;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 管理端发布复核队列：列出待复核任务，批准后公开，驳回后取消任务并解冻冻结报酬。
 * 操作一律在服务端重新读取最新任务状态；仅管理员可访问。
 */
@Service
public class AdminTaskReviewService {

    private static final Logger log = LoggerFactory.getLogger(AdminTaskReviewService.class);

    private final TaskRepository taskRepository;
    private final TaskOperationLogRepository operationLogRepository;
    private final AccountingService accounting;
    private final NotificationService notificationService;
    private final CurrentUserService currentUserService;

    public AdminTaskReviewService(TaskRepository taskRepository,
                                  TaskOperationLogRepository operationLogRepository,
                                  AccountingService accounting,
                                  NotificationService notificationService,
                                  CurrentUserService currentUserService) {
        this.taskRepository = taskRepository;
        this.operationLogRepository = operationLogRepository;
        this.accounting = accounting;
        this.notificationService = notificationService;
        this.currentUserService = currentUserService;
    }

    @Transactional(readOnly = true)
    public PageResult<TaskView> list(TaskReviewStatus status, int page, int size) {
        CurrentUser admin = currentUserService.requireAdmin();
        Pageable pageable = Pagination.of(page, size,
                Sort.by(Sort.Direction.DESC, "publishedAt", "taskId"));
        Page<Task> result = status == null
                ? taskRepository.findAll(pageable)
                : taskRepository.findByReviewStatus(status, pageable);
        List<TaskView> items = new ArrayList<>(result.getContent().size());
        for (Task task : result.getContent()) {
            items.add(TaskView.from(task));
        }
        return PageResult.of(items, page, size, result.getTotalElements());
    }

    @Transactional
    public TaskView approve(String taskId) {
        CurrentUser admin = currentUserService.requireAdmin();
        Task task = requirePendingReview(taskId);
        task.setReviewStatus(TaskReviewStatus.APPROVED);
        taskRepository.save(task);
        writeLog(taskId, admin.userId(), "REVIEW_APPROVE", "复核通过，任务公开");
        safeNotify(task.getPublisherId(), "任务复核通过",
                "你的任务「" + task.getTitle() + "」已通过管理员复核，现已公开展示。", taskId);
        return TaskView.from(task);
    }

    @Transactional
    public TaskView reject(String taskId, TaskReviewRejectRequest request) {
        CurrentUser admin = currentUserService.requireAdmin();
        Task task = requirePendingReview(taskId);
        String reason = request.reason().trim();
        task.setReviewStatus(TaskReviewStatus.REJECTED);
        task.setStatus(TaskStatus.CANCELLED);
        task.setCancelReason(reason);
        doUnfreeze(task.getPublisherId(), taskId, task.getReward());
        taskRepository.save(task);
        writeLog(taskId, admin.userId(), "REVIEW_REJECT", "复核驳回，任务取消，报酬=" + task.getReward() + " 已解冻退回");
        safeNotify(task.getPublisherId(), "任务复核未通过",
                "你的任务「" + task.getTitle() + "」复核未通过：" + reason + "，冻结报酬已退回。", taskId);
        return TaskView.from(task);
    }

    private Task requirePendingReview(String taskId) {
        Task task = taskRepository.findByIdForUpdate(taskId)
                .orElseThrow(() -> new TaskException(ErrorCode.RESOURCE_NOT_FOUND, "任务不存在"));
        if (task.getReviewStatus() != TaskReviewStatus.PENDING_REVIEW) {
            throw new TaskException(ErrorCode.DUPLICATE_ACTION, "该任务不在待复核状态，请刷新列表");
        }
        return task;
    }

    private void writeLog(String taskId, Long actorId, String action, String detail) {
        operationLogRepository.save(new TaskOperationLog(
                UUID.randomUUID().toString(), taskId, actorId, action, detail, java.time.Instant.now()));
    }

    private void safeNotify(Long userId, String title, String content, String taskId) {
        try {
            notificationService.notify(userId, title, content, taskId);
        } catch (Exception e) {
            log.warn("写入复核结果通知失败：recipient={}, task={}, reason={}", userId, taskId, e.getMessage());
        }
    }

    private void doUnfreeze(long userId, String taskId, long amount) {
        try {
            accounting.unfreeze(userId, taskId, amount);
        } catch (InsufficientBalanceException e) {
            throw new TaskException(ErrorCode.INSUFFICIENT_BALANCE, e.getMessage());
        }
    }
}
