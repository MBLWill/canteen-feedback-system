package com.qmz.canteen.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 图片素材路径自愈：每次启动都把失效的头像 / 档口封面路径修回仓库自带的素材图。
 * <p>
 * 为什么需要它：
 * <ul>
 *   <li>{@code db/full-setup.sql} 重置数据库后 avatar / cover_image 会变空；</li>
 *   <li>迁移器只会执行一次 V11 回填（schema_migrations 里有记录就不再跑），
 *       所以「重置库」或「换一份旧库」之后图片路径不会自动补回来；</li>
 *   <li>老库里可能还指着上一版已经删掉的 {@code /uploads/xxx.jpg}，文件没了就是裂图。</li>
 * </ul>
 * 这些都会表现为「更新项目后商家 logo、学生头像、档口封面加载不出来」。
 * <p>
 * 处理策略（全部幂等，只补不覆盖）：
 * <ol>
 *   <li>字段为空 → 按 id / 学号 / 档口编号推出仓库内素材的规范路径填回去；</li>
 *   <li>字段指向 {@code /uploads/} 下的文件但磁盘上已不存在 → 同样改回规范路径。</li>
 * </ol>
 * 用户自己上传且文件仍在的图片不会被改动。
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class AssetPathHealer implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    /** 运行时上传目录，与 start-backend.bat 的工作目录约定一致（canteen-backend/uploads） */
    @Value("${canteen.upload-dir:uploads}")
    private String uploadDir;

    @Value("${canteen.asset-heal.enabled:true}")
    private boolean enabled;

    public AssetPathHealer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("图片素材路径自愈已关闭（canteen.asset-heal.enabled=false）");
            return;
        }
        int repaired = 0;
        try {
            repaired += fillBlankAvatars();
            repaired += fillBlankCovers();
            repaired += repairDanglingUploadRefs("sys_user", "avatar", true);
            repaired += repairDanglingUploadRefs("canteen_stall", "cover_image", false);
        } catch (Exception e) {
            // 自愈失败不能影响启动，图片相关功能降级即可
            log.warn("图片素材路径自愈失败（不影响启动）：{}", e.getMessage());
            return;
        }
        if (repaired > 0) {
            log.info("图片素材路径自愈完成：修复 {} 处失效的头像 / 档口封面", repaired);
        } else {
            log.debug("图片素材路径自愈：无需修复");
        }
    }

    /** 学生 / 管理员 / 商家 的头像为空时补规范路径 */
    private int fillBlankAvatars() {
        int n = 0;
        // 学生：student01..student60 -> /ui/avatars/10004..10063，其中 10036/37/38 是 .png
        n += jdbcTemplate.update("""
                UPDATE sys_user
                SET avatar = CONCAT('/ui/avatars/', 10003 + CAST(SUBSTRING(username, 8) AS UNSIGNED),
                    CASE WHEN (10003 + CAST(SUBSTRING(username, 8) AS UNSIGNED)) IN (10036, 10037, 10038)
                         THEN '.png' ELSE '.jpg' END)
                WHERE role = 'STUDENT'
                  AND username REGEXP '^student[0-9]{2}$'
                  AND (avatar IS NULL OR avatar = '')
                """);
        n += jdbcTemplate.update(
                "UPDATE sys_user SET avatar = '/ui/avatars/10002.jpg' WHERE username = 'admin' AND (avatar IS NULL OR avatar = '')");
        n += jdbcTemplate.update(
                "UPDATE sys_user SET avatar = '/ui/avatars/10003.jpg' WHERE username = 'manager' AND (avatar IS NULL OR avatar = '')");
        // 商家 logo：/ui/logo/stall-{stall_id}.webp
        n += jdbcTemplate.update("""
                UPDATE sys_user
                SET avatar = CONCAT('/ui/logo/stall-', stall_id, '.webp')
                WHERE role = 'MERCHANT'
                  AND stall_id BETWEEN 1 AND 20
                  AND (avatar IS NULL OR avatar = '')
                """);
        return n;
    }

    /** 档口封面为空时补规范路径 */
    private int fillBlankCovers() {
        return jdbcTemplate.update("""
                UPDATE canteen_stall
                SET cover_image = CONCAT('/ui/stall/stall-', id, '.jpg')
                WHERE id BETWEEN 1 AND 20
                  AND (cover_image IS NULL OR cover_image = '')
                """);
    }

    /**
     * 字段指向 /uploads/ 下已不存在的文件时，改回仓库自带的规范素材路径。
     *
     * @param avatarColumn true 表示该列是用户头像（按角色推路径），false 表示档口封面
     */
    private int repairDanglingUploadRefs(String table, String column, boolean avatarColumn) {
        List<java.util.Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, `" + column + "` AS p FROM `" + table + "` WHERE `" + column + "` LIKE '%/uploads/%'");
        if (rows.isEmpty()) {
            return 0;
        }
        int fixed = 0;
        for (java.util.Map<String, Object> row : rows) {
            Object pathValue = row.get("p");
            if (pathValue == null || !isUploadFileMissing(pathValue.toString())) {
                continue;
            }
            long id = ((Number) row.get("id")).longValue();
            String canonical = avatarColumn ? canonicalAvatar(id) : "/ui/stall/stall-" + id + ".jpg";
            if (canonical == null) {
                continue;
            }
            fixed += jdbcTemplate.update(
                    "UPDATE `" + table + "` SET `" + column + "` = ? WHERE id = ?", canonical, id);
        }
        return fixed;
    }

    private boolean isUploadFileMissing(String path) {
        String filename = path.substring(path.lastIndexOf('/') + 1);
        if (filename.isEmpty()) {
            return true;
        }
        Path uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        // 上传目录根本不存在时（例如从别的目录用 jar 启动、工作目录不对），
        // 无法判断文件是否真的丢失，此时宁可不改，避免把用户上传的图误换成默认图
        if (!Files.isDirectory(uploadRoot)) {
            return false;
        }
        return !Files.exists(uploadRoot.resolve(filename));
    }

    /** 用户头像的规范路径，返回 null 表示该用户没有对应素材 */
    private String canonicalAvatar(long userId) {
        List<java.util.Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT username, role, stall_id FROM sys_user WHERE id = ?", userId);
        if (rows.isEmpty()) {
            return null;
        }
        java.util.Map<String, Object> u = rows.get(0);
        String role = String.valueOf(u.get("role"));
        String username = String.valueOf(u.get("username"));
        if ("MERCHANT".equals(role)) {
            Object stallId = u.get("stall_id");
            return stallId == null ? null : "/ui/logo/stall-" + stallId + ".webp";
        }
        if ("admin".equals(username)) {
            return "/ui/avatars/10002.jpg";
        }
        if ("manager".equals(username)) {
            return "/ui/avatars/10003.jpg";
        }
        if ("STUDENT".equals(role) && username.matches("^student[0-9]{2}$")) {
            int no = 10003 + Integer.parseInt(username.substring(7));
            String ext = (no == 10036 || no == 10037 || no == 10038) ? ".png" : ".jpg";
            return "/ui/avatars/" + no + ext;
        }
        return null;
    }
}
