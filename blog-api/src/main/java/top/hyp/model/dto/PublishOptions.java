package top.hyp.model.dto;

import lombok.Getter;
import lombok.Setter;

/** 公开发布只接收四个开关。null 继承锁定的草稿值，false 表示明确关闭。 */
@Getter
@Setter
public class PublishOptions {
	private Boolean appreciation;
	private Boolean recommend;
	private Boolean commentEnabled;
	private Boolean top;

	public void applyTo(Blog post) {
		if (appreciation != null) post.setAppreciation(appreciation);
		if (recommend != null) post.setRecommend(recommend);
		if (commentEnabled != null) post.setCommentEnabled(commentEnabled);
		if (top != null) post.setTop(top);
	}
}
