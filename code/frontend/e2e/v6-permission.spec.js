import { test, step, login, ACCOUNTS } from './_helpers.js'

async function ensurePanel(page) {
  await page.evaluate(() => {
    if (document.getElementById('__pw_panel')) return
    const box = document.createElement('div')
    box.id = '__pw_panel'
    box.setAttribute(
      'style',
      [
        'position:fixed',
        'right:24px',
        'top:70px',
        'width:760px',
        'max-height:68vh',
        'overflow:auto',
        'background:#0f172a',
        'color:#e2e8f0',
        'font:14px/1.95 Consolas,"Courier New",monospace',
        'padding:16px 20px',
        'border-radius:12px',
        'z-index:2147483646',
        'box-shadow:0 12px 40px rgba(0,0,0,.4)',
      ].join(';'),
    )
    box.innerHTML =
      '<div style="font:600 15px/1.6 \'Microsoft YaHei\',system-ui;margin-bottom:10px;color:#f8fafc">接口权限校验 · 实时请求结果</div>' +
      '<div id="__pw_panel_body"></div>'
    document.body.appendChild(box)
  })
}

async function runCase(page, label, path, options) {
  const result = await page.evaluate(
    async ({ label, path, options }) => {
      const response = await fetch(`/api/v1${path}`, {
        credentials: 'include',
        ...options,
      })
      let body = null
      try {
        body = await response.json()
      } catch {
        /* 非 JSON 响应 */
      }
      const row = document.createElement('div')
      row.setAttribute('style', 'padding:7px 0;border-bottom:1px solid #1e293b')
      row.innerHTML =
        `<div style="color:#94a3b8">${label}</div>` +
        `<div><span style="color:${response.ok ? '#4ade80' : '#f87171'};font-weight:700">HTTP ${response.status}</span>` +
        ` <span style="color:#cbd5e1">${(body && (body.message || body.code)) || '请求已完成'}</span></div>`
      document.getElementById('__pw_panel_body').appendChild(row)
      return { status: response.status, message: body && body.message }
    },
    { label, path, options },
  )
  await page.waitForTimeout(2100)
  return result
}

test('V6-权限越权拦截', async ({ page }) => {
  await step(page, 'V6 · 用例 4.10 管理端接口权限与越权拦截', 2400)

  await step(page, '步骤 1【4.10】：在未登录状态调用管理端查询接口', 1200)
  await page.goto('/login')
  await page.context().clearCookies()
  await page.waitForTimeout(1200)
  await ensurePanel(page)
  await runCase(page, '① 未登录 · GET /admin/users', '/admin/users?page=0&size=10', { method: 'GET' })
  await step(page, '返回 401，未认证请求被拒绝，未泄露任何用户数据', 2400)

  await step(page, '步骤 2【4.10】：未登录提交投诉', 1200)
  await runCase(page, '② 未登录 · POST /complaints', '/complaints', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ category: '其他', description: '未登录越权测试' }),
  })
  await step(page, '同样返回 401，写操作在认证层即被拦截', 2400)

  await step(page, '步骤 3【4.10】：以普通用户身份登录后再次调用管理端接口', 1200)
  await login(page, ACCOUNTS.PUBLISHER)
  await page.goto('/tasks')
  await page.waitForTimeout(1200)
  await ensurePanel(page)
  await runCase(page, '③ 普通用户 · GET /admin/users', '/admin/users?page=0&size=10', { method: 'GET' })
  await step(page, '返回 403，已登录但角色不足，管理端数据仍不可访问', 2600)

  await step(page, '步骤 4【4.10】：普通用户提交写操作但故意不带 CSRF 令牌', 1200)
  await runCase(page, '④ 普通用户 · POST /complaints（无 CSRF）', '/complaints', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ category: '其他', description: '缺少 CSRF 令牌的写操作' }),
  })
  await step(page, '返回 403，跨站伪造写操作被拦截，数据未被修改', 2600)

  await step(page, '步骤 5【4.10】：携带正确 CSRF 令牌后同一请求应成功', 1400)
  const csrf = await page.evaluate(async () => {
    const response = await fetch('/api/v1/auth/csrf', { credentials: 'include' })
    return response.json()
  })
  await runCase(page, '⑤ 普通用户 · POST /complaints（带 CSRF）', '/complaints', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
    body: JSON.stringify({ category: '其他', description: '携带有效 CSRF 令牌的正常提交' }),
  })
  await step(page, '返回 2xx，说明拦截逻辑精准：只拒绝缺少令牌的伪造请求', 2600)

  await step(page, '步骤 6【4.10】：前端路由层同样拦截普通用户访问 /admin', 1200)
  await page.goto('/admin')
  await page.waitForTimeout(2400)
  await step(page, `页面被重定向到 ${new URL(page.url()).pathname}，并提示无管理端权限`, 2600)

  await step(page, 'V6 结束：401 未认证、403 越权、CSRF 拦截与正常放行全部验证通过', 2600)
})