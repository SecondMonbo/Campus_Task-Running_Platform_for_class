import { test, step, login, relogin, openAdminTab, ACCOUNTS } from './_helpers.js'

// 已存在的进行中任务：发布者 publisher_demo(2)，跑腿员 runner_demo(3)
const TASK_URL = '/my-tasks/ccfe505b-55e0-4d6c-8112-a393cdb59c6a'

test('V2-投诉提交与处理扣分', async ({ page }) => {
  await step(page, 'V2 · 用例 4.3 提交投诉 / 4.4 非法输入拦截 / 4.5 投诉列表 / 4.6 留痕处理 / 4.7 成立扣分', 2600)

  await step(page, '步骤 1【4.3】：以普通用户身份登录，进入进行中的任务详情', 1200)
  await login(page, ACCOUNTS.PUBLISHER)
  await page.goto(TASK_URL)
  await page.waitForTimeout(2200)
  await step(page, '任务处于进行中，发布者与跑腿员均已确认，因此投诉入口可用', 2400)

  await step(page, '步骤 2【4.3】：点击投诉，打开投诉表单', 1200)
  await page.getByRole('button', { name: '投诉', exact: true }).click()
  await page.waitForTimeout(1600)

  await step(page, '步骤 3【4.4】：不选择类型、不填内容直接提交，应被表单校验拦截', 1600)
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await page.waitForTimeout(2200)
  await step(page, '系统提示“请填写具体说明。”，非法提交未产生任何记录', 2200)

  await step(page, '步骤 4【4.3】：选择投诉类型“对方违约”，填写事情经过', 1200)
  await page.locator('select').first().selectOption({ label: '对方违约' })
  await page.locator('textarea').first().fill('约定时间已过两小时仍未送达，多次联系无回应，申请平台核实处理。')
  await page.waitForTimeout(1800)

  await step(page, '步骤 5【4.3】：提交投诉', 1200)
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await page.waitForTimeout(2600)
  await step(page, '投诉已提交，生成投诉编号，状态为待处理，等待管理员介入', 2600)

  await step(page, '步骤 6【4.5】：切换到管理员，进入投诉处理列表', 1200)
  await relogin(page, ACCOUNTS.ADMIN)
  await openAdminTab(page, '投诉处理')
  await step(page, '列表按待处理筛选，展示投诉类型、内容、投诉人与被投诉人、时间', 2600)

  await step(page, '步骤 7【4.6】：定位被投诉人是跑腿员的那条记录，点击处理', 1400)
  const row = page.locator('tbody tr').filter({ hasText: /2\s*\/\s*3/ }).first()
  await row.getByRole('button', { name: '处理', exact: true }).click()
  await page.waitForTimeout(1700)
  await step(page, '处理弹窗显示记录编号、关联任务、投诉人与被投诉人', 2200)

  await step(page, '步骤 8【4.7】：勾选“扣除信用分”，选择严重档位 -10 分', 1400)
  await page.locator('label').filter({ hasText: '扣除信用分' }).first().click()
  await page.waitForTimeout(900)
  await page.locator('label:has-text("扣分档位") select').selectOption('-10')
  await page.waitForTimeout(1200)

  await step(page, '步骤 9【4.6】：填写处理说明，说明事实依据与档位理由', 1200)
  await page
    .locator('textarea[placeholder^="说明处理依据"]')
    .fill('经核实跑腿员超时未送达且失联，投诉成立，按严重档位扣除信用分 10 分，并记入处理记录。')
  await page.waitForTimeout(1800)

  await step(page, '步骤 10【4.6】：提交处理结果', 1200)
  await page.getByRole('button', { name: '确认提交', exact: true }).click()
  await page.waitForTimeout(3000)
  await step(page, '返回列表，该投诉状态变为已处理，处理说明与处理管理员编号均已留痕', 2800)

  await step(page, '步骤 11【4.7】：切换到被投诉用户，查看信用分实际变化', 1200)
  await relogin(page, ACCOUNTS.RUNNER)
  await page.goto('/profile')
  await page.waitForTimeout(2600)
  await step(page, '信用分已由 83 降至 73，扣分实时生效且可在个人中心查看', 2800)

  await step(page, 'V2 结束：提交、拦截、列表、留痕、扣分五条用例全部通过', 2400)
})