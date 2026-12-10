import { test, expect, step, login, relogin, openAdminTab, ACCOUNTS } from './_helpers.js'

const TITLE_APPROVE = '【演示】代取代寄行李到东区宿舍'
const TITLE_REJECT = '【演示】代排队购买食堂套餐'

function futureDeadline(days = 3) {
  const d = new Date(Date.now() + days * 24 * 3600 * 1000)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

async function publishTask(page, title, description, reward) {
  await page.goto('/tasks/new')
  await page.waitForTimeout(1200)
  await page.fill('input[name="title"]', title)
  await page.fill('textarea[name="description"]', description)
  await page.fill('input[name="reward"]', String(reward))
  await page.fill('input[name="deadline"]', futureDeadline())
  await page.fill('input[name="pickupLocation"]', '西区快递驿站')
  await page.fill('input[name="deliveryLocation"]', '东区 3 号宿舍楼下')
  await page.waitForTimeout(1200)
  await page.getByRole('button', { name: '发布任务' }).click()
  await page.waitForTimeout(2600)
}

test('V5-低分发布复核队列', async ({ page }) => {
  await step(page, 'V5 · 用例 4.9 低信用用户发布任务进入复核队列', 2400)

  await step(page, '步骤 1【4.9】：低信用用户登录，发布第一条任务', 1200)
  await login(page, ACCOUNTS.RUNNER)
  await publishTask(page, TITLE_APPROVE, '两箱行李已打包，需从西区驿站送至东区 3 号宿舍楼下。', 20)
  await step(page, '提示发布成功且报酬已冻结，但任务不会立即公开', 2600)

  await step(page, '步骤 2【4.9】：发布第二条任务，稍后演示驳回路径', 1200)
  await publishTask(page, TITLE_REJECT, '需在中午高峰期代为排队购买两份食堂套餐并送至教学楼。', 20)
  await page.waitForTimeout(1200)

  await step(page, '步骤 3【4.9】：进入任务大厅，确认两条任务均未公开', 1400)
  await page.goto('/tasks')
  await page.waitForTimeout(2400)
  await expect(page.getByText(TITLE_APPROVE)).toHaveCount(0)
  await expect(page.getByText(TITLE_REJECT)).toHaveCount(0)
  await step(page, '任务大厅中查无此任务，其他用户无法接取', 2600)

  await step(page, '步骤 4【4.9】：切换到管理员，进入发布复核模块', 1200)
  await relogin(page, ACCOUNTS.ADMIN)
  await openAdminTab(page, '发布复核')
  await step(page, '待复核队列按提交时间展示任务、发布者、报酬与复核状态', 2600)

  await step(page, '步骤 5【4.9】：复核第一条任务，选择批准通过', 1200)
  const approveRow = page.locator('tbody tr').filter({ hasText: TITLE_APPROVE }).first()
  await approveRow.getByRole('button', { name: '复核', exact: true }).click()
  await page.waitForTimeout(1800)
  await step(page, '弹窗显示任务标题、发布者编号与冻结报酬', 2200)
  await page.locator('label:has-text("复核结论") select').selectOption('approve')
  await page.waitForTimeout(1200)
  await page.getByRole('button', { name: '确认提交', exact: true }).click()
  await page.waitForTimeout(2800)
  await step(page, '提示任务已通过复核并公开展示', 2400)

  await step(page, '步骤 6【4.9】：复核第二条任务，选择驳回并填写原因', 1200)
  const rejectRow = page.locator('tbody tr').filter({ hasText: TITLE_REJECT }).first()
  await rejectRow.getByRole('button', { name: '复核', exact: true }).click()
  await page.waitForTimeout(1800)
  await page.locator('label:has-text("复核结论") select').selectOption('reject')
  await page.waitForTimeout(1000)
  await page
    .locator('textarea[placeholder^="说明驳回依据"]')
    .fill('代排队购买餐食涉及转手交易风险，不符合平台任务范围，予以驳回并退回冻结报酬。')
  await page.waitForTimeout(1600)
  await page.getByRole('button', { name: '确认提交', exact: true }).click()
  await page.waitForTimeout(2800)
  await step(page, '提示任务已驳回，冻结报酬已退回发布者', 2600)

  await step(page, '步骤 7【4.9】：回到队列确认两条记录状态均已更新', 1200)
  await openAdminTab(page, '发布复核')
  await page.locator('label:has-text("状态") select').selectOption('')
  await page.waitForTimeout(2600)
  await step(page, '一条为已通过并公开，一条为已驳回并取消，队列处理完毕', 2800)

  await step(page, 'V5 结束：低分拦截、批准公开、驳回退款三条路径全部通过', 2400)
})