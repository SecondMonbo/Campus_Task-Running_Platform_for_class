# 演示数据复位脚本：每次录制前跑一次，让 6 段视频的基线一致
# 只影响本地演示库 campus_task_platform，不会动代码与远程仓库
param(
  [string]$Psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe',
  [string]$Database = 'campus_task_platform',
  [string]$User = 'campus_dev',
  [string]$Password = 'campusdev'
)

$env:PGPASSWORD = $Password

$sql = @'
BEGIN;

-- 1. 清理上一轮录屏产生的演示任务（标题带【演示】前缀）
CREATE TEMP TABLE demo_task ON COMMIT DROP AS
  SELECT task_id FROM task WHERE title LIKE '【演示】%';

DELETE FROM complaint_actions
 WHERE complaint_id IN (
   SELECT complaint_id FROM complaints
    WHERE task_id IN (SELECT task_id FROM demo_task)
       OR description LIKE '%约定时间已过两小时%'
       OR description LIKE '%CSRF%'
 );

DELETE FROM complaints
 WHERE task_id IN (SELECT task_id FROM demo_task)
    OR description LIKE '%约定时间已过两小时%'
    OR description LIKE '%CSRF%';

DELETE FROM task_review       WHERE task_id IN (SELECT task_id FROM demo_task);
DELETE FROM task_operation_log WHERE task_id IN (SELECT task_id FROM demo_task);
DELETE FROM wallet_transaction WHERE task_id IN (SELECT task_id FROM demo_task);
DELETE FROM notification       WHERE related_task_id IN (SELECT task_id FROM demo_task);
DELETE FROM task               WHERE task_id IN (SELECT task_id FROM demo_task);

-- 2. 清理录屏发布的系统公告通知
DELETE FROM notification
 WHERE type = 'SYSTEM'
   AND title IN ('期末考试周跑腿服务时间调整通知');

-- 3. 复位信用分：管理员 80 / 发布者 80 / 跑腿员 83
UPDATE credit_score SET score = 80 WHERE user_id = 1;
UPDATE credit_score SET score = 80 WHERE user_id = 2;
UPDATE credit_score SET score = 83 WHERE user_id = 3;

-- 4. 复位钱包余额与冻结额
UPDATE wallet_account SET available_balance = 100, frozen_balance = 0  WHERE user_id = 1;
UPDATE wallet_account SET available_balance = 73,  frozen_balance = 22 WHERE user_id = 2;
UPDATE wallet_account SET available_balance = 205, frozen_balance = 0  WHERE user_id = 3;

COMMIT;
'@

$env:PGCLIENTENCODING = 'UTF8'
$sqlFile = Join-Path $env:TEMP 'campus-reset-demo.sql'
[System.IO.File]::WriteAllText($sqlFile, $sql, (New-Object System.Text.UTF8Encoding($false)))

& $Psql -h localhost -U $User -d $Database -v ON_ERROR_STOP=1 -f $sqlFile
if ($LASTEXITCODE -ne 0) {
  Write-Host '复位失败，请检查数据库连接与密码。' -ForegroundColor Red
  exit 1
}

& $Psql -h localhost -U $User -d $Database -c "select user_id, score from credit_score order by user_id;" -c "select user_id, available_balance, frozen_balance from wallet_account order by user_id;"
Write-Host '演示数据已复位。' -ForegroundColor Green