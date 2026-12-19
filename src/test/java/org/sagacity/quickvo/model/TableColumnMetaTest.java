package org.sagacity.quickvo.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * 列元信息健壮性:未知类型的TYPE_NAME可能为null(驱动/衍生库),不得NPE
 */
public class TableColumnMetaTest {

	@Test
	public void nullTypeNameShouldBeTolerated() {
		TableColumnMeta meta = new TableColumnMeta();
		meta.setTypeName(null);
		assertNull(meta.getTypeName());
	}

	@Test
	public void typeNameShouldStripPrecisionAndNullableWrapper() {
		// clickhouse的Nullable(String)与带精度的类型名需归一为可匹配的原始名
		TableColumnMeta meta = new TableColumnMeta();
		meta.setTypeName("Nullable(String)");
		assertEquals("String", meta.getTypeName());
		TableColumnMeta decimal = new TableColumnMeta();
		decimal.setTypeName("Decimal(10,2)");
		assertEquals("Decimal", decimal.getTypeName());
	}

	@Test
	public void typeNameShouldUnwrapClickHouseLowCardinality() {
		// LowCardinality是包装类型:直接按"("截断会丢失内层类型,数值/日期列被兜底成String
		TableColumnMeta meta = new TableColumnMeta();
		meta.setTypeName("LowCardinality(Nullable(UInt64))");
		assertEquals("UInt64", meta.getTypeName());
		TableColumnMeta str = new TableColumnMeta();
		str.setTypeName("LowCardinality(String)");
		assertEquals("String", str.getTypeName());
		TableColumnMeta decimal = new TableColumnMeta();
		decimal.setTypeName("LowCardinality(Decimal(10,2))");
		assertEquals("Decimal", decimal.getTypeName());
		// 包装顺序相反时也要解到最内层
		TableColumnMeta reverse = new TableColumnMeta();
		reverse.setTypeName("Nullable(LowCardinality(String))");
		assertEquals("String", reverse.getTypeName());
	}
}
