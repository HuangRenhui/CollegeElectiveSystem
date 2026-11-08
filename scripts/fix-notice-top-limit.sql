-- =====================================================================
-- 公告置顶收敛脚本（存量数据一次性修正，可重复执行）
--
-- 【背景】
--   新规则：同一角色可见的置顶公告最多 1 条。
--   可见范围按 target_role 计算：
--     ALL      -> 学生 + 教师都可见
--     STUDENT  -> 仅学生可见
--     TEACHER  -> 仅教师可见
--   因此 ALL 与 STUDENT / TEACHER 互斥；学生置顶与教师置顶可以并存。
--
-- 【本脚本做什么】
--   1) 若存在 ALL 置顶，清掉所有 STUDENT / TEACHER 置顶；
--   2) 每个 target_role 内只保留「发布时间最新、id 最大」的一条置顶。
--   执行后每组 target_role 的置顶数都在 0~1 之间，且不会出现 ALL 与
--   角色专属置顶并存，保证任何学生/教师最多看到 1 条置顶。
--
-- 【执行方式】
--   mysql -h<主机> -P3306 -u<用户> -p <应用实际库名> < scripts/fix-notice-top-limit.sql
--   库名以 application-dev.yml / application-prod.yml 的 datasource.url 为准。
--
-- 【幂等性】
--   全部为条件 UPDATE，重复执行不会产生副作用（第二次起命中 0 行）。
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------
-- 1. 有 ALL 置顶时，清掉 STUDENT / TEACHER 的置顶
--    （ALL 对所有人可见，与任何角色专属置顶的可见范围都相交）
-- ---------------------------------------------------------------------
UPDATE notice
SET top_flag   = 0,
    update_time = NOW()
WHERE top_flag = 1
  AND target_role <> 'ALL'
  AND deleted = 0
  AND EXISTS (SELECT 1
              FROM (SELECT id FROM notice
                    WHERE top_flag = 1 AND target_role = 'ALL' AND deleted = 0) t);

-- ---------------------------------------------------------------------
-- 2. 每个 target_role 内只保留最新一条
--    排序口径与列表一致：publish_time 倒序，其次 id 倒序
-- ---------------------------------------------------------------------
UPDATE notice
SET top_flag   = 0,
    update_time = NOW()
WHERE top_flag = 1 AND target_role = 'ALL' AND deleted = 0
  AND id <> (SELECT id
             FROM (SELECT id FROM notice
                   WHERE top_flag = 1 AND target_role = 'ALL' AND deleted = 0
                   ORDER BY IFNULL(publish_time, '1970-01-01 00:00:00') DESC, id DESC
                   LIMIT 1) t);

UPDATE notice
SET top_flag   = 0,
    update_time = NOW()
WHERE top_flag = 1 AND target_role = 'STUDENT' AND deleted = 0
  AND id <> (SELECT id
             FROM (SELECT id FROM notice
                   WHERE top_flag = 1 AND target_role = 'STUDENT' AND deleted = 0
                   ORDER BY IFNULL(publish_time, '1970-01-01 00:00:00') DESC, id DESC
                   LIMIT 1) t);

UPDATE notice
SET top_flag   = 0,
    update_time = NOW()
WHERE top_flag = 1 AND target_role = 'TEACHER' AND deleted = 0
  AND id <> (SELECT id
             FROM (SELECT id FROM notice
                   WHERE top_flag = 1 AND target_role = 'TEACHER' AND deleted = 0
                   ORDER BY IFNULL(publish_time, '1970-01-01 00:00:00') DESC, id DESC
                   LIMIT 1) t);

-- ---------------------------------------------------------------------
-- 3. 结果核对：每行是一个可见范围，数量必须 <= 1
--    学生可见 = ALL + STUDENT，教师可见 = ALL + TEACHER
-- ---------------------------------------------------------------------
SELECT 'ALL 置顶数' AS 项目, COUNT(*) AS 数量
FROM notice WHERE top_flag = 1 AND target_role = 'ALL' AND deleted = 0
UNION ALL
SELECT 'STUDENT 置顶数', COUNT(*)
FROM notice WHERE top_flag = 1 AND target_role = 'STUDENT' AND deleted = 0
UNION ALL
SELECT 'TEACHER 置顶数', COUNT(*)
FROM notice WHERE top_flag = 1 AND target_role = 'TEACHER' AND deleted = 0
UNION ALL
SELECT '未知角色置顶数（应为 0）', COUNT(*)
FROM notice WHERE top_flag = 1 AND target_role NOT IN ('ALL', 'STUDENT', 'TEACHER') AND deleted = 0;
