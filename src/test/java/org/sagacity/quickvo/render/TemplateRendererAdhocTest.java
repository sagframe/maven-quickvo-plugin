package org.sagacity.quickvo.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * 动态模板按内容复用单测:逐列渲染相同api-doc模板不得使模板缓存无限增长
 */
public class TemplateRendererAdhocTest {

	@Test
	public void adhocTemplatesShouldReuseByContent() {
		TemplateRenderer renderer = new TemplateRenderer("UTF-8");
		String[] keys = { "name" };
		String template = "hello ${name}";
		for (int i = 0; i < 100; i++) {
			assertEquals("hello col" + i, renderer.renderAdhoc(keys, new Object[] { "col" + i }, template));
		}
		// 100次渲染同一模板内容只注册1个
		assertEquals(1, renderer.adhocTemplateCount());
		// 不同模板内容才新增注册
		assertEquals("bye x", renderer.renderAdhoc(keys, new Object[] { "x" }, "bye ${name}"));
		assertEquals(2, renderer.adhocTemplateCount());
	}
}