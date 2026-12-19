package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * SqlServer方言表分区单测:sys.indexes/partition_schemes关联提取分区键,
 * boundary_value_on_right决定RANGE RIGHT/LEFT,分区函数边界值按boundary_id序取
 */
public class SqlServerDialectPartitionTest {

	@Test
	public void tablePartitionShouldAssembleStrategyAndBoundaries() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Microsoft SQL Server", 16, null);
		// 查询1:分区键列+函数id+边界方向;查询2:sys.partition_range_values边界值明细
		jdbc.setRowSets(List.of(
				List.of(positional("trade_date", 100, Boolean.TRUE)),
				List.of(positional(1, "2026-01-01T00:00:00.000"), positional(2, "100"))));
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:sqlserver://localhost:1434;databaseName=master");
		config.setSchema("dbo");
		try (DbSession db = new DbSession(jdbc.connection(), config)) {
			TablePartition partition = new SqlServerDialect(DbType.SQLSERVER).getTablePartition(db, "QS_TRADE");
			assertEquals("RANGE RIGHT", partition.strategy());
			assertEquals("RANGE (trade_date)", partition.expression());
			// 边界值按ISO8601文本格式化:日期加引号,数值原样
			assertEquals(2, partition.defs().size());
			assertEquals("b1", partition.defs().get(0).getName());
			assertEquals("'2026-01-01T00:00:00.000'", partition.defs().get(0).getValue());
			assertEquals("b2", partition.defs().get(1).getName());
			assertEquals("100", partition.defs().get(1).getValue());
		}
		// 边界明细按分区函数id绑定(int参数)
		FakeJdbc.Stmt boundaryQuery = jdbc.statements.get(1);
		assertTrue(boundaryQuery.sql.contains("sys.partition_range_values"), boundaryQuery.sql);
		assertEquals("100", boundaryQuery.params.get(1));
	}

	@Test
	public void tablePartitionShouldReturnNullWhenNotPartitioned() throws Exception {
		// 非分区表无分区方案,关联落空(0行)
		FakeJdbc jdbc = new FakeJdbc("Microsoft SQL Server", 16, null);
		jdbc.setRows(List.of());
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:sqlserver://localhost:1434;databaseName=master");
		try (DbSession db = new DbSession(jdbc.connection(), config)) {
			assertNull(new SqlServerDialect(DbType.SQLSERVER).getTablePartition(db, "QS_STAFF"));
		}
	}

	/** 按列序号构造行(rs.getString(1)/getInt(2)形式的定位访问) */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> positional(Object... values) {
		Map<Object, Object> row = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i++) {
			row.put(i + 1, values[i]);
		}
		return (Map<String, Object>) (Map<?, ?>) row;
	}
}
