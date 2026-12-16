package edu.campus.taskplatform.task;

import edu.campus.taskplatform.accounting.AccountingService;
import edu.campus.taskplatform.accounting.WalletAccount;
import edu.campus.taskplatform.accounting.WalletAccountRepository;
import edu.campus.taskplatform.accounting.WalletTransactionRepository;
import edu.campus.taskplatform.auth.AppUser;
import edu.campus.taskplatform.auth.AppUserRepository;
import edu.campus.taskplatform.auth.CurrentUser;
import edu.campus.taskplatform.common.ErrorCode;
import edu.campus.taskplatform.common.PageResult;
import edu.campus.taskplatform.common.TaskException;
import edu.campus.taskplatform.credit.CreditEventRepository;
import edu.campus.taskplatform.credit.CreditEventType;
import edu.campus.taskplatform.credit.CreditScoreRecord;
import edu.campus.taskplatform.credit.CreditScoreRecordRepository;
import edu.campus.taskplatform.credit.CreditScoreRepository;
import edu.campus.taskplatform.credit.CreditScoreService;
import edu.campus.taskplatform.dispute.cancellation.CancellationRequestEntity;
import edu.campus.taskplatform.dispute.cancellation.CancellationRequestRepository;
import edu.campus.taskplatform.dispute.cancellation.CancellationRuling;
import edu.campus.taskplatform.dispute.cancellation.ResponsibleParty;
import edu.campus.taskplatform.task.dto.CreateReviewRequest;
import edu.campus.taskplatform.task.dto.TaskCreateRequest;
import edu.campus.taskplatform.task.dto.TaskReviewView;
import edu.campus.taskplatform.task.dto.TaskUpdateRequest;
import edu.campus.taskplatform.task.dto.TaskView;
import edu.campus.taskplatform.task.dto.WithdrawalRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 任务服务集成测试：以需求 3.3.2.3 的系统测试要点为蓝本，
 * 覆盖合法迁移（T1-T8）、非法迁移（T9-T14）、并发（T15）与幂等（T18）的关键场景。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "credit.events.auto-process=true",
        "credit.events.retry-enabled=false"
})
class TaskServiceIntegrationTest {

    @Autowired
    TaskService taskService;

    @Autowired
    AccountingService accounting;

    @Autowired
    WalletAccountRepository walletAccountRepository;

    @Autowired
    WalletTransactionRepository walletTransactionRepository;

    @Autowired
    TaskRepository taskRepository;

    @Autowired
    TaskOperationLogRepository operationLogRepository;

    @Autowired
    TaskReviewRepository reviewRepository;

    @Autowired
    AppUserRepository userRepository;

    @Autowired
    CreditScoreService creditScoreService;

    @Autowired
    CreditScoreRecordRepository creditRecordRepository;

    @Autowired
    CreditScoreRepository creditScoreRepository;

    @Autowired
    CreditEventRepository creditEventRepository;

    @Autowired
    CancellationRequestRepository cancellationRequestRepository;

    private CurrentUser publisher;
    private CurrentUser runner;

    @BeforeEach
    void setUp() {
        cancellationRequestRepository.deleteAll();
        creditEventRepository.deleteAll();
        creditRecordRepository.deleteAll();
        creditScoreRepository.deleteAll();
        reviewRepository.deleteAll();
        operationLogRepository.deleteAll();
        taskRepository.deleteAll();
        walletTransactionRepository.deleteAll();
        walletAccountRepository.deleteAll();

        publisher = new CurrentUser(1L, "USER");
        runner = new CurrentUser(2L, "USER");
        walletAccountRepository.save(new WalletAccount(publisher.userId(), 5000, 0));
        walletAccountRepository.save(new WalletAccount(runner.userId(), 5000, 0));
    }

    // ---------------- 合法迁移 ----------------

