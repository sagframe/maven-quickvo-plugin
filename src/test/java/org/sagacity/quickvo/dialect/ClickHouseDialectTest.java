package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * ClickHouse方言单测:system.columns的UInt8标记(is_in_primary_key/is_in_partition_key)
 * 以getString读取时驱动可能渲染为"1"或"true",判真不得绑定单一形态;
 * MPP引擎元数据从system.tables的engine/sorting_key/engine_full解析
 */
public class ClickHouseDialectTest {

	private static DbSession openSession(FakeJdbc jdbc) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:clickhouse://localhost:8123/default");
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void columnExtrasShouldAcceptBothUInt8Renderings() throws Exception {
		// 同一列集内混用"1"与"true"两种UInt8渲染:均须正确识别(历史实现只认"1")
		List<Map<String, Object>> rows = new ArrayList<>();
		rows.add(colRow("id", "1", "1", null, null, "UInt64"));
		rows.add(colRow("event_date", "0", "true", null, null, "Date"));
		rows.add(colRow("name", null, "0", null, null, "String"));
		rows.add(colRow("alias_col", "0", "0", "ALIAS", "upper(name)", "String"));
		rows.add(colRow("mat_col", "0", "0", "MATERIALIZED", "id % 2", "UInt8"));
		FakeJdbc jdbc = new FakeJdbc("ClickHouse", 25, null);
		jdbc.setRows(rows);
		try (DbSession db = openSession(jdbc)) {
			Map<String, TableColumnMeta> extras = new ClickHouseDialect(DbType.CLICKHOUSE).columnExtras(db, "t_event");
			assertTrue(extras.get("id").getIsPrimaryKey(), "getString='1'的主键标记须识别");
			assertTrue(extras.get("id").getPartitionKey(), "getString='1'的分区键标记须识别");
			assertTrue(extras.get("event_date").getPartitionKey(), "getString='true'的分区键标记须识别");
			assertFalse(extras.get("event_date").getIsPrimaryKey());
			assertFalse(extras.get("name").getPartitionKey(), "null/'0'不得误判为标记");
			assertFalse(extras.get("name").getIsPrimaryKey());
			// CK计算列形态:ALIAS=虚拟(查询时计算),MATERIALIZED=物化(写入时计算)
			assertEquals(1, extras.get("alias_col").getGeneratedType());
			assertEquals(2, extras.get("mat_col").getGeneratedType());
			assertEquals("upper(name)", extras.get("alias_col").getColDefault());
		}
	}

	@Test
	public void emptyDefaultExpressionShouldNormalizeToNull() throws Exception {
		// DEFAULT_EXPRESSION空串是"未声明DEFAULT",模板渲染defaultValue=""语义不符,须归一null
		List<Map<String, Object>> rows = new ArrayList<>();
		rows.add(colRow("plain", "0", "0", "", "", "String"));
		FakeJdbc jdbc = new FakeJdbc("ClickHouse", 25, null);
		jdbc.setRows(rows);
		try (DbSession db = openSession(jdbc)) {
			Map<String, TableColumnMeta> extras = new ClickHouseDialect(DbType.CLICKHOUSE).columnExtras(db, "t_plain");
			assertNull(extras.get("plain").getColDefault());
		}
	}

	@Test
	public void mppTableInfoShouldParseEngineOrderByAndEngineArgs() throws Exception {
		// system.tables两段查询:engine/sorting_key/primary_key + engine_full(带参数引擎)
		FakeJdbc jdbc = new FakeJdbc("ClickHouse", 25, null);
		jdbc.setRowSets(List.of(
				List.of(positional("ReplacingMergeTree", "id, event_date", "id")),
				List.of(positional("ReplacingMergeTree(ver) ORDER BY (id, event_date)"))));
		try (DbSession db = openSession(jdbc)) {
			MppTableInfo info = new ClickHouseDialect(DbType.CLICKHOUSE).getMppTableInfo(db, "t_merge");
			assertEquals("ReplacingMergeTree", info.engine());
			assertEquals("ver", info.engineArgs(), "engine_full中提取引擎参数");
			assertArrayEquals(new String[] { "id", "event_date" }, info.orderBy());
		}
	}

	@Test
	public void mppTableInfoShouldReturnNullWhenTableMissing() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("ClickHouse", 25, null);
		jdbc.setRows(List.of());
		try (DbSession db = openSession(jdbc)) {
			assertNull(new ClickHouseDialect(DbType.CLICKHOUSE).getMppTableInfo(db, "t_missing"));
		}
	}

	private static Map<String, Object> colRow(String name, String primaryKey, String partitionKey, String defaultKind,
			String defaultExpression, String type) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("COLUMN_NAME", name);
		row.put("PRIMARY_KEY", primaryKey);
		row.put("PARTITION_KEY", partitionKey);
		row.put("DEFAULT_KIND", defaultKind);
		row.put("DEFAULT_EXPRESSION", defaultExpression);
		row.put("TYPE", type);
		return row;
	}

	/** 按列序号构造行(rs.getString(1)/(2)形式的定位访问) */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> positional(Object... values) {
		Map<Object, Object> row = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i++) {
			row.put(i + 1, values[i]);
		}
		return (Map<String, Object>) (Map<?, ?>) row;
	}
}
