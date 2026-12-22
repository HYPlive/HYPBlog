package top.hyp.service;

import org.springframework.util.StringUtils;
import top.hyp.model.dto.Blog;
import top.hyp.util.markdown.MarkdownUtils;

public final class PublicationDefaults {
	private static final String DEFAULT_FIRST_PICTURE = "https://hyptest.cn/img/1.jpg";

	private PublicationDefaults() {}

	public static void apply(Blog post) {
		if (!StringUtils.hasText(post.getDescription())) {
			post.setDescription(MarkdownUtils.markdownToDescription(post.getContent(), 200));
		}
		applyFirstPicture(post);
	}

	public static void applyFirstPicture(Blog post) {
		// 与 CMS 一致：默认图是占位图，后续插入正文图片时允许替换。
		String picture = post.getFirstPicture();
		if (StringUtils.hasText(picture) && !DEFAULT_FIRST_PICTURE.equals(picture)) {
			return;
		}
		String image = MarkdownUtils.markdownToFirstImage(post.getContent());
		post.setFirstPicture(StringUtils.hasText(image) ? image : DEFAULT_FIRST_PICTURE);
	}
}
