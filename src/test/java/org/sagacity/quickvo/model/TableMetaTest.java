package org.sagacity.quickvo.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.utils.StringUtil;

/**
 * 表备注必须保留原始内容(尤其双引号),由生成阶段统一做Java字面量转义;
 * 历史上setter会把双引号替换成单引号,造成表注释静默失真。
 */
public class TableMetaTest {

	@Test
	public void tableRemarkShouldKeepDoubleQuotesAndBackslash() {
		TableMeta meta = new TableMeta();
		meta.setTableRemark("客户\"表\\路径");
		assertEquals("客户\"表\\路径", meta.getTableRemark());
		// 后续统一转义后应是合法Java字符串字面量内容(与字段备注同一规则)
		assertEquals("客户\\\"表\\\\路径", StringUtil.escapeComment(meta.getTableRemark()));
	}

	@Test
	public void nullTableRemarkShouldStayNull() {
		TableMeta meta = new TableMeta();
		meta.setTableRemark(null);
		assertNull(meta.getTableRemark());
	}
}
