import { defineConfig } from '@playwright/test'

/**
 * 管理端系统测试录屏配置。
 * 运行前需先启动：后端 8080（真实数据库）+ 前端 npm run dev（5173）。
 * 每次运行会自动把视频另存到 e2e/videos/ 下，文件名即用例分段名。
 */
export default defineConfig({
  testDir: './e2e',
  outputDir: './e2e/.runs',
  timeout: 300000,
  expect: { timeout: 20000 },
  workers: 1,
  fullyParallel: false,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: 'http://localhost:5173',
    viewport: { width: 1600, height: 900 },
    video: { mode: 'on', size: { width: 1600, height: 900 } },
    screenshot: 'only-on-failure',
    trace: 'off',
    actionTimeout: 25000,
    navigationTimeout: 45000,
    // 可见模式：屏幕上看得到浏览器自动操作，供录屏与自查
    headless: false,
    launchOptions: { slowMo: 320 },
  },
})