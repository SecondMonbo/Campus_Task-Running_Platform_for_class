package edu.campus.taskplatform.task;

import edu.campus.taskplatform.accounting.AccountingService;
import edu.campus.taskplatform.accounting.InsufficientBalanceException;
import edu.campus.taskplatform.auth.CurrentUser;
import edu.campus.taskplatform.common.ErrorCode;
import edu.campus.taskplatform.credit.CreditEventPublisher;
import edu.campus.taskplatform.credit.CreditEventType;
import edu.campus.taskplatform.credit.CreditScore;
import edu.campus.taskplatform.credit.CreditScoreService;
import edu.campus.taskplatform.dispute.cancellation.CancellationRequestRepository;
import edu.campus.taskplatform.dispute.cancellation.CancellationStatus;
import edu.campus.taskplatform.notification.NotificationService;
import edu.campus.taskplatform.common.PageResult;
import edu.campus.taskplatform.common.TaskException;
import edu.campus.taskplatform.task.dto.CreateReviewRequest;
import edu.campus.taskplatform.task.dto.TaskCreateRequest;
import edu.campus.taskplatform.task.dto.TaskUpdateRequest;
import edu.campus.taskplatform.task.dto.TaskView;
import edu.campus.taskplatform.task.dto.WithdrawalRequest;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 任务业务服务：发布、查询、修改、撤回、接单、送达、确认完成、评价。
 *
 * <p>核心规则（需求 3.3.2.3 / API约定 §6）：</p>
 * <ul>
 *   <li>写操作一律重新读取数据库最新状态再校验，不信任前端缓存状态；</li>
 *   <li>状态+账务+流水+日志必须在同一事务中提交或回滚；</li>
 *   <li>重复请求幂等：接单、送达、确认完成状态只前进一次、账务只变动一次；</li>
 *   <li>接单用悲观锁保证并发下同一任务只有一个接单请求成功。</li>
 * </ul>
 *
 * <p>操作者身份由控制器从登录会话解析后传入，服务端不信任请求体中的 userId。</p>
 */
