package top.hyp.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import top.hyp.entity.Category;
import top.hyp.mapper.BlogDraftMapper;
import top.hyp.model.dto.Blog;
import top.hyp.service.CategoryService;
import top.hyp.service.PublishSettingsService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class BlogDraftServiceTest {
	private final BlogDraftServiceImpl service = new BlogDraftServiceImpl();
	private final Blog draft = new Blog();

	@BeforeEach
	void setUp() {
		service.blogDraftMapper = mock(BlogDraftMapper.class);
		service.publishSettings = mock(PublishSettingsService.class);
		when(service.publishSettings.current()).thenReturn(new PublishSettingsService.Settings(false, false, false, false, 1));
		service.categoryService = mock(CategoryService.class);
		when(service.categoryService.getCategoryByName("未分类")).thenReturn(new Category());
		when(service.blogDraftMapper.saveDraft(draft)).thenReturn(1);
		when(service.blogDraftMapper.updateDraft(draft)).thenReturn(1);
		draft.setId(7L);
	}

	@Test
	void defaultsOnlyMissingOptionsOnCreation() {
		draft.setAppreciation(true);
		draft.setTop(true);
		service.saveDraft(draft);
		assertEquals(true, draft.getAppreciation());
		assertEquals(true, draft.getTop());
		assertEquals(false, draft.getRecommend());
		assertEquals(false, draft.getCommentEnabled());
		draft.setCommentEnabled(true);
		service.updateDraft(draft);
		assertEquals(true, draft.getCommentEnabled());
	}

	@Test
	void replacesPlaceholderWhenAnImageIsAddedLater() {
		draft.setFirstPicture("");
		draft.setContent("正文");
		service.saveDraft(draft);
		assertEquals("https://hyptest.cn/img/1.jpg", draft.getFirstPicture());
		assertEquals("", draft.getDescription());

		draft.setContent("![图](https://example.org/a.jpg) ![图](https://example.org/b.jpg)");
		service.updateDraft(draft);
		assertEquals("https://example.org/a.jpg", draft.getFirstPicture());
	}

	@Test
	void keepsCustomPictureOnSaveAndUpdate() {
		draft.setFirstPicture("https://example.org/custom.jpg");
		draft.setContent("![图](https://example.org/other.jpg)");
		service.saveDraft(draft);
		service.updateDraft(draft);
		assertEquals("https://example.org/custom.jpg", draft.getFirstPicture());
	}

	@Test
	void usesFirstRealImageInDocumentOrder() {
		draft.setContent("```md\n![示例](sample.png)\n```\n\n"
				+ "<img src='https://example.org/first.jpg'>\n\n![第二张](second.jpg)");
		service.saveDraft(draft);
		assertEquals("https://example.org/first.jpg", draft.getFirstPicture());
	}

	@Test
	void fillsMissingPictureOnEmptyDraft() {
		service.saveDraft(draft);
		assertEquals("https://hyptest.cn/img/1.jpg", draft.getFirstPicture());
	}
}