    @Test
    void T1_publish_freezes_reward_and_creates_waiting_task() {
        TaskView created = publish("代取资料", 30);
        assertEquals(TaskStatus.WAITING_FOR_TAKER, created.getStatus());
        assertEquals(30, created.getReward());
        assertEquals(5000 - 30, accounting.getAvailableBalance(publisher.userId()));
        assertEquals(30, accounting.getFrozenBalance(publisher.userId()));
    }

    @Test
    void T2_accept_binds_runner_and_advances_to_in_progress() {
        TaskView created = publish("代取资料", 30);
        TaskView accepted = taskService.acceptTask(runner, created.getTaskId());
        assertEquals(TaskStatus.IN_PROGRESS, accepted.getStatus());
        assertEquals(runner.userId(), Long.valueOf(accepted.getRunnerId()));
    }

    @Test
    void T3_deliver_advances_to_waiting_acceptance_and_records_time() {
        String taskId = publishedAndAccepted();
        taskService.acceptTask(runner, taskId);
        TaskView delivered = taskService.deliverTask(runner, taskId);
        assertEquals(TaskStatus.WAITING_FOR_ACCEPTANCE, delivered.getStatus());
        // 报酬继续暂存，不因送达入账：跑腿员仍是初始 5000
        assertEquals(30, accounting.getFrozenBalance(publisher.userId()));
        assertEquals(5000, accounting.getAvailableBalance(runner.userId()));
    }

    @Test
    void T4_complete_settles_reward_to_runner() {
        String taskId = deliveredTask();
        TaskView completed = taskService.completeTask(publisher, taskId);
        assertEquals(TaskStatus.COMPLETED, completed.getStatus());
        // 发布者冻结清零（30 转出），跑腿员入账 30（跑腿员初始 5000）
        assertEquals(0, accounting.getFrozenBalance(publisher.userId()));
        assertEquals(5030, accounting.getAvailableBalance(runner.userId()));
    }

    @Test
    void T5_withdraw_cancels_and_full_refund() {
        TaskView created = publish("代取资料", 30);
        TaskView withdrawn = taskService.withdrawTask(publisher, created.getTaskId(), reason("不发布了"));
        assertEquals(TaskStatus.CANCELLED, withdrawn.getStatus());
        assertEquals(5000, accounting.getAvailableBalance(publisher.userId()));
        assertEquals(0, accounting.getFrozenBalance(publisher.userId()));
    }

    @Test
    void T6_update_increases_freeze_and_stays_waiting() {
        TaskView created = publish("代取资料", 30);
        TaskUpdateRequest req = new TaskUpdateRequest();
        req.setReward(50);
        TaskView updated = taskService.updateTask(publisher, created.getTaskId(), req);
        assertEquals(50, updated.getReward());
        assertEquals(TaskStatus.WAITING_FOR_TAKER, updated.getStatus());
        assertEquals(5000 - 50, accounting.getAvailableBalance(publisher.userId()));
        assertEquals(50, accounting.getFrozenBalance(publisher.userId()));
    }

    @Test
    void T6b_update_decreases_reward_unfreezes_delta() {
        TaskView created = publish("代取资料", 30);
        TaskUpdateRequest req = new TaskUpdateRequest();
        req.setReward(20);
        taskService.updateTask(publisher, created.getTaskId(), req);
        assertEquals(5000 - 20, accounting.getAvailableBalance(publisher.userId()));
        assertEquals(20, accounting.getFrozenBalance(publisher.userId()));
    }

    // ---------------- 非法迁移 / 越权 / 终态保护 ----------------

    @Test
    void T9_cannot_deliver_before_accept() {
        TaskView created = publish("代取资料", 30);
        assertThrows(TaskException.class, () -> taskService.deliverTask(runner, created.getTaskId()));
    }

    @Test
    void T10_cannot_complete_before_accept() {
        TaskView created = publish("代取资料", 30);
        assertThrows(TaskException.class, () -> taskService.completeTask(publisher, created.getTaskId()));
    }

    @Test
    void T11_completed_task_cannot_reopen() {
        String taskId = completedTask();
        assertThrows(TaskException.class, () -> taskService.acceptTask(runner, taskId));
        assertThrows(TaskException.class, () -> taskService.deliverTask(runner, taskId));
        assertThrows(TaskException.class, () -> taskService.completeTask(publisher, taskId));
    }

