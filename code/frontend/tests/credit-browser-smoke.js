async function verifyCreditFrontend(page) {
  const origin = new URL(page.url()).origin
  await page.unrouteAll({ behavior: 'wait' })
  // 固定场景使用 PR #19 的真实路径和 DTO；只在当前测试浏览器内拦截，不访问实际账号。
  const results = [], calls = [], runtime = []
  const onError = (error) => runtime.push(error.message)
  page.on('pageerror', onError)
  const check = (value, message) => { if (!value) throw new Error(message) }
  const now = '2026-12-01T00:00:00Z'
  const tier = (score) => score >= 90 ? 'EXCELLENT' : score >= 75 ? 'GOOD' : score >= 60 ? 'WARNING' : 'RESTRICTED'
  const user = { userId: '99', username: 'test-admin', displayName: '测试管理员', role: 'ADMIN' }
  const accounts = Array.from({ length: 13 }, (_, index) => ({ userId: String(index + 1), score: 80, tier: 'GOOD',
    restricted: false, canAcceptTasks: true, publishRequiresReview: false, consecutiveCompletedTasks: 0,
    restrictionNotice: null, recoveryCondition: '恢复至 75 分解除低分限制。' }))
  Object.assign(accounts[0], { score: 65, tier: 'WARNING', restricted: true, canAcceptTasks: false, publishRequiresReview: true })
  Object.assign(accounts[2], { score: 99, tier: 'EXCELLENT' })
  const records = Object.fromEntries(accounts.map((account) => [account.userId, [{ recordId: `initial-${account.userId}`,
    eventType: 'INITIALIZATION', eventLabel: '初始化', reason: '信用分初始化', requestedDelta: 0, actualDelta: 0,
    scoreBefore: null, scoreAfter: 80, createdAt: now }]]))
  const complaint = { complaintId: 'complaint-1', reporterId: '2', targetUserId: '1', category: '履约问题',
    description: '待核实的信用投诉', status: 'PENDING', actions: [], creditAdjustment: null, createdAt: now }
  const task = (taskId, publicationReviewStatus = 'NOT_REQUIRED') => ({ taskId, publicationReviewStatus,
    title: `测试任务 ${taskId}`, description: '测试说明', publisherId: '2', runnerId: null, status: 'WAITING_FOR_TAKER',
    reward: 20, deadline: new Date(Date.now() + 86400000).toISOString(), pickupLocation: '取件点', deliveryLocation: '送达点', createdAt: now })
  const publications = [{ ...task('approve-task', 'PENDING_REVIEW'), publisherId: '1' }, { ...task('reject-task', 'PENDING_REVIEW'), publisherId: '1' }]
  let failAdjustmentAfterCommit = false, failUsers = false
  function adjust(userId, delta, reason, eventType = 'ADMIN_REVIEW_ADJUSTMENT') {
    const account = accounts.find((item) => item.userId === userId), before = account.score
    account.score = Math.max(0, Math.min(100, before + delta)); account.tier = tier(account.score)
    if (account.score < 60) account.restricted = true
    if (account.score >= 75) account.restricted = false
    account.canAcceptTasks = !account.restricted; account.publishRequiresReview = account.restricted
    records[userId].unshift({ recordId: `record-${records[userId].length}`, eventType, eventLabel: eventType === 'COMPLAINT_UPHELD' ? '投诉成立' : '管理员复核调整',
      reason, requestedDelta: delta, actualDelta: account.score - before, scoreBefore: before, scoreAfter: account.score, createdAt: now })
    return account
  }
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname.replace('/api/v1', '')
    const query = Object.fromEntries(url.searchParams), body = request.postDataJSON(), method = request.method()
    calls.push({ path, query, body, method, headers: request.headers() })
    const respond = (data, status = 200, code = 'OK', message = 'success') => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify({ code, message, data }) })
    const paged = (rows, defaultSize = 10) => { const page = Number(query.page || 0), size = Number(query.size || defaultSize); return { items: rows.slice(page * size, (page + 1) * size), page, size, total: rows.length } }
    if (path === '/auth/me') return respond(user)
    if (path === '/auth/csrf') return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ headerName: 'X-XSRF-TOKEN', token: 'test-csrf' }) })
    if (path === '/notifications' || path === '/users/me/tasks') return respond(paged([]))
    if (path === '/users/me/credit') {
      const account = user.userId === '99' ? { score: 80, tier: 'GOOD', restricted: false } : accounts[0]
      return respond({ score: account.score, tier: account.tier, tierLabel: { GOOD: '良好', WARNING: '预警', RESTRICTED: '受限', EXCELLENT: '优秀' }[account.tier],
        permissionHint: account.restricted ? '信用受限，暂不可接取普通任务；新发布任务需管理员复核后公开。' : '当前可按正常流程履约。',
        recoveryHint: '连续完成 10 个任务可恢复至 75 分。', records: paged([], 20) })
    }
    if (path.startsWith('/admin/') && user.role !== 'ADMIN') return respond(null, 403, 'FORBIDDEN', '仅管理员可操作')
    if (method === 'POST' && request.headers()['x-xsrf-token'] !== 'test-csrf') return respond(null, 403, 'FORBIDDEN', '缺少 CSRF')
    if (path === '/admin/users') {
      if (failUsers) return respond(null, 500, 'INTERNAL_ERROR', '用户信用查询暂时失败')
      return respond(paged(accounts.map((account) => ({ userId: account.userId, username: `user-${account.userId}`, displayName: `测试用户 ${account.userId}`,
        role: 'USER', phone: null, createdAt: now, creditScore: account.score, creditTier: account.tier, creditRestricted: account.restricted }))
        .filter((item) => !query.keyword || item.username.includes(query.keyword))))
    }
    const creditPath = path.match(/^\/admin\/users\/(\d+)\/(credit(?:\/records)?|credit-adjustments)$/)
    if (creditPath) {
      const userId = creditPath[1]
      if (creditPath[2] === 'credit') return respond(accounts.find((item) => item.userId === userId))
      if (creditPath[2] === 'credit/records') return respond(paged(records[userId]))
      const result = adjust(userId, body.delta, body.reason)
      if (failAdjustmentAfterCommit) { failAdjustmentAfterCommit = false; return respond(null, 503, 'INTERNAL_ERROR', '提交结果无法确认') }
      return respond(result)
    }
    if (path === '/admin/cancellation-requests') return respond(paged([]))
    if (path === '/admin/complaints') return respond(paged(!query.status || complaint.status === query.status ? [complaint] : []))
    if (path === '/admin/complaints/complaint-1/actions') {
      if (complaint.status !== 'PENDING') return respond(null, 409, 'DUPLICATE_ACTION', '投诉已处理')
      Object.assign(complaint, body, { status: 'PROCESSED', handledBy: '99', handledAt: now })
      if (body.actions.includes('CREDIT_ADJUSTMENT')) adjust('1', body.creditAdjustment, body.decisionNote, 'COMPLAINT_UPHELD')
      return respond(complaint)
    }
    if (path === '/admin/task-publication-reviews') return respond(paged(publications.filter((item) => item.publicationReviewStatus === (query.status || 'PENDING_REVIEW'))))
    const publicationPath = path.match(/^\/admin\/task-publication-reviews\/([^/]+)\/decision$/)
    if (publicationPath) {
      const value = publications.find((item) => item.taskId === publicationPath[1])
      if (value.publicationReviewStatus !== 'PENDING_REVIEW') return respond(null, 409, 'TASK_STATE_CONFLICT', '复核已处理')
      value.publicationReviewStatus = body.decision === 'APPROVE' ? 'APPROVED' : 'REJECTED'
      if (body.decision === 'REJECT') value.status = 'CANCELLED'
      return respond(value)
    }
    if (path === '/tasks/waiting-task') return respond(task('waiting-task'))
    if (path === '/tasks/waiting-task/acceptance') return respond(null, 403, 'FORBIDDEN', '信用分处于受限状态，不能接取普通任务；恢复至 75 分后自动解除限制')
    return respond(null, 404, 'RESOURCE_NOT_FOUND', '契约场景未定义此路径')
  })
  const writes = (suffix) => calls.filter((call) => call.method === 'POST' && call.path.endsWith(suffix))
  const go = (path) => page.goto(`${origin}${path}`)
  try {
    await page.setViewportSize({ width: 1440, height: 1000 })
    await go('/admin/credit')
    await page.getByRole('button', { name: '查看信用记录', exact: true }).first().waitFor()
    await page.getByRole('button', { name: '下一页', exact: true }).click()
    await page.getByLabel('用户关键字', { exact: true }).fill('user-3')
    await page.getByRole('button', { name: '查询用户列表', exact: true }).click()
    await page.getByText('共 1 条记录', { exact: true }).waitFor()
    check(calls.filter((call) => call.path === '/admin/users').at(-1).query.page === '0', '关键字查询回首页')
    await page.getByRole('button', { name: '查看信用记录', exact: true }).click()
    const detail = page.getByRole('region', { name: '用户信用详情' })
    await detail.getByRole('button', { name: '管理员复核调整', exact: true }).click()
    await page.getByLabel('本次分数调整', { exact: true }).fill('5')
    await page.getByLabel('复核说明与事实依据', { exact: true }).fill('核对后追加调整')
    await page.getByText('预计 99 → 100 分，预计实际变动 +1。', { exact: true }).waitFor()
    failAdjustmentAfterCommit = true
    await page.getByRole('button', { name: '提交信用调整', exact: true }).click()
    await page.getByText('调整结果尚未确认，已停止重复提交。请先核对信用变更记录。', { exact: true }).waitFor()
    check(writes('/3/credit-adjustments').length === 1, '结果未知不能自动重试')
    check(await page.getByLabel('本次分数调整', { exact: true }).isDisabled(), '结果未知时禁止继续编辑提交')
    await page.getByRole('button', { name: '查看信用记录', exact: true }).last().click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    await detail.getByText('99 → 100', { exact: true }).waitFor()
    const body = writes('/3/credit-adjustments')[0]
    check(Object.keys(body.body).sort().join(',') === 'delta,reason' && !body.headers['idempotency-key'], '实际接口只发送 delta/reason，不假定幂等支持')
    results.push('真实用户列表分页和关键字、调分字段与边界、结果未知停止重放并查记录')

    failUsers = true
    await page.getByRole('button', { name: '刷新信用查询', exact: true }).click()
    await page.getByText('用户信用查询暂时失败', { exact: true }).waitFor()
    failUsers = false
    await page.getByRole('button', { name: '重新加载', exact: true }).click()
    await page.getByRole('button', { name: '查看信用记录', exact: true }).first().waitFor()
    await page.screenshot({ path: 'output/playwright/credit-pr19-admin.png', fullPage: true })
    await page.setViewportSize({ width: 390, height: 844 })
    check(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), '信用表格移动端局部滚动')
    await page.screenshot({ path: 'output/playwright/credit-pr19-mobile.png', fullPage: true, animations: 'disabled' })
    await page.setViewportSize({ width: 1440, height: 1000 })
    results.push('真实 DTO 历史、失败重试与移动端布局')

    await go('/admin')
    await page.getByRole('button', { name: '投诉处理', exact: true }).click()
    await page.getByRole('button', { name: '处理', exact: true }).click()
    await page.getByRole('checkbox', { name: '扣除信用分', exact: true }).check()
    await page.getByRole('combobox', { name: '信用扣分档位', exact: true }).selectOption('-10')
    await page.getByLabel('处理说明', { exact: true }).fill('已核实严重违规，记录事实依据')
    await page.getByRole('button', { name: '确认提交', exact: true }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    check(writes('/complaint-1/actions')[0].body.complaintResult === undefined, '不提交后端未定义的结论字段')
    await page.getByRole('combobox', { name: '状态', exact: true }).selectOption('PROCESSED')
    await page.getByRole('button', { name: '复核信用', exact: true }).click()
    await page.getByLabel('本次分数调整', { exact: true }).fill('20')
    await page.getByLabel('复核说明与事实依据', { exact: true }).fill('已核对实际信用历史后追加调整')
    await page.screenshot({ path: 'output/playwright/credit-pr19-complaint-review.png', fullPage: true })
    await page.getByRole('button', { name: '提交信用调整', exact: true }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    check(writes('/1/credit-adjustments')[0].body.reason.startsWith('投诉复核 #complaint-1：'), '投诉复核通过统一调分并保留投诉编号')
    check(!calls.some((call) => /credit-reviews|\/admin\/credits/.test(call.path)), '不再调用草案路径')
    results.push('实际投诉 DTO 无能力字段也可扣分，复核走统一调分且不自动返还')

    await go('/admin/credit?section=publications')
    await page.getByRole('button', { name: '处理发布复核', exact: true }).first().click()
    await page.getByRole('combobox', { name: '发布复核结论', exact: true }).selectOption('APPROVE')
    await page.getByLabel('发布复核说明', { exact: true }).fill('信息核对通过')
    await page.getByRole('button', { name: '确认发布复核', exact: true }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    await page.getByRole('button', { name: '处理发布复核', exact: true }).click()
    await page.getByRole('combobox', { name: '发布复核结论', exact: true }).selectOption('REJECT')
    await page.getByLabel('发布复核说明', { exact: true }).fill('不符合发布要求，取消并退还冻结报酬')
    await page.getByRole('button', { name: '确认发布复核', exact: true }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    await page.getByRole('heading', { name: '暂无符合条件的发布复核任务', exact: true }).waitFor()
    check(publications[1].status === 'CANCELLED', '驳回依照服务端返回已取消')
    results.push('PENDING_REVIEW 队列、APPROVE/REJECT 与 decision/note 回执')

    const adminCalls = calls.filter((call) => call.path.startsWith('/admin/')).length
    Object.assign(user, { userId: '1', username: 'test-user', displayName: '测试用户', role: 'USER' })
    Object.assign(accounts[0], { score: 65, tier: 'WARNING', restricted: true, canAcceptTasks: false, publishRequiresReview: true })
    await go('/admin/credit')
    await page.waitForURL('**/my-tasks')
    check(calls.filter((call) => call.path.startsWith('/admin/')).length === adminCalls, '普通用户不发管理请求')
    await go('/my-tasks/waiting-task')
    await page.getByText('信用受限，暂不可接取普通任务；新发布任务需管理员复核后公开。', { exact: true }).waitFor()
    await page.getByRole('button', { name: '接取任务', exact: true }).click()
    await page.getByRole('button', { name: '确定', exact: true }).click()
    await page.getByText('信用分处于受限状态，不能接取普通任务；恢复至 75 分后自动解除限制', { exact: true }).waitFor()
    await page.getByRole('button', { name: '返回', exact: true }).click()
    Object.assign(accounts[0], { score: 59, tier: 'RESTRICTED' })
    await page.getByRole('button', { name: '刷新信用状态', exact: true }).click()
    await page.getByRole('button', { name: '信用受限，暂不可接单', exact: true }).waitFor()
    check(await page.getByRole('button', { name: '信用受限，暂不可接单', exact: true }).isDisabled(), '低于 60 明确禁新接单')
    results.push('普通用户路由权限、本人与管理员不同 DTO、65 分历史限制由后端最终拦截')
    check(runtime.length === 0, `浏览器运行异常：${runtime.join('; ')}`)
    return { passed: results.length, results }
  } finally {
    page.off('pageerror', onError)
    await page.unrouteAll({ behavior: 'wait' })
  }
}
