package org.sagacity.quickvo.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * 索引注解渲染:列名按Java字符串字面量转义(含引号/反斜杠的标识符不得产出非法注解)
 */
public class IndexModelTest {

	@Test
	public void columnsShouldBeEscapedForAnnotationLiteral() {
		IndexModel model = new IndexModel();
		model.setColumns(new String[] { "staff_id", "col\"x", "a\\b" });
		model.setSortTypes(new String[] { "ASC", "DESC" });
		assertEquals("\"staff_id\",\"col\\\"x\",\"a\\\\b\"", model.getColumnsAry());
		assertEquals("\"ASC\",\"DESC\"", model.getSortTypesAry());
	}

	@Test
	public void nullSortTypeShouldRenderNullLiteral() {
		IndexModel model = new IndexModel();
		model.setColumns(new String[] { "c1" });
		model.setSortTypes(new String[] { null });
		assertEquals("null", model.getSortTypesAry());
		assertFalse(model.getColumnsAry().contains("\"\""));
	}
}
