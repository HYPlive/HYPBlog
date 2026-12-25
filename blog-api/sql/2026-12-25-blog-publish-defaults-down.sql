-- 回滚应用后执行。仅删除全站默认值，已有文章和草稿保存的选项不受影响。
DROP TABLE IF EXISTS blog_publish_defaults;
