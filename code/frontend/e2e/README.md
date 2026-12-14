# 管理端系统测试 · 自动化录屏说明

本目录是「§4 管理端」13 条测试用例的自动化录屏脚本。脚本驱动真实浏览器操作真实前后端，
按业务流程拍成 6 段视频，每段画面底部有一行字幕，配音时对着念即可。

## 一、录制前准备（两个窗口）

**窗口 A：后端（会自动补齐数据库迁移）**

```powershell
cd "C:\Users\Rrrr\Desktop\大学学习\学习资料\大三\问题求解实战\Campus_Task-Running_Platform_for_class\code\backend"
$env:DB_USERNAME='campus_dev'
$env:DB_PASSWORD='campusdev'
.\mvnw.cmd spring-boot:run
```

看到 `Started CampusTaskPlatformApplication` 与 `Tomcat started on port 8080` 即就绪。

**窗口 B：前端**

```powershell
cd "C:\Users\Rrrr\Desktop\大学学习\学习资料\大三\问题求解实战\Campus_Task-Running_Platform_for_class\code\frontend"
npm run dev
```

看到 `Local: http://localhost:5173/` 即就绪。两个窗口在录制全程保持不关。

## 二、录制前复位演示数据

```powershell
cd "C:\Users\Rrrr\Desktop\大学学习\学习资料\大三\问题求解实战\Campus_Task-Running_Platform_for_class\code\frontend"
powershell -ExecutionPolicy Bypass -File .\e2e\reset-demo.ps1
```

作用是把信用分恢复为 80 / 80 / 83、钱包余额恢复、清掉上一轮录屏产生的演示任务与投诉。
**每次正式录制前都跑一次**，否则 V4 的扣分会在上一轮基础上继续累加。

## 三、开始录制

一次录完 6 段（约 7 分钟）：

```powershell
npm run record
```

只重录某一段：

```powershell
npm run record:v2      # v1 ~ v6 均可
```

运行时会弹出真实浏览器窗口，可以看着它自己操作。结束后视频在：

```
code\frontend\e2e\videos\V1-用户查询与交易流水.webm
code\frontend\e2e\videos\V2-投诉提交与处理扣分.webm
code\frontend\e2e\videos\V3-系统公告发布与接收.webm
code\frontend\e2e\videos\V4-管理员复核调分.webm
code\frontend\e2e\videos\V5-低分发布复核队列.webm
code\frontend\e2e\videos\V6-权限越权拦截.webm
```

## 四、用例覆盖对照

| 视频 | 覆盖用例 | 关键验证点 |
| --- | --- | --- |
| V1 | 4.1 用户查询、4.2 交易流水 | 字段完整、关键字模糊匹配、按用户编号筛选、分页 |
| V2 | 4.3 提交投诉、4.4 非法输入拦截、4.5 投诉列表、4.6 留痕处理、4.7 成立扣分 | 空内容被拦、状态从待处理转已处理、被投诉人信用分 83→73 |
| V3 | 4.11 发布公告、4.12 接收与已读、4.13 字段校验 | 全量推送、未读标记消失、超长与空标题被拦 |
| V4 | 4.8 复核调分 | 填 0 被拦、-28 生效并留痕、分值落到 45 |
| V5 | 4.9 发布复核 | 低分用户任务不公开、批准后公开、驳回后退回冻结报酬 |
| V6 | 4.10 权限越权 | 未登录 401、普通用户 403、缺 CSRF 403、带令牌成功 |

## 五、转成 mp4

webm 体积大、部分播放器不认，转成 H.264 的 mp4：

```powershell
npm run record:mp4
```

输出在 `e2e\videos\mp4\`，每段约 1~2 MB，1600×900。

## 六、配音与合成

视频本身没有声音，需要你自己配。三种做法任选：

**做法 1：剪映（最省事）**
导入 mp4 → 播放时对着画面字幕念 → 录音 → 导出 1080p。字幕条已经写在画面里，不用再打字幕。

**做法 2：手机录音 + ffmpeg 合成**
手机或电脑录音机分 6 段录，命名 `v1.m4a`…`v6.m4a`，逐段合成：

```powershell
$ff = (node -e "console.log(require('@ffmpeg-installer/ffmpeg').path)")
& $ff -y -i "e2e\videos\mp4\V1-用户查询与交易流水.mp4" -i "v1.m4a" -map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -shortest "V1-final.mp4"
```

**做法 3：先录屏时静音，交视频时附文字稿**
如果组长接受，6 段视频 + 一份文字讲稿也能交差，但按要求还是建议配上人声。

配音提纲在每段字幕里已经写好，照着念即可，例如 V1：

> 第一段验证管理员用户查询与交易流水。这里演示不填条件的全量查询、关键字模糊匹配、
> 以及按用户编号筛选流水，结果分页正确，列表不含密码等敏感字段。

## 七、常见问题

| 现象 | 原因与处理 |
| --- | --- |
| `ECONNREFUSED 5173` | 前端没启动，回到窗口 B 执行 `npm run dev` |
| 页面一直转圈或报"连接失败" | 后端没启动或数据库没连上，看窗口 A 日志 |
| V4 分数不是从 83 开始 | 没跑复位脚本，先执行第二步再录 |
| V5 队列里没有待复核任务 | 用户信用分没低于 60，确认 V4 已执行且复位脚本已跑 |
| 想改字幕文字 | 直接改 `e2e/vN-*.spec.js` 里 `step(page, '……')` 的字符串 |
| 想调整停顿快慢 | 改 `playwright.config.js` 的 `slowMo`，或 `step()` 的第二个参数毫秒数 |

## 八、目录说明

```
e2e/
├── _helpers.js            字幕、登录、视频另存的公共方法
├── v1-query.spec.js       用例 4.1 / 4.2
├── v2-complaint.spec.js   用例 4.3 ~ 4.7
├── v3-notice.spec.js      用例 4.11 ~ 4.13
├── v4-credit.spec.js      用例 4.8
├── v5-task-review.spec.js 用例 4.9
├── v6-permission.spec.js  用例 4.10
├── reset-demo.ps1         演示数据复位
├── convert-videos.mjs     webm → mp4
├── videos/                录制产物（已在 .gitignore 中忽略）
└── .runs/                 Playwright 原始产物
```