package edu.campus.taskplatform.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import edu.campus.taskplatform.accounting.WalletAccount;
import edu.campus.taskplatform.accounting.WalletAccountRepository;
import edu.campus.taskplatform.auth.AppUser;
import edu.campus.taskplatform.auth.AppUserRepository;
import edu.campus.taskplatform.auth.CurrentUser;
import edu.campus.taskplatform.auth.SessionCurrentUserService;
import edu.campus.taskplatform.complaint.Complaint;
import edu.campus.taskplatform.complaint.ComplaintRepository;
import edu.campus.taskplatform.complaint.ComplaintStatus;
import edu.campus.taskplatform.credit.CreditEventType;
import edu.campus.taskplatform.credit.CreditScore;
import edu.campus.taskplatform.credit.CreditScoreRecord;
import edu.campus.taskplatform.credit.CreditScoreRecordRepository;
import edu.campus.taskplatform.credit.CreditScoreRepository;
import edu.campus.taskplatform.notification.NotificationRepository;
import edu.campus.taskplatform.notification.NotificationType;
import edu.campus.taskplatform.task.TaskRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 投诉扣分、管理员复核调分与低分发布复核队列的端到端集成验证。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Transactional
class AdminCreditReviewIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired ComplaintRepository complaints;
    @Autowired CreditScoreRepository scores;
    @Autowired CreditScoreRecordRepository records;
    @Autowired NotificationRepository notifications;
    @Autowired WalletAccountRepository wallets;
    @Autowired TaskRepository tasks;

    Long reporterId;
    Long targetId;
    Long adminId;
    Long adjUserId;
    Long restrictedId;
    Long runnerId;
    String taskId;
    MockHttpSession userSession;
    MockHttpSession adminSession;
    MockHttpSession runnerSession;
    MockHttpSession restrictedSession;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString();
        reporterId = users.saveAndFlush(new AppUser("reporter-" + suffix, "hash", "投诉人", null, Instant.now())).getUserId();
        targetId = users.saveAndFlush(new AppUser("target-" + suffix, "hash", "被投诉人", null, Instant.now())).getUserId();
        adminId = users.saveAndFlush(new AppUser("admin-" + suffix, "hash", "管理员", null, Instant.now())).getUserId();
        adjUserId = users.saveAndFlush(new AppUser("adj-" + suffix, "hash", "调分用户", null, Instant.now())).getUserId();
        restrictedId = users.saveAndFlush(new AppUser("low-" + suffix, "hash", "受限用户", null, Instant.now())).getUserId();
        runnerId = users.saveAndFlush(new AppUser("runner-" + suffix, "hash", "跑腿员", null, Instant.now())).getUserId();
        taskId = UUID.randomUUID().toString();
        wallets.saveAndFlush(new WalletAccount(restrictedId, 5000, 0));
        scores.saveAndFlush(new CreditScore(restrictedId, 50, Instant.now()));
        userSession = session(reporterId, "USER", "USER");
        adminSession = session(adminId, "ADMIN", "ADMIN");
        runnerSession = session(runnerId, "USER", "USER");
        restrictedSession = session(restrictedId, "USER", "USER");
    }

    @AfterEach
    void cleanCommittedFixtures() {
        if (!TestTransaction.isActive()) {
            complaints.deleteAll();
            tasks.deleteAll();
            wallets.deleteAll();
            scores.deleteAll();
            records.deleteAll();
            notifications.deleteAll();
            users.deleteAllById(List.of(reporterId, targetId, adminId, adjUserId, restrictedId, runnerId));
        }
    }

    @Test
    void complaintPenaltyDeductsScoreAndWritesRecordAndNotifies() throws Exception {
        Complaint complaint = complaints.saveAndFlush(
                new Complaint(reporterId, targetId, taskId, "物品损坏", "送达物品破损"));

        mvc.perform(post("/api/v1/admin/complaints/{id}/actions", complaint.getComplaintId())
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actions":["CREDIT_ADJUSTMENT","LOG_ONLY"],"creditAdjustment":-5,
                                 "decisionNote":"重复不履约，造成实际影响，按一般违约扣 5 分"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSED"))
                .andExpect(jsonPath("$.data.actions.length()").value(2));

        assertEquals(75, scores.findById(targetId).orElseThrow().getScore());
        List<CreditScoreRecord> userRecords = records.findByUserId(targetId, PageRequest.of(0, 20)).getContent();
        CreditScoreRecord penalty = userRecords.stream()
                .filter(r -> r.getEventType() == CreditEventType.COMPLAINT_UPHELD)
                .findFirst().orElseThrow();
        assertEquals(-5, penalty.getRequestedDelta());
        assertEquals(-5, penalty.getActualDelta());
        assertEquals(adminId, penalty.getAdminId());
        assertTrue(notifications.findByUserIdAndType(targetId, NotificationType.CREDIT,
                PageRequest.of(0, 10)).getContent().size() > 0);
    }

    @Test
    void invalidPenaltyInputsLeaveComplaintPending() throws Exception {
        Complaint contentOnly = complaints.saveAndFlush(
                new Complaint(reporterId, null, taskId, "虚假信息", "任务内容违规"));
        mvc.perform(post("/api/v1/admin/complaints/{id}/actions", contentOnly.getComplaintId())
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actions":["CREDIT_ADJUSTMENT"],"creditAdjustment":-2,"decisionNote":"扣分依据"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        Complaint badLevel = complaints.saveAndFlush(
                new Complaint(reporterId, targetId, taskId, "物品损坏", "情况说明"));
        mvc.perform(post("/api/v1/admin/complaints/{id}/actions", badLevel.getComplaintId())
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actions":["CREDIT_ADJUSTMENT"],"creditAdjustment":-3,"decisionNote":"档位错误"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        Complaint missingLevel = complaints.saveAndFlush(
                new Complaint(reporterId, targetId, taskId, "物品损坏", "情况说明"));
        mvc.perform(post("/api/v1/admin/complaints/{id}/actions", missingLevel.getComplaintId())
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actions":["CREDIT_ADJUSTMENT"],"decisionNote":"未选档位"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        Complaint unsupported = complaints.saveAndFlush(
                new Complaint(reporterId, targetId, taskId, "物品损坏", "情况说明"));
        mvc.perform(post("/api/v1/admin/complaints/{id}/actions", unsupported.getComplaintId())
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actions":["FUNCTION_RESTRICTION"],"decisionNote":"限制功能"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        for (Complaint c : List.of(contentOnly, badLevel, missingLevel, unsupported)) {
            Complaint reloaded = complaints.findById(c.getComplaintId()).orElseThrow();
            assertEquals(ComplaintStatus.PENDING, reloaded.getStatus());
            assertTrue(reloaded.getActions().isEmpty());
        }
    }

    @Test
    void adminReviewAdjustWritesRecordWithAdminIdAndTruncatesAtBoundaries() throws Exception {
        mvc.perform(post("/api/v1/admin/users/{userId}/credit-adjustment", adjUserId)
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":3,\"reason\":\"复核后确认无责，恢复 3 分\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.score").value(83));

        CreditScoreRecord record = records.findByUserId(adjUserId, PageRequest.of(0, 20)).getContent()
                .stream().filter(r -> r.getEventType() == CreditEventType.ADMIN_REVIEW_ADJUSTMENT)
                .findFirst().orElseThrow();
        assertEquals(3, record.getRequestedDelta());
        assertEquals(adminId, record.getAdminId());

        mvc.perform(post("/api/v1/admin/users/{userId}/credit-adjustment", adjUserId)
                        .session(userSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":1,\"reason\":\"普通用户越权调分\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/admin/users/{userId}/credit-adjustment", adjUserId)
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":1,\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest());

        Long ceilingId = users.saveAndFlush(new AppUser("ceiling-" + UUID.randomUUID(), "hash", "满分用户", null, Instant.now())).getUserId();
        scores.saveAndFlush(new CreditScore(ceilingId, 100, Instant.now()));
        mvc.perform(post("/api/v1/admin/users/{userId}/credit-adjustment", ceilingId)
                        .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":5,\"reason\":\"已达上限，截断处理\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.score").value(100));
        CreditScoreRecord ceilingRecord = records.findByUserId(ceilingId, PageRequest.of(0, 20)).getContent()
                .stream().filter(r -> r.getEventType() == CreditEventType.ADMIN_REVIEW_ADJUSTMENT)
                .findFirst().orElseThrow();
        assertEquals(0, ceilingRecord.getActualDelta());
    }

    @Test
    void restrictedPublishEntersReviewQueueAndCanBeApprovedOrRejected() throws Exception {
        String firstTaskId = publishTask(restrictedSession, 30);
        mvc.perform(get("/api/v1/tasks").session(restrictedSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());

        mvc.perform(get("/api/v1/admin/task-reviews").session(adminSession).param("status", "PENDING_REVIEW"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].taskId").value(firstTaskId))
                .andExpect(jsonPath("$.data.items[0].reviewStatus").value("PENDING_REVIEW"));

        mvc.perform(post("/api/v1/tasks/{id}/acceptance", firstTaskId).session(runnerSession).with(csrf()))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/v1/admin/task-reviews/{id}/approve", firstTaskId).session(adminSession).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.reviewStatus").value("APPROVED"));
        mvc.perform(get("/api/v1/tasks").session(restrictedSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));

        String secondTaskId = publishTask(restrictedSession, 20);
        mvc.perform(post("/api/v1/admin/task-reviews/{id}/reject", secondTaskId).session(adminSession)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"信息虚假，不符合发布规则\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.reviewStatus").value("REJECTED"));
        // 第一个已通过复核的任务仍冻结 30；第二个驳回任务的 20 已解冻退回。
        assertEquals(4970, wallets.findById(restrictedId).orElseThrow().getAvailableBalance());
        assertEquals(30, wallets.findById(restrictedId).orElseThrow().getFrozenBalance());

        mvc.perform(get("/api/v1/admin/task-reviews").session(adminSession).param("status", "REJECTED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].taskId").value(secondTaskId));
        assertTrue(tasks.findById(secondTaskId).orElseThrow().getRunnerId() == null);
    }

    private String publishTask(MockHttpSession session, long reward) throws Exception {
        String body = """
                {"title":"代取资料","description":"到教学楼领取资料并送到宿舍区",
                 "reward":%d,"deadline":"%s","pickupLocation":"教学楼A座","deliveryLocation":"宿舍区"}
                """.formatted(reward, Instant.now().plusSeconds(3600).toString());
        var response = mvc.perform(post("/api/v1/tasks").session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(), "$.data.taskId");
    }

    private MockHttpSession session(Long userId, String sessionRole, String securityRole) {
        var session = new MockHttpSession();
        session.setAttribute(SessionCurrentUserService.SESSION_ATTRIBUTE, new CurrentUser(userId, sessionRole));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("test-user-" + userId, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + securityRole))));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }
}
