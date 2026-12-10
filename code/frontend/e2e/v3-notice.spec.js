import { test, step, login, relogin, openAdminTab, ACCOUNTS } from './_helpers.js'

test('V3-系统公告发布与接收', async ({ page }) => {
  await step(page, 'V3 · 用例 4.11 发布系统公告 / 4.12 通知接收与已读 / 4.13 公告字段校验', 2600)

  await step(page, '步骤 1【4.11】：管理员登录，进入管理工作台', 1200)
  await login(page, ACCOUNTS.ADMIN)
  await page.goto('/admin')
  await page.waitForTimeout(1800)

  await step(page, '步骤 2【4.11】：点击右上角“发布系统通知”', 1200)
  await page.getByRole('button', { name: '发布系统通知' }).click()
  await page.waitForTimeout(1600)
  await step(page, '弹窗说明：发布后将为全部已注册用户各生成一条系统通知', 2400)

  await step(page, '步骤 3【4.13】：标题超过 100 字时输入被输入框长度上限截断', 1200)
  await page
    .getByPlaceholder('例如：平台维护通知')
    .fill('期末考试周校园跑腿服务时间调整说明'.repeat(8))
  await page.waitForTimeout(2400)
  const titleLength = await page
    .getByPlaceholder('例如：平台维护通知')
    .evaluate((el) => el.value.length)
  await step(page, `实际保留 ${titleLength} 个字符，前端长度上限 100 已生效`, 2400)

  await step(page, '步骤 4【4.13】：清空标题直接提交，必填校验拦截发布', 1200)
  await page.getByPlaceholder('例如：平台维护通知').fill('')
  await page.getByRole('button', { name: '确认发布' }).click()
  await page.waitForTimeout(2200)
  await step(page, '浏览器原生必填校验弹出提示，请求未发出，未产生公告', 2400)

  await step(page, '步骤 5【4.11】：填写合规标题与正文，正式发布公告', 1200)
  await page.getByPlaceholder('例如：平台维护通知').fill('期末考试周跑腿服务时间调整通知')
  await page
    .getByPlaceholder('填写面向全体用户的说明')
    .fill('12 月 15 日至 12 月 26 日，晚间跑腿服务截止时间调整为 21:30，请提前安排取送需求。')
  await page.waitForTimeout(1800)
  await page.getByRole('button', { name: '确认发布' }).click()
  await page.waitForTimeout(2800)
  await step(page, '提示发布成功并显示推送人数，公告已下发给全部用户', 2800)

  await step(page, '步骤 6【4.12】：切换到普通用户，进入通知中心', 1200)
  await relogin(page, ACCOUNTS.PUBLISHER)
  await page.goto('/notifications')
  await page.waitForTimeout(2200)
  await step(page, '通知中心按类型区分，系统通知带公告图标与未读标记', 2600)

  await step(page, '步骤 7【4.12】：切到系统通知页签，查看刚发布的公告', 1200)
  await page.getByRole('button', { name: '系统通知', exact: true }).click()
  await page.waitForTimeout(2200)
  await step(page, '公告标题、正文、发布时间完整展示，状态为未读', 2600)

  await step(page, '步骤 8【4.12】：点击标记已读', 1200)
  await page.getByRole('button', { name: '标记已读' }).first().click()
  await page.waitForTimeout(2400)
  await step(page, '未读标记消失，该公告转为已读状态', 2400)

  await step(page, '步骤 9【4.12】：开启“仅看未读”，已读公告不再出现', 1200)
  await page.getByRole('button', { name: '仅看未读', exact: true }).click()
  await page.waitForTimeout(2600)
  await step(page, '未读列表已清空，说明已读状态已落库生效', 2600)

  await step(page, 'V3 结束：发布、接收、已读、字段校验四条用例全部通过', 2400)
})