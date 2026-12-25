package top.hyp.service;

import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import top.hyp.model.dto.Blog;

@Service
@RequiredArgsConstructor
public class PublishSettingsService {
    private final JdbcTemplate db;

    @Value
    public static class Settings {
        boolean appreciation;
        boolean recommend;
        boolean commentEnabled;
        boolean top;
        long version;

        /** 仅在新建时调用。显式 false 表示关闭，和未传值含义不同。 */
        public void fillMissing(Blog blog) {
            if (blog.getAppreciation() == null) blog.setAppreciation(appreciation);
            if (blog.getRecommend() == null) blog.setRecommend(recommend);
            if (blog.getCommentEnabled() == null) blog.setCommentEnabled(commentEnabled);
            if (blog.getTop() == null) blog.setTop(top);
        }
    }

    public Settings current() {
        return db.queryForObject("SELECT appreciation,recommend,comment_enabled,is_top,version "
                + "FROM blog_publish_defaults WHERE id=1", (rs, n) -> new Settings(
                rs.getBoolean("appreciation"), rs.getBoolean("recommend"),
                rs.getBoolean("comment_enabled"), rs.getBoolean("is_top"), rs.getLong("version")));
    }

    /** 单条 SQL 校验版本并写入全部开关，防止旧页面覆盖刚保存的配置。 */
    public boolean save(Settings settings) {
        return db.update("UPDATE blog_publish_defaults SET appreciation=?,recommend=?,comment_enabled=?,"
                        + "is_top=?,version=version+1 WHERE id=1 AND version=?",
                settings.isAppreciation(), settings.isRecommend(), settings.isCommentEnabled(),
                settings.isTop(), settings.getVersion()) == 1;
    }
}
