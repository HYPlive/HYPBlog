package top.hyp.service;

import org.springframework.util.StringUtils;
import top.hyp.model.dto.Blog;
import top.hyp.util.markdown.MarkdownUtils;

public final class PublicationDefaults {
	private PublicationDefaults() {}

	public static void apply(Blog post) {
		if (!StringUtils.hasText(post.getDescription())) {
			post.setDescription(MarkdownUtils.markdownToDescription(post.getContent(), 200));
		}
		if (!StringUtils.hasText(post.getFirstPicture())) {
			String image = MarkdownUtils.markdownToFirstImage(post.getContent());
			post.setFirstPicture(StringUtils.hasText(image) ? image : "https://hyptest.cn/img/1.jpg");
		}
	}
}
