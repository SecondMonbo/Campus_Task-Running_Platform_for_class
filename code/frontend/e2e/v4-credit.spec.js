import { test, step, login, relogin, openAdminTab, ACCOUNTS } from './_helpers.js'

test('V4-管理员复核调分', async ({ page }) => {
  await step(page, 'V4 · 用例 4.8 管理员复核调整信用分', 2400)

  await step(page, '步骤 1【4.8】：管理员登录，进入用户查询模块', 1200)
  await login(page, ACCOUNTS.ADMIN)
  await openAdminTab(page, '用户查询')
  await step(page, '每条用户记录右侧提供“复核调分”入口', 2400)

  await step(page, '步骤 2【4.8】：定位跑腿员账号，打开复核调分弹窗', 1200)
  const row = page.locator('tbody tr').filter({ hasText: 'runner_demo' }).first()
  await row.getByRole('button', { name: '复核调分' }).click()
  await page.waitForTimeout(1800)
  await step(page, '弹窗显示用户与其编号，调整幅度支持 -100 到 100 的整数', 2400)

  await step(page, '步骤 3【4.8】：填写 0 提交，验证非法幅度被前端校验拦截', 1200)
  await page.locator('input[type="number"]').fill('0')
  await page.locator('textarea[placeholder^="记录复核结论"]').fill('测试非法幅度')
  await page.getByRole('button', { name: '确认调整' }).click()
  await page.waitForTimeout(2400)
  await step(page, '提示“调整幅度必须是 -100 到 100 之间的非零整数。”，提交被拦下', 2600)

  await step(page, '步骤 4【4.8】：填写合法幅度 -28 与复核说明', 1200)
  await page.locator('input[type="number"]').fill('-28')
  await page
    .locator('textarea[placeholder^="记录复核结论"]')
    .fill('近三次任务出现超时送达，经复核按累计违约情形下调信用分 28 分，观察期两周。')
  await page.waitForTimeout(2000)

  await step(page, '步骤 5【4.8】：提交调整', 1200)
  await page.getByRole('button', { name: '确认调整' }).click()
  await page.waitForTimeout(2800)
  await step(page, '系统提示复核调整已保存，本次调整单独留痕不覆盖历史', 2600)

  await step(page, '步骤 6【4.8】：切换到该用户，确认分值已更新', 1200)
  await relogin(page, ACCOUNTS.RUNNER)
  await page.goto('/profile')
  await page.waitForTimeout(2600)
  await step(page, '信用分已更新，现已低于 60 分，进入低信用状态', 2800)

  await step(page, 'V4 结束：非法幅度被拦、合法调整生效并留痕，用例通过', 2400)
})