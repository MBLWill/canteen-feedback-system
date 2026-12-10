-- ============================================================
-- 商家账号 + 图片素材路径回填（独立可执行，幂等）
--
-- 为什么需要这个文件：
--   db/full-setup.sql 只建表 + 灌业务数据，不写 sys_user.avatar、
--   canteen_stall.cover_image，也不建商家账号；而后端迁移器看到
--   schema_migrations 里已经有 V11 的记录，就不会再回填一次。
--   结果：重置数据库后，档口卡片只剩「色块 + 首字」占位，
--         商家演示账号 100012 登录报「账号或密码错误」。
--
-- 用法：
--   mysql -uroot -p123456 --default-character-set=utf8mb4 < db/seed-merchant-and-assets.sql
--   （db/full-setup.sql 末尾已并入本文件内容，走全量初始化的不用单独跑）
--
-- 与 canteen-backend/src/main/resources/db/migration/V11__seed_image_avatars.sql
-- 的素材映射规则保持一致：那份供后端启动时自动迁移用，改这里请同步改那份。
-- 全部只在字段为空时回填，不覆盖用户自己上传的头像/封面，可重复执行。
-- ============================================================

USE canteen_feedback;

-- ---------------------------------------------------------------------------
-- 一、商家账号：100012 ~ 100023 依次对应 stall_id 1 ~ 12，密码统一 123456
--     （100011 已被学生账号占用，故从 100012 起）
-- ---------------------------------------------------------------------------
INSERT INTO sys_user (username, password, real_name, role, stall_id, status)
SELECT CONCAT(100011 + s.id), '$2a$10$9a4ogJdOUtpWZADoX3U7c.LtVttldK8A7QsqIxc6dir9UPTmhKIc.',
       CONCAT(s.name, ' 商家'), 'MERCHANT', s.id, 1
FROM canteen_stall s
WHERE s.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_user u
      WHERE u.username = CONCAT(100011 + s.id) AND u.deleted = 0
  );

-- ---------------------------------------------------------------------------
-- 二、学生头像：student01..student60 -> /ui/avatars/10004..10063
--     编号 = 10003 + 学号序号；其中 10036 / 10037 / 10038 是 .png，其余 .jpg
-- ---------------------------------------------------------------------------
UPDATE sys_user
SET avatar = CONCAT('/ui/avatars/', 10003 + CAST(SUBSTRING(username, 8) AS UNSIGNED),
    CASE WHEN (10003 + CAST(SUBSTRING(username, 8) AS UNSIGNED)) IN (10036, 10037, 10038)
         THEN '.png' ELSE '.jpg' END)
WHERE role = 'STUDENT'
  AND username REGEXP '^student[0-9]{2}$'
  AND (avatar IS NULL OR avatar = '');

-- ---------------------------------------------------------------------------
-- 三、管理员 / 食堂经理头像
-- ---------------------------------------------------------------------------
UPDATE sys_user
SET avatar = '/ui/avatars/10002.jpg'
WHERE username = 'admin' AND (avatar IS NULL OR avatar = '');

UPDATE sys_user
SET avatar = '/ui/avatars/10003.jpg'
WHERE username = 'manager' AND (avatar IS NULL OR avatar = '');

-- ---------------------------------------------------------------------------
-- 四、商家 logo：/ui/logo/stall-{stall_id}.webp（1~20 号档口都有对应文件）
-- ---------------------------------------------------------------------------
UPDATE sys_user
SET avatar = CONCAT('/ui/logo/stall-', stall_id, '.webp')
WHERE role = 'MERCHANT'
  AND stall_id BETWEEN 1 AND 20
  AND (avatar IS NULL OR avatar = '');

-- ---------------------------------------------------------------------------
-- 五、档口封面：/ui/stall/stall-{id}.jpg（1~20 号档口都有对应文件）
--     前端美食探索「按档口」、档口详情页的封面图就取这个字段
-- ---------------------------------------------------------------------------
UPDATE canteen_stall
SET cover_image = CONCAT('/ui/stall/stall-', id, '.jpg')
WHERE id BETWEEN 1 AND 20
  AND (cover_image IS NULL OR cover_image = '');