@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);

    private final TaskRepository taskRepository;
    private final TaskOperationLogRepository operationLogRepository;
    private final TaskReviewRepository reviewRepository;
    private final AccountingService accounting;
    private final NotificationService notificationService;
    private final CreditScoreService creditScoreService;
    private final CreditEventPublisher creditEvents;
    private final CancellationRequestRepository cancellationRequestRepository;

    public TaskService(TaskRepository taskRepository,
                       TaskOperationLogRepository operationLogRepository,
                       TaskReviewRepository reviewRepository,
                       AccountingService accounting,
                       NotificationService notificationService,
                       CreditScoreService creditScoreService,
                       CreditEventPublisher creditEvents,
                       CancellationRequestRepository cancellationRequestRepository) {
        this.taskRepository = taskRepository;
        this.operationLogRepository = operationLogRepository;
        this.reviewRepository = reviewRepository;
        this.accounting = accounting;
        this.notificationService = notificationService;
        this.creditScoreService = creditScoreService;
        this.creditEvents = creditEvents;
        this.cancellationRequestRepository = cancellationRequestRepository;
    }

    // ---------------------------------------------------------------
    // 发布
    // ---------------------------------------------------------------

    /**
     * 发布任务：创建任务（状态=待接单）+ 冻结报酬 + 发布日志，同一事务。
     */
    @Transactional
    public TaskView createTask(CurrentUser publisher, TaskCreateRequest req) {
        Instant now = Instant.now();
        String taskId = UUID.randomUUID().toString();

        // 冻结报酬；余额不足时整体失败，不创建任务（T1）
        doFreeze(publisher.userId(), taskId, req.getReward());
        Task task = new Task(taskId, publisher.userId(), req.getTitle(), req.getDescription(),
                req.getReward(), req.getDeadline(), req.getPickupLocation(),
                req.getDeliveryLocation(), now);
        boolean restricted = creditScoreService.isRestricted(publisher.userId());
        task.setPublicationReviewStatus(restricted
                ? PublicationReviewStatus.PENDING_REVIEW
                : PublicationReviewStatus.NOT_REQUIRED);
        taskRepository.save(task);
        writeLog(taskId, publisher.userId(), "PUBLISH", restricted
                ? "发布任务，报酬=" + req.getReward() + " 已冻结，等待管理员发布复核"
                : "发布任务，报酬=" + req.getReward() + " 已冻结");
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 查询
    // ---------------------------------------------------------------

    /**
     * 浏览任务：可选按状态、标题/地点关键字筛选，分页；空列表返回空 items。
     */
    public PageResult<TaskView> listTasks(TaskStatus status, String keyword, int page, int size) {
        // 排序在 Specification 中完成：预警档发布者的任务排在非预警档之后。
        Pageable pageable = PageRequest.of(page, size);
        Page<Task> result = taskRepository.findAll(browseSpec(status, keyword), pageable);
        return PageResult.of(toViews(result.getContent()), page, size, result.getTotalElements());
    }

    /**
     * 任务详情。待发布复核的任务仅发布者与管理员可见。
     */
    public TaskView getTask(CurrentUser viewer, String taskId) {
        Task task = requireTask(taskId);
        if (!task.getPublicationReviewStatus().isPubliclyVisible()
                && !task.getPublisherId().equals(viewer.userId()) && !viewer.isAdmin()) {
            throw new TaskException(ErrorCode.RESOURCE_NOT_FOUND, "任务不存在");
        }
        return TaskView.from(task);
    }

    /** 内部/测试使用的无可见性过滤查询。 */
    public TaskView getTask(String taskId) {
        return TaskView.from(requireTask(taskId));
    }

    /**
     * 查询本人发布或接取的任务（as=publisher | as=runner），可选按状态筛选。
     */
    public PageResult<TaskView> listMyTasks(CurrentUser user, String as, TaskStatus status, int page, int size) {
        Pageable pageable = pageRequest(page, size);
        Page<Task> result;
        if ("publisher".equals(as)) {
            result = status == null
                    ? taskRepository.findByPublisherId(user.userId(), pageable)
                    : taskRepository.findByPublisherIdAndStatus(user.userId(), status, pageable);
        } else if ("runner".equals(as)) {
            result = status == null
                    ? taskRepository.findByRunnerId(user.userId(), pageable)
                    : taskRepository.findByRunnerIdAndStatus(user.userId(), status, pageable);
        } else {
            throw new TaskException(ErrorCode.VALIDATION_ERROR, "as 参数只能是 publisher 或 runner");
        }
        return PageResult.of(toViews(result.getContent()), page, size, result.getTotalElements());
    }

    // ---------------------------------------------------------------
    // 修改（仅待接单）
    // ---------------------------------------------------------------

    /**
     * 修改待接单任务：仅发布者可改本人任务；报酬变动按差额追加冻结或解冻。
     */
    @Transactional
    public TaskView updateTask(CurrentUser publisher, String taskId, TaskUpdateRequest req) {
        if (req.isEmpty()) {
            throw new TaskException(ErrorCode.VALIDATION_ERROR, "至少提供一个待修改字段");
        }
        Task task = requireTask(taskId);
        requireOwner(publisher, task);
        if (task.getStatus() != TaskStatus.WAITING_FOR_TAKER) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务已被接单或不在待接单状态，不可修改");
        }

        if (req.getTitle() != null) {
            task.setTitle(req.getTitle());
        }
        if (req.getDescription() != null) {
            task.setDescription(req.getDescription());
        }
        if (req.getDeadline() != null) {
            if (req.getDeadline().isBefore(Instant.now())) {
                throw new TaskException(ErrorCode.VALIDATION_ERROR, "截止时间必须晚于当前时间");
            }
            task.setDeadline(req.getDeadline());
        }
        if (req.getPickupLocation() != null) {
            task.setPickupLocation(req.getPickupLocation());
        }
        if (req.getDeliveryLocation() != null) {
            task.setDeliveryLocation(req.getDeliveryLocation());
        }
        if (req.getReward() != null && req.getReward() != task.getReward()) {
            long delta = req.getReward() - task.getReward();
            // 报酬增加补冻结、减少按差额解冻；余额不足则拒绝修改（整体回滚）
            doAdjustFrozen(publisher.userId(), taskId, delta);
            task.setReward(req.getReward());
        }

        taskRepository.save(task);
        writeLog(taskId, publisher.userId(), "UPDATE", "修改任务");
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 撤回（仅待接单，全额解冻）
    // ---------------------------------------------------------------

    /**
     * 撤回待接单任务：状态置为已取消 + 全额解冻暂存报酬 + 退款日志，同一事务。
     */
    @Transactional
    public TaskView withdrawTask(CurrentUser publisher, String taskId, WithdrawalRequest req) {
        Task task = requireTask(taskId);
        requireOwner(publisher, task);
        if (task.getStatus() != TaskStatus.WAITING_FOR_TAKER) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务已被接单，不可撤回");
        }
        task.setStatus(TaskStatus.CANCELLED);
        task.setCancelReason(req.getReason());
        doUnfreeze(publisher.userId(), taskId, task.getReward());
        taskRepository.save(task);
        writeLog(taskId, publisher.userId(), "WITHDRAW", "撤回任务，报酬=" + task.getReward() + " 已解冻退回");
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 接单（并发安全）
    // ---------------------------------------------------------------

    /**
     * 接单：非发布者本人、状态=待接单、未过截止；悲观锁保证并发下只有一个成功。
     */
    @Transactional
    public TaskView acceptTask(CurrentUser runner, String taskId) {
        Task task = taskRepository.findByIdForUpdate(taskId)
                .orElseThrow(() -> new TaskException(ErrorCode.RESOURCE_NOT_FOUND, "任务不存在"));
        if (creditScoreService.isRestricted(runner.userId())) {
            throw new TaskException(ErrorCode.FORBIDDEN,
                    "信用分处于受限状态，不能接取普通任务；恢复至 75 分后自动解除限制");
        }
        if (!task.getPublicationReviewStatus().isPubliclyVisible()) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务尚未通过发布复核，暂不可接取");
        }
        if (task.getPublisherId().equals(runner.userId())) {
            throw new TaskException(ErrorCode.FORBIDDEN, "发布者不能接取自己发布的任务");
        }
        if (task.getStatus() != TaskStatus.WAITING_FOR_TAKER) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务已被他人接取或不在待接单状态");
        }
        if (task.getDeadline().isBefore(Instant.now())) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务已过截止时间，不可接单");
        }
        task.setRunnerId(runner.userId());
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setAcceptedAt(Instant.now());
        taskRepository.save(task);
        writeLog(taskId, runner.userId(), "ACCEPT", "接单");
        safeNotify(task.getPublisherId(), "任务被接取",
                "你的任务「" + task.getTitle() + "」已被接取，请留意进度。", taskId);
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 送达（进行中 → 待验收）
    // ---------------------------------------------------------------

    /**
     * 确认送达：仅任务跑腿员本人可操作；进行中 → 待验收，记录首次送达时间。
     */
    @Transactional
    public TaskView deliverTask(CurrentUser runner, String taskId) {
        Task task = requireTask(taskId);
        if (task.getRunnerId() == null || !task.getRunnerId().equals(runner.userId())) {
            throw new TaskException(ErrorCode.FORBIDDEN, "仅任务跑腿员可确认送达");
        }
        if (task.getStatus() != TaskStatus.IN_PROGRESS) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "该任务当前不可确认送达");
        }
        requireNoPendingCancellationArbitration(task, "确认送达");
        task.setStatus(TaskStatus.WAITING_FOR_ACCEPTANCE);
        task.setDeliveredAt(Instant.now());
        taskRepository.save(task);
        writeLog(taskId, runner.userId(), "DELIVER", "确认送达");
        // 信用分：送达时间晚于截止 24 小时记 -5；截止后 24 小时内不加不扣（按任务 ID 幂等）。
        publishOvertimeDeliveryEvent(task);
        safeNotify(task.getPublisherId(), "任务已送达",
                "「" + task.getTitle() + "」已确认送达，请及时验收。", taskId);
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 确认完成（待验收 → 已完成 + 结算，幂等）
    // ---------------------------------------------------------------

    /**
     * 确认完成：仅发布者本人；待验收 → 已完成，同事务结算给跑腿员。
     * 已完成任务重复确认返回 409，不重复结算、不生成重复流水（幂等）。
     */
    @Transactional
    public TaskView completeTask(CurrentUser publisher, String taskId) {
        Task task = requireTask(taskId);
        requireOwner(publisher, task);
        if (task.getStatus() == TaskStatus.COMPLETED) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "任务已完成，不能重复确认");
        }
        if (task.getStatus() != TaskStatus.WAITING_FOR_ACCEPTANCE) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "该任务当前不可确认完成");
        }
        requireNoPendingCancellationArbitration(task, "确认完成");
        Long runnerId = task.getRunnerId();
        long reward = task.getReward();
        task.setStatus(TaskStatus.COMPLETED);
        task.setCompletedAt(Instant.now());
        doSettle(taskId, publisher.userId(), runnerId, reward);
        taskRepository.save(task);
        writeLog(taskId, publisher.userId(), "COMPLETE", "确认完成，报酬=" + reward + " 结算给跑腿员");
        // 信用分：截止前送达 +1；截止后 24 小时内只累计连续履约；超时 24 小时以上 -5。
        // 均按任务 ID 幂等，与送达时的超时事件共用唯一键。
        publishCompletionCreditEvent(task, runnerId);
        safeNotify(runnerId, "任务已完成",
                "「" + task.getTitle() + "」已完成，报酬 " + reward + " 虚拟币已结算到你的钱包。", taskId);
        return TaskView.from(task);
    }

    // ---------------------------------------------------------------
    // 评价（已完成任务，一条任务一次）
    // ---------------------------------------------------------------

    /**
     * 发布者评价跑腿员：仅已完成任务、仅发布者、每条任务只能评价一次。
     */
    @Transactional
    public TaskReview createReview(CurrentUser publisher, String taskId, CreateReviewRequest req) {
        Task task = requireTaskForUpdate(taskId);
        requireOwner(publisher, task);
        if (task.getStatus() != TaskStatus.COMPLETED) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT, "仅已完成任务可评价");
        }
        if (reviewRepository.existsByTaskIdAndReviewerId(taskId, publisher.userId())) {
            throw new TaskException(ErrorCode.DUPLICATE_ACTION, "该任务已被本人评价过");
        }
        Instant now = Instant.now();
        // 先锁定跑腿员的信用分行，把“30 天窗口判定 + 记分”串到同一把用户锁下：
        // 并发评价在锁上排队，后提交者能看到先提交的评价，不会都判定为窗口内首次低星。
        creditScoreService.acquireAccountLock(task.getRunnerId());
        int score = req.getScore();
        // 信用分规则：同一发布者对同一跑腿员滚动 30 天内只有第一次低星评价扣分；
        // 需在保存本次评价前统计窗口内已有的低星评价数量。
        boolean firstLowStar = reviewRepository
                .countByReviewerIdAndRevieweeIdAndScoreLessThanEqualAndCreatedAtAfter(
                        publisher.userId(), task.getRunnerId(), 2,
                        now.minus(CreditScoreService.LOW_STAR_WINDOW)) == 0;
        CreditEventType eventType;
        int delta;
        String reason;
        if (score == 5) {
            eventType = CreditEventType.REVIEW_5_STAR;
            delta = 2;
            reason = "收到 5 星评价";
        }
        else if (score >= 3) {
            eventType = CreditEventType.REVIEW_NEUTRAL;
            delta = 0;
            reason = "收到 " + score + " 星评价";
        }
        else {
            eventType = CreditEventType.REVIEW_LOW_STAR;
            delta = firstLowStar ? -3 : 0;
            reason = firstLowStar
                    ? "收到 " + score + " 星评价（30 天内首次低星评价）"
                    : "收到 " + score + " 星评价（30 天内已扣过低星评价分）";
        }
        TaskReview review = new TaskReview(UUID.randomUUID().toString(), taskId,
                publisher.userId(), task.getRunnerId(), score, req.getContent(), now);
        reviewRepository.save(review);
        writeLog(taskId, publisher.userId(), "REVIEW", "提交评价");
        // 业务事务只写 outbox；提交后消费一次，失败保留重试。以评价 ID 幂等。
        creditEvents.publish(task.getRunnerId(), eventType, review.getReviewId(), delta, reason);
        safeNotify(task.getRunnerId(), "收到新的评价",
                "你的任务「" + task.getTitle() + "」收到发布者评价，评分 " + req.getScore() + " 星。", taskId);
        return review;
    }

    // ---------------------------------------------------------------
    // 私有辅助
    // ---------------------------------------------------------------

    private Task requireTask(String taskId) {
        return taskRepository.findById(taskId)
                .orElseThrow(() -> new TaskException(ErrorCode.RESOURCE_NOT_FOUND, "任务不存在"));
    }

    private Task requireTaskForUpdate(String taskId) {
        return taskRepository.findByIdForUpdate(taskId)
                .orElseThrow(() -> new TaskException(ErrorCode.RESOURCE_NOT_FOUND, "任务不存在"));
    }

    private void requireOwner(CurrentUser actor, Task task) {
        if (!task.getPublisherId().equals(actor.userId())) {
            throw new TaskException(ErrorCode.FORBIDDEN, "无权操作该任务");
        }
    }

    /** 取消申请被拒绝、等待管理员裁决期间，暂停送达与验收，避免提前结算。 */
    private void requireNoPendingCancellationArbitration(Task task, String operation) {
        if (cancellationRequestRepository.existsByTaskIdAndStatusIn(task.getTaskId(),
                List.of(CancellationStatus.PENDING_ADMIN))) {
            throw new TaskException(ErrorCode.TASK_STATE_CONFLICT,
                    "取消申请待管理员裁决，任务暂不可" + operation);
        }
    }

    /**
     * 任务完成时记录信用分事件：按时 +1；超过截止 24 小时 -5；中间窗口只累计连续履约。
     * 每任务最多一条完成事件，事件按任务 ID 幂等。
     */
    private void publishCompletionCreditEvent(Task task, Long runnerId) {
        Instant deliveredAt = task.getDeliveredAt();
        CreditEventType eventType;
        int delta;
        String reason;
        if (deliveredAt == null) {
            eventType = CreditEventType.COMPLETION_IN_GRACE;
            delta = 0;
            reason = "任务完成（缺少送达时间，不计按时或超时）";
        }
        else if (!deliveredAt.isAfter(task.getDeadline())) {
            eventType = CreditEventType.ON_TIME_COMPLETION;
            delta = 1;
            reason = "按时完成任务";
        }
        else if (isOvertime(task)) {
            eventType = CreditEventType.OVERTIME_DELIVERY;
            delta = -5;
            reason = "超过截止时间 24 小时送达";
        }
        else {
            eventType = CreditEventType.COMPLETION_IN_GRACE;
            delta = 0;
            reason = "任务完成（截止后 24 小时内送达）";
        }
        creditEvents.publish(runnerId, eventType, task.getTaskId(), delta, reason);
    }

    /** 送达即超时 24 小时：立即写 -5 事件；确认完成时再写一次会按 (类型, 任务 ID) 幂等忽略。 */
    private void publishOvertimeDeliveryEvent(Task task) {
        if (task.getRunnerId() == null || !isOvertime(task)) {
            return;
        }
        creditEvents.publish(task.getRunnerId(), CreditEventType.OVERTIME_DELIVERY,
                task.getTaskId(), -5, "超过截止时间 24 小时送达");
    }

    private static boolean isOvertime(Task task) {
        return task.getDeliveredAt() != null
                && task.getDeliveredAt().isAfter(task.getDeadline().plus(Duration.ofHours(24)));
    }

    private void writeLog(String taskId, Long actorId, String action, String detail) {
        operationLogRepository.save(new TaskOperationLog(
                UUID.randomUUID().toString(), taskId, actorId, action, detail, Instant.now()));
    }

    // 通知写入失败不回滚任务主流程：通知为独立事务，异常在此兜底并记录日志。
    private void safeNotify(Long userId, String title, String content, String taskId) {
        try {
            notificationService.notify(userId, title, content, taskId);
        } catch (Exception e) {
            log.warn("写入通知失败：recipient={}, task={}, reason={}", userId, taskId, e.getMessage());
        }
    }

    // 账务调用统一包装：把账务实现的余额不足异常转成服务层稳定的 TaskException。
    private void doFreeze(long userId, String taskId, long amount) {
        try {
            accounting.freeze(userId, taskId, amount);
        } catch (InsufficientBalanceException e) {
            throw new TaskException(ErrorCode.INSUFFICIENT_BALANCE, e.getMessage());
        }
    }

    private void doUnfreeze(long userId, String taskId, long amount) {
        try {
            accounting.unfreeze(userId, taskId, amount);
        } catch (InsufficientBalanceException e) {
            throw new TaskException(ErrorCode.INSUFFICIENT_BALANCE, e.getMessage());
        }
    }

    private void doAdjustFrozen(long userId, String taskId, long delta) {
        try {
            accounting.adjustFrozen(userId, taskId, delta);
        } catch (InsufficientBalanceException e) {
            throw new TaskException(ErrorCode.INSUFFICIENT_BALANCE, e.getMessage());
        }
    }

    private void doSettle(String taskId, long publisherId, long runnerId, long amount) {
        try {
            accounting.settle(taskId, publisherId, runnerId, amount);
        } catch (InsufficientBalanceException e) {
            throw new TaskException(ErrorCode.INSUFFICIENT_BALANCE, e.getMessage());
        }
    }

    private Pageable pageRequest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "publishedAt", "taskId"));
    }

    private List<TaskView> toViews(List<Task> tasks) {
        List<TaskView> views = new ArrayList<>(tasks.size());
        for (Task task : tasks) {
            views.add(TaskView.from(task));
        }
        return views;
    }

    private Specification<Task> browseSpec(TaskStatus status, String keyword) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            // 待复核/已驳回的任务不进入公开待接单列表。
            predicates.add(root.get("publicationReviewStatus")
                    .in(PublicationReviewStatus.NOT_REQUIRED, PublicationReviewStatus.APPROVED));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (StringUtils.hasText(keyword)) {
                String like = "%" + keyword.toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("title")), like),
                        cb.like(cb.lower(root.get("pickupLocation")), like),
                        cb.like(cb.lower(root.get("deliveryLocation")), like)));
            }
            if (query != null) {
                // 预警档（60–74）发布者的任务排在非预警档之后；信用分以 credit_score 表为准。
                Subquery<Integer> warningPublisher = query.subquery(Integer.class);
                Root<CreditScore> credit = warningPublisher.from(CreditScore.class);
                warningPublisher.select(cb.literal(1)).where(
                        cb.equal(credit.get("userId"), root.get("publisherId")),
                        cb.between(credit.get("score"), 60, 74));
                Expression<Integer> warningTier = cb.<Integer>selectCase()
                        .when(cb.exists(warningPublisher), 1)
                        .otherwise(0);
                query.orderBy(
                        cb.asc(warningTier),
                        cb.desc(root.get("publishedAt")),
                        cb.desc(root.get("taskId")));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
