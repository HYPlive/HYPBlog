package top.hyp.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import top.hyp.entity.Blog;
import top.hyp.entity.Tag;
import top.hyp.exception.PersistenceException;
import top.hyp.mapper.BlogDraftMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DraftWorkflow {
	private final BlogDraftMapper mapper;
	private final BlogDraftService drafts;
	private final BlogService blogs;
	private final ObjectMapper json;

	// Compare the full editable content, even for two edits within one second.
	public String version(Blog draft) {
		try {
			byte[] data = json.writeValueAsBytes(Arrays.asList(draft.getId(), draft.getUpdateTime(),
					draft.getTitle(), draft.getContent(), draft.getDescription(), draft.getFirstPicture(),
					draft.getCategory(), draft.getWords(), draft.getReadTime(),
					draft.getTags().stream().map(Tag::getId).sorted().collect(Collectors.toList())));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(
					MessageDigest.getInstance("SHA-256").digest(data));
		} catch (JsonProcessingException | NoSuchAlgorithmException e) {
			throw new PersistenceException("无法生成草稿版本", e);
		}
	}

	private Blog lock(Long id, String expected) {
		Blog draft = mapper.lockDraft(id);
		if (draft == null || !version(draft).equals(expected)) {
			throw new PersistenceException("草稿已变更或已发布，请重新读取");
		}
		return draft;
	}

	@Transactional
	public void update(top.hyp.model.dto.Blog changes, String expected) {
		lock(changes.getId(), expected);
		drafts.updateDraft(changes);
	}

	@Transactional
	public void publish(Long id, String expected, boolean comments, boolean recommend, boolean top) {
		Blog draft = lock(id, expected);
		if (!StringUtils.hasText(draft.getTitle()) || !StringUtils.hasText(draft.getContent())
				|| draft.getCategory() == null || draft.getCategory().getId() == null) {
			throw new PersistenceException("发布需要标题、正文和分类");
		}
		// Keep existing tag links and publish the locked record, never client-supplied text.
		top.hyp.model.dto.Blog post = new top.hyp.model.dto.Blog();
		BeanUtils.copyProperties(draft, post);
		PublicationDefaults.apply(post);
		post.setUpdateTime(new Date());
		post.setPublished(true);
		post.setPassword("");
		post.setCommentEnabled(comments);
		post.setRecommend(recommend);
		post.setTop(top);
		blogs.updateBlog(post);
	}
}
