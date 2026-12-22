package top.hyp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import top.hyp.entity.Blog;
import top.hyp.entity.Category;
import top.hyp.entity.Tag;
import top.hyp.exception.PersistenceException;
import top.hyp.mapper.BlogDraftMapper;
import top.hyp.service.BlogDraftService;
import top.hyp.service.BlogService;
import top.hyp.service.DraftWorkflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DraftWorkflowTest {
	private final BlogDraftMapper mapper = mock(BlogDraftMapper.class);
	private final BlogService blogs = mock(BlogService.class);
	private final BlogDraftService drafts = mock(BlogDraftService.class);
	private final DraftWorkflow workflow = new DraftWorkflow(mapper, drafts, blogs, new ObjectMapper());

	private Blog draft() {
		Blog draft = new Blog();
		draft.setId(7L);
		draft.setTitle("标题");
		draft.setContent("正文");
		draft.setCategory(new Category());
		draft.getCategory().setId(1L);
		when(mapper.lockDraft(7L)).thenReturn(draft);
		return draft;
	}

	@Test
	void publishesExistingRowWithDefaults() {
		Blog draft = draft();
		workflow.publish(7L, workflow.version(draft), true, false, true);
		ArgumentCaptor<top.hyp.model.dto.Blog> saved = ArgumentCaptor.forClass(top.hyp.model.dto.Blog.class);
		verify(blogs).updateBlog(saved.capture());
		assertEquals(7L, saved.getValue().getId());
		assertEquals("正文", saved.getValue().getDescription());
		assertEquals("https://hyptest.cn/img/1.jpg", saved.getValue().getFirstPicture());
		assertTrue(saved.getValue().getPublished());
		assertTrue(saved.getValue().getCommentEnabled());
		assertTrue(saved.getValue().getTop());
		assertFalse(saved.getValue().getRecommend());
	}

	@Test
	void refusesStaleEditsAndPublishedRows() {
		Blog draft = draft();
		String version = workflow.version(draft);
		Tag tag = new Tag();
		tag.setId(2L);
		draft.getTags().add(tag);
		top.hyp.model.dto.Blog edit = new top.hyp.model.dto.Blog();
		edit.setId(7L);
		assertThrows(PersistenceException.class, () -> workflow.update(edit, version));
		assertThrows(PersistenceException.class, () -> workflow.publish(7L, version, true, true, true));
		when(mapper.lockDraft(7L)).thenReturn(null);
		assertThrows(PersistenceException.class, () -> workflow.publish(7L, version, true, true, true));
		verifyNoInteractions(blogs, drafts);
	}
}
