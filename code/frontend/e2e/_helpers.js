import { test as base, expect } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'

export const test = base
export { expect }

const ADMIN = { username: 'admin_demo', password: 'Admin12345' }
const PUBLISHER = { username: 'publisher_demo', password: 'User123456' }
const RUNNER = { username: 'runner_demo', password: 'User123456' }
export const ACCOUNTS = { ADMIN, PUBLISHER, RUNNER }

/**
 * 在页面底部注入一条字幕，视频里可见，配音时对着念即可。
 * @param {import('@playwright/test').Page} page
 * @param {string} text 字幕内容
 * @param {number} wait 停留毫秒数
 */
export async function step(page, text, wait = 1800) {
  await page
    .evaluate((t) => {
      let bar = document.getElementById('__pw_step')
      if (!bar) {
        bar = document.createElement('div')
        bar.id = '__pw_step'
        document.body.appendChild(bar)
      }
      bar.setAttribute(
        'style',
        [
          'position:fixed',
          'left:24px',
          'bottom:24px',
          'z-index:2147483647',
          'background:rgba(17,24,39,.88)',
          'color:#fff',
          'font:16px/1.8 "Microsoft YaHei",system-ui,sans-serif',
          'padding:10px 20px',
          'border-radius:10px',
          'max-width:74vw',
          'box-shadow:0 10px 30px rgba(0,0,0,.28)',
          'pointer-events:none',
          'letter-spacing:.2px',
        ].join(';'),
      )
      bar.textContent = t
    }, text)
    .catch(() => {})
  await page.waitForTimeout(wait)
}

/** 登录并等待离开登录页 */
export async function login(page, account) {
  await page.goto('/login')
  await page.fill('input[name="username"]', account.username)
  await page.fill('input[name="password"]', account.password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 40000 })
  await page.waitForTimeout(1200)
}

/** 切换账号：清掉会话后重新登录 */
export async function relogin(page, account) {
  await page.context().clearCookies()
  await page.goto('/login')
  await login(page, account)
}

/** 点到管理台某个模块页签 */
export async function openAdminTab(page, label) {
  await page.goto('/admin')
  await page.getByRole('button', { name: label, exact: true }).click()
  await page.waitForTimeout(1500)
}

/** 运行结束后把视频另存为便于识别的文件名 */
test.afterEach(async ({ page }, testInfo) => {
  const video = page.video()
  try {
    await page.close()
  } catch {
    /* 页面可能已关闭 */
  }
  if (!video) return
  try {
    const src = await video.path()
    const dir = path.join(process.cwd(), 'e2e', 'videos')
    fs.mkdirSync(dir, { recursive: true })
    const safeName = testInfo.title.replace(/[\\/:*?"<>|\s]+/g, '_')
    fs.copyFileSync(src, path.join(dir, `${safeName}.webm`))
  } catch {
    /* 视频未生成时忽略 */
  }
})