    @Test
    void T13_non_runner_cannot_deliver() {
        String taskId = publishedAndAccepted();
        CurrentUser stranger = new CurrentUser(99L, "USER");
        assertThrows(TaskException.class, () -> taskService.deliverTask(stranger, taskId));
    }

    @Test
    void T13b_non_publisher_cannot_complete() {
        String taskId = deliveredTask();
        CurrentUser stranger = new CurrentUser(99L, "USER");
        assertThrows(TaskException.class, () -> taskService.completeTask(stranger, taskId));
    }

    @Test
    void T13c_publisher_cannot_accept_own_task() {
        TaskView created = publish("代取资料", 30);
        assertThrows(TaskException.class, () -> taskService.acceptTask(publisher, created.getTaskId()));
    }

    // ---------------- 幂等 / 重复 ----------------

    @Test
    void T18_cannot_accept_twice() {
        String taskId = publishedAndAccepted();
        taskService.acceptTask(runner, taskId); // 第一次成功
        assertThrows(TaskException.class, () -> taskService.acceptTask(runner, taskId)); // 第二次拒绝
        assertEquals(1, taskRepository.findByRunnerId(runner.userId(), org.springframework.data.domain.Pageable.unpaged()).getTotalElements());
    }

    @Test
    void T18b_cannot_complete_twice_no_double_settle() {
        String taskId = completedTask();
        assertThrows(TaskException.class, () -> taskService.completeTask(publisher, taskId));
        assertEquals(5030, accounting.getAvailableBalance(runner.userId())); // 只入账一次
        assertEquals(0, accounting.getFrozenBalance(publisher.userId()));
    }

    @Test
    void T18c_update_only_in_waiting() {
        String taskId = deliveredTask();
        TaskUpdateRequest req = new TaskUpdateRequest();
        req.setTitle("改标题");
        assertThrows(TaskException.class, () -> taskService.updateTask(publisher, taskId, req));
    }

    // ---------------- 账务 / 权限 ----------------

    @Test
    void insufficient_balance_on_publish_rejected() {
        walletTransactionRepository.deleteAll();
        walletAccountRepository.deleteAll();
        walletAccountRepository.save(new WalletAccount(publisher.userId(), 5, 0)); // 可用只有 5，报酬 100 不够
        assertThrows(TaskException.class, () -> taskService.createTask(publisher, request("太贵", 100)));
        // 失败时不创建任务（T1 失败流）
        assertEquals(0, taskRepository.count());
    }

    @Test
    void update_reward_beyond_balance_rejected() {
        TaskView created = publish("代取资料", 30);
        TaskUpdateRequest req = new TaskUpdateRequest();
        req.setReward(9000); // 差额远超可用余额，应拒绝
        assertThrows(TaskException.class, () -> taskService.updateTask(publisher, created.getTaskId(), req));
        // 字段与金额不变
        TaskView unchanged = taskService.getTask(created.getTaskId());
        assertEquals(30, unchanged.getReward());
        assertEquals(5000 - 30, accounting.getAvailableBalance(publisher.userId()));
    }

    @Test
    void task_not_found_returns_404_error() {
        TaskException ex = assertThrows(TaskException.class, () -> taskService.getTask("nope"));
        assertEquals(edu.campus.taskplatform.common.ErrorCode.RESOURCE_NOT_FOUND, ex.getErrorCode());
    }

    // ---------------- 查询 ----------------

    @Test
    void list_my_publisher_and_runner_tasks() {
        String taskId = deliveredTask();
        PageResult<TaskView> mineAsPublisher = taskService.listMyTasks(publisher, "publisher", null, 0, 10);
        PageResult<TaskView> mineAsRunner = taskService.listMyTasks(runner, "runner", null, 0, 10);
        assertEquals(1, mineAsPublisher.getTotal());
        assertEquals(1, mineAsRunner.getTotal());
        assertEquals(taskId, mineAsPublisher.getItems().get(0).getTaskId());
        assertEquals(taskId, mineAsRunner.getItems().get(0).getTaskId());
    }

