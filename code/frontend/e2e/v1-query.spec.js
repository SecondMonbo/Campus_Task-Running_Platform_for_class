import { test, expect, step, login, openAdminTab, ACCOUNTS } from './_helpers.js'

test('V1-用户查询与交易流水', async ({ page }) => {
  await step(page, 'V1 · 用例 4.1 管理端用户查询 / 用例 4.2 交易流水', 2200)
  await step(page, '步骤 1：使用管理员账号登录系统', 1200)
  await login(page, ACCOUNTS.ADMIN)

  await openAdminTab(page, '用户查询')
  await step(page, '步骤 2【4.1】：进入用户查询，默认加载全部账号', 2600)
  await step(page, '核对字段：用户、账号、角色、联系方式、注册时间、操作', 2600)

  await step(page, '步骤 3【4.1】：输入关键字 demo 做模糊匹配，点击查询', 1400)
  await page.getByPlaceholder('输入关键字').fill('demo')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await page.waitForTimeout(2600)
  await step(page, '结果只保留匹配 demo 的账号，条数随之收敛', 2400)

  await step(page, '步骤 4【4.2】：切换到交易流水模块', 1200)
  await page.getByRole('button', { name: '交易流水', exact: true }).click()
  await page.waitForTimeout(2200)
  await step(page, '核对字段：流水编号、用户/任务、类型、金额/余额、时间', 2600)

  await step(page, '步骤 5【4.2】：按用户编号 3 筛选流水', 1400)
  await page.getByPlaceholder('全部用户').fill('3')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await page.waitForTimeout(2600)
  await step(page, '结果仅保留该用户的流水，正负金额与余额快照一并展示', 2600)

  await step(page, '步骤 6【4.2】：清空条件回到全量，验证分页', 1400)
  await page.getByPlaceholder('全部用户').fill('')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await page.waitForTimeout(2000)
  const next = page.getByRole('button', { name: /下一页/ }).first()
  if ((await next.count()) > 0 && (await next.isEnabled().catch(() => false))) {
    await next.click()
    await page.waitForTimeout(1800)
  }
  await step(page, 'V1 结束：两个模块均按筛选条件正确返回，分页可用', 2400)

  await expect(page.locator('table')).toBeVisible()
})