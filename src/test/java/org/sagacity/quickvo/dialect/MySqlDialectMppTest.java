package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
 * MySqlDialect的MPP表引擎元数据解析单测(FakeJdbc喂SHOW CREATE TABLE回显文本):
 * Doris/StarRocks的ENGINE=OLAP建表语句解析keyModel/DISTRIBUTED BY/BUCKETS/PROPERTIES,
 * 普通mysql表返回null;分区兜底走SHOW CREATE的PARTITION BY子句
 */
public class MySqlDialectMppTest {

	/** Doris 4.1.3真实SHOW CREATE回显形态(环境默认属性+用户显式bloom filter) */
	private static final String DORIS_SHOW_CREATE = """
			CREATE TABLE `QS_TRADE` (
			  `TRADE_ID` bigint NOT NULL,
			  `TRADE_DATE` date NOT NULL
			) ENGINE=OLAP
			UNIQUE KEY(`TRADE_ID`, `TRADE_DATE`)
			COMMENT '交易表'
			DISTRIBUTED BY HASH(`TRADE_ID`) BUCKETS 10
			PROPERTIES (
			"replication_allocation" = "tag.location.default: 1",
			"min_load_replica_num" = "-1",
			"bloom_filter_columns" = "TRADE_ID",
			"is_being_synced" = "false",
			"storage_medium" = "hdd",
			"storage_format" = "V2",
			"inverted_index_storage_format" = "V3",
			"enable_unique_key_merge_on_write" = "true",
			"light_schema_change" = "true",
			"disable_auto_compaction" = "false",
			"group_commit_interval_ms" = "10000",
			"group_commit_data_bytes" = "134217728",
			"enable_mow_light_delete" = "false"
			);""";

	private static DbSession openSession(FakeJdbc jdbc) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:mysql://localhost:3306/dbA");
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void mppTableInfoShouldParseDorisShowCreate() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		jdbc.setRows(List.of(positional("QS_TRADE", DORIS_SHOW_CREATE)));
		try (DbSession db = openSession(jdbc)) {
			MppTableInfo info = new MySqlDialect(DbType.MYSQL).getMppTableInfo(db, "QS_TRADE");
			assertEquals("OLAP", info.engine());
			assertEquals("UNIQUE", info.keyModel());
			assertArrayEquals(new String[] { "TRADE_ID", "TRADE_DATE" }, info.orderBy());
			assertArrayEquals(new String[] { "TRADE_ID" }, info.distributedBy());
			assertEquals(10, info.buckets());
			// 环境默认属性(含Doris 4.x的enable_mow_light_delete回显)过滤,用户显式属性保留
			assertArrayEquals(new String[] { "bloom_filter_columns=TRADE_ID" }, info.properties());
		}
	}

	@Test
	public void mppTableInfoShouldReturnNullForPlainMysqlTable() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		jdbc.setRows(List.of(positional("STAFF",
				"CREATE TABLE `STAFF` (\n  `STAFF_ID` int NOT NULL\n) ENGINE=InnoDB")));
		try (DbSession db = openSession(jdbc)) {
			assertNull(new MySqlDialect(DbType.MYSQL).getMppTableInfo(db, "STAFF"));
		}
	}

	@Test
	public void partitionShouldFallBackToShowCreateWhenPartitionsViewEmpty() throws Exception {
		// StarRocks等PARTITIONS视图不填充:空结果须退化到SHOW CREATE的PARTITION BY子句
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		jdbc.setRowSets(List.of(
				List.of(),
				List.of(positional("QS_TRADE", DORIS_SHOW_CREATE
						.replace("DISTRIBUTED BY", "PARTITION BY RANGE (TRADE_DATE)\nDISTRIBUTED BY")))));
		try (DbSession db = openSession(jdbc)) {
			TablePartition partition = new MySqlDialect(DbType.MYSQL).getTablePartition(db, "QS_TRADE");
			assertEquals("RANGE", partition.strategy());
			assertEquals("TRADE_DATE", partition.expression());
			assertTrue(partition.defs().isEmpty(), "分区明细查询无行时空表处理");
		}
	}

	/** 按列序号构造行(SHOW CREATE TABLE的rs.getString(2)定位访问) */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> positional(Object... values) {
		Map<Object, Object> row = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i++) {
			row.put(i + 1, values[i]);
		}
		return (Map<String, Object>) (Map<?, ?>) row;
	}
}