    @Test
    void browse_filters_by_status_and_keyword() {
        publishTo("代取资料到宿舍", 30, "宿舍区");
        publishTo("取快递到教学楼", 20, "图书馆");
        PageResult<TaskView> waiting = taskService.listTasks(TaskStatus.WAITING_FOR_TAKER, null, 0, 10);
        assertEquals(2, waiting.getTotal());
        PageResult<TaskView> byKeyword = taskService.listTasks(null, "宿舍", 0, 10);
        assertEquals(1, byKeyword.getTotal());
    }

    // ---------------- 评价 ----------------

    @Test
    void review_after_complete_and_once_only() {
        String taskId = completedTask();
        CreateReviewRequest req = new CreateReviewRequest();
        req.setScore(5);
        req.setContent("很好");
        TaskReview review = taskService.createReview(publisher, taskId, req);
        assertNotNull(review.getReviewId());
        TaskReviewView view = TaskReviewView.from(review);
        assertEquals("1", view.getReviewerId());
        assertEquals("2", view.getRevieweeId());
        assertThrows(TaskException.class, () -> taskService.createReview(publisher, taskId, req));
    }

    @Test
    void concurrent_duplicate_reviews_return_one_success_and_one_conflict() throws Exception {
        String taskId = completedTask();
        CreateReviewRequest req = new CreateReviewRequest();
        req.setScore(5);
        req.setContent("很好");

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                outcomes.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        taskService.createReview(publisher, taskId, req);
                        return true;
                    } catch (TaskException conflict) {
                        if (conflict.getErrorCode() != ErrorCode.DUPLICATE_ACTION) {
                            throw conflict;
                        }
                        return false;
                    }
                }));
            }
            ready.await();
            go.countDown();
            int successes = 0;
            int conflicts = 0;
            for (Future<Boolean> outcome : outcomes) {
                if (outcome.get()) {
                    successes++;
                } else {
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
            assertEquals(1, reviewRepository.count());
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------- 信用分并发与时间窗口 ----------------

    @Test
    void concurrentCreditEventsForSameRunnerDoNotLoseUpdate() throws Exception {
        Pair pair = newPair();
        long runnerId = pair.runner().getUserId();
        assertEquals(80, creditScoreService.scoreOf(runnerId));

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final String source = "concurrent-on-time-" + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    creditScoreService.applyEvent(runnerId, CreditEventType.ON_TIME_COMPLETION,
                            source, 1, "并发按时完成");
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<Void> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        // 两条不同事件都应落账：没有发生旧分覆盖导致的丢更新。
        assertEquals(82, creditScoreService.scoreOf(runnerId));
        List<CreditScoreRecord> records = creditRecordRepository
                .findByUserId(runnerId, PageRequest.of(0, 20)).getContent();
        assertEquals(3, records.size());
    }

    @Test
    void concurrentDuplicateEventIsIdempotentAndDoesNotBreakOuterTransaction() throws Exception {
        Pair pair = newPair();
        long runnerId = pair.runner().getUserId();
        String duplicateSource = "concurrent-duplicate-task";
        // 预热信用分账户，并发测试只聚焦同一事件的幂等处理。
        assertEquals(80, creditScoreService.scoreOf(runnerId));

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    creditScoreService.applyEvent(runnerId, CreditEventType.ON_TIME_COMPLETION,
                            duplicateSource, 1, "并发重复事件");
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<Void> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        // 同一事件并发重试只记一次，分值只 +1，且没有抛唯一约束冲突打断外层事务。
        assertEquals(81, creditScoreService.scoreOf(runnerId));
        List<CreditScoreRecord> records = creditRecordRepository
                .findByUserId(runnerId, PageRequest.of(0, 20)).getContent();
        assertEquals(2, records.size());
    }

    @Test
    void concurrentLowStarReviewsDeductOnlyFirstWithinWindow() throws Exception {
        Pair pair = newPair();
        String task1 = completedTaskBetween(pair.publisherUser(), pair.runnerUser());
        String task2 = completedTaskBetween(pair.publisherUser(), pair.runnerUser());

        CreateReviewRequest req = new CreateReviewRequest();
        req.setScore(2);
        req.setContent("并发低星");

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<TaskReview>> outcomes = new ArrayList<>();
        try {
            outcomes.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return taskService.createReview(pair.publisherUser(), task1, req);
            }));
            outcomes.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return taskService.createReview(pair.publisherUser(), task2, req);
            }));
            ready.await();
            go.countDown();
            for (Future<TaskReview> outcome : outcomes) {
                outcome.get();
            }
        } finally {
            pool.shutdownNow();
        }

        long runnerId = pair.runner().getUserId();
        assertEquals(2, reviewRepository.count());
        // 两个任务各按时 +1（共 +2），30 天窗口内两条并发低星只有第一次扣 -3，另一条仅留痕 0。
        assertEquals(79, creditScoreService.scoreOf(runnerId));
        long negativeCount = creditRecordRepository.findAll().stream()
                .filter(record -> record.getUserId().equals(runnerId)
                        && record.getEventType() == CreditEventType.REVIEW_LOW_STAR
                        && record.getActualDelta() == -3)
                .count();
        assertEquals(1, negativeCount);
    }

    @Test
    void lowStarOutsideThirtyDayWindowIsTreatedAsFirstLowStar() {
        Pair pair = newPair();
        long runnerId = pair.runner().getUserId();
        String oldTask = completedTaskBetween(pair.publisherUser(), pair.runnerUser());
        Instant thirtyOneDaysAgo = Instant.now().minus(31, ChronoUnit.DAYS);
        reviewRepository.saveAndFlush(new TaskReview(UUID.randomUUID().toString(), oldTask,
                pair.publisher().getUserId(), runnerId, 2, "31 天前的低星评价", thirtyOneDaysAgo));

        String newTask = completedTaskBetween(pair.publisherUser(), pair.runnerUser());
        CreateReviewRequest req = new CreateReviewRequest();
        req.setScore(2);
        req.setContent("窗口外后的新低星");
        taskService.createReview(pair.publisherUser(), newTask, req);

        // 两个任务各按时 +1（共 +2）；超出 30 天滚动窗口的旧低星不参与去重，本次仍按首次低星扣 -3。
        assertEquals(79, creditScoreService.scoreOf(runnerId));
    }

    @Test
    void C08_pendingAdminCancellationPausesDeliveryAndCompletion() {
        String taskId = publish("取消争议", 30).getTaskId();
        taskService.acceptTask(runner, taskId);
        CancellationRequestEntity deliveryBlock = CancellationRequestEntity.create(
                taskId, publisher.userId(), "测试取消");
        deliveryBlock.reject(runner.userId(), Instant.now(), null);
        cancellationRequestRepository.saveAndFlush(deliveryBlock);

        TaskException deliverEx = assertThrows(TaskException.class,
                () -> taskService.deliverTask(runner, taskId));
        assertEquals(ErrorCode.TASK_STATE_CONFLICT, deliverEx.getErrorCode());
        assertEquals(TaskStatus.IN_PROGRESS, taskRepository.findById(taskId).orElseThrow().getStatus());

        String secondId = publish("取消争议-验收", 30).getTaskId();
        taskService.acceptTask(runner, secondId);
        taskService.deliverTask(runner, secondId);
        CancellationRequestEntity completeBlock = CancellationRequestEntity.create(
                secondId, publisher.userId(), "测试取消");
        completeBlock.reject(runner.userId(), Instant.now(), null);
        cancellationRequestRepository.saveAndFlush(completeBlock);

        TaskException completeEx = assertThrows(TaskException.class,
                () -> taskService.completeTask(publisher, secondId));
        assertEquals(ErrorCode.TASK_STATE_CONFLICT, completeEx.getErrorCode());
        assertEquals(TaskStatus.WAITING_FOR_ACCEPTANCE,
                taskRepository.findById(secondId).orElseThrow().getStatus());

        completeBlock.arbitrate(99L, Instant.now(), CancellationRuling.SUPPORT_CONTINUE,
                ResponsibleParty.NONE, "继续履约", 0, 0);
        cancellationRequestRepository.saveAndFlush(completeBlock);
        TaskView completed = taskService.completeTask(publisher, secondId);
        assertEquals(TaskStatus.COMPLETED, completed.getStatus());
    }

    // ---------------- 并发接单 ----------------

    @Test
    void T15_concurrent_accept_only_one_succeeds() throws Exception {
        TaskView created = publish("并发单", 30);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        try {
            for (int i = 0; i < threads; i++) {
                final long userId = 100 + i;
                pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        taskService.acceptTask(new CurrentUser(userId, "USER"), created.getTaskId());
                        success.incrementAndGet();
                    } catch (TaskException expected) {
                        // 并发冲突：忽略
                    }
                    return null;
                });
            }
            ready.await();
            go.countDown();
            pool.shutdown();
            pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, success.get(), "并发接单只应有一个成功");
        TaskView after = taskService.getTask(created.getTaskId());
        assertEquals(TaskStatus.IN_PROGRESS, after.getStatus());
        assertNotNull(after.getRunnerId());
    }

    // ---------------- 辅助 ----------------

    private TaskView publish(String title, int reward) {
        return taskService.createTask(publisher, request(title, reward));
    }

    private TaskView publishTo(String title, int reward, String deliveryLocation) {
        TaskCreateRequest req = request(title, reward);
        req.setDeliveryLocation(deliveryLocation);
        return taskService.createTask(publisher, req);
    }

    private TaskCreateRequest request(String title, int reward) {
        TaskCreateRequest req = new TaskCreateRequest();
        req.setTitle(title);
        req.setDescription("到教学楼领取资料并送到宿舍区");
        req.setReward(reward);
        req.setDeadline(Instant.now().plus(2, ChronoUnit.HOURS));
        req.setPickupLocation("教学楼A座");
        req.setDeliveryLocation("宿舍区");
        return req;
    }

    private WithdrawalRequest reason(String text) {
        WithdrawalRequest req = new WithdrawalRequest();
        req.setReason(text);
        return req;
    }

    private String publishedAndAccepted() {
        TaskView created = publish("代取资料", 30);
        return created.getTaskId();
    }

    private String deliveredTask() {
        String taskId = publishedAndAccepted();
        taskService.acceptTask(runner, taskId);
        taskService.deliverTask(runner, taskId);
        return taskId;
    }

    private String completedTask() {
        String taskId = deliveredTask();
        taskService.completeTask(publisher, taskId);
        return taskId;
    }

    private record Pair(AppUser publisher, AppUser runner,
                        CurrentUser publisherUser, CurrentUser runnerUser) {
    }

    private Pair newPair() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser pub = userRepository.saveAndFlush(new AppUser("cpub-" + suffix, "x", "发布者", null, Instant.now()));
        AppUser run = userRepository.saveAndFlush(new AppUser("crun-" + suffix, "x", "跑腿员", null, Instant.now()));
        walletAccountRepository.saveAndFlush(new WalletAccount(pub.getUserId(), 5000, 0));
        walletAccountRepository.saveAndFlush(new WalletAccount(run.getUserId(), 5000, 0));
        return new Pair(pub, run,
                new CurrentUser(pub.getUserId(), "USER"),
                new CurrentUser(run.getUserId(), "USER"));
    }

    private String completedTaskBetween(CurrentUser pub, CurrentUser run) {
        TaskCreateRequest req = request("信用分并发任务", 30);
        TaskView created = taskService.createTask(pub, req);
        taskService.acceptTask(run, created.getTaskId());
        taskService.deliverTask(run, created.getTaskId());
        taskService.completeTask(pub, created.getTaskId());
        return created.getTaskId();
    }
}
