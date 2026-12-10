// 把 Playwright 录制的 webm 批量转成通用 mp4（H.264），便于剪辑与提交
// 用法：node e2e/convert-videos.mjs
import { execFileSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import ffmpeg from '@ffmpeg-installer/ffmpeg'

const srcDir = path.join(process.cwd(), 'e2e', 'videos')
const outDir = path.join(srcDir, 'mp4')

if (!fs.existsSync(srcDir)) {
  console.error('未找到 e2e/videos 目录，请先运行 npx playwright test 录制。')
  process.exit(1)
}

fs.mkdirSync(outDir, { recursive: true })
const files = fs.readdirSync(srcDir).filter((name) => name.endsWith('.webm'))

if (!files.length) {
  console.error('e2e/videos 下没有 webm 文件。')
  process.exit(1)
}

for (const name of files) {
  const input = path.join(srcDir, name)
  const output = path.join(outDir, name.replace(/\.webm$/, '.mp4'))
  process.stdout.write(`转换 ${name} ... `)
  execFileSync(
    ffmpeg.path,
    [
      '-y',
      '-i',
      input,
      '-c:v',
      'libx264',
      '-preset',
      'medium',
      '-crf',
      '20',
      '-pix_fmt',
      'yuv420p',
      '-movflags',
      '+faststart',
      output,
    ],
    { stdio: 'pipe' },
  )
  const mb = (fs.statSync(output).size / 1024 / 1024).toFixed(2)
  console.log(`完成（${mb} MB）`)
}

console.log(`\n全部完成，输出目录：${outDir}`)