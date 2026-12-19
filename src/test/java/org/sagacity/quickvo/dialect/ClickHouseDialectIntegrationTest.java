package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * ClickHouse方言真库回归(需clickhouse容器,不可达时跳过):
 * 1) system.columns的UInt8标记(is_in_primary_key/is_in_partition_key)随驱动渲染形态
 *    ("1"/"true")变化,判真须两者都兼容——同时打印驱动实际渲染形态锁定事实;
 * 2) ReplacingMergeTree(ver)的引擎参数/ORDER BY/主键/分区表达式提取
 */
public class ClickHouseDialectIntegrationTest {

	private static final String URL = System.getProperty("quickvo.test.ch.url",
			"jdbc:clickhouse://localhost:8123/default");
	private static final String USER = System.getProperty("quickvo.test.ch.user", "sqltoy");
	private static final String PASSWORD = System.getProperty("quickvo.test.ch.password", "Sqltoy@2026");

	@Test
	public void columnFlagsAndMppInfoAgainstRealServer() throws Exception {
		Assumptions.assumeTrue(reachable(), "ClickHouse不可达,跳过方言真库回归");
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			st.execute("DROP TABLE IF EXISTS qv_it_ch");
			// ReplacingMergeTree(ver)的ver是版本列,须在表定义中声明
			st.execute("CREATE TABLE qv_it_ch (id UInt64, event_date Date, name String, ver UInt64,"
					+ " alias_col String ALIAS upper(name), mat_col UInt64 MATERIALIZED id % 2)"
					+ " ENGINE = ReplacingMergeTree(ver)"
					+ " PARTITION BY toYYYYMM(event_date)"
					+ " ORDER BY (id, event_date)"
					+ " PRIMARY KEY (id)");
			// 驱动对UInt8列的getString实际渲染形态(历史实现曾硬编码只认"1")
			try (ResultSet rs = st.executeQuery(
					"SELECT name, is_in_primary_key, is_in_partition_key FROM system.columns"
							+ " WHERE database = 'default' AND table = 'qv_it_ch' ORDER BY position")) {
				while (rs.next()) {
					System.out.println("[clickhouse] column=" + rs.getString(1)
							+ " is_in_primary_key(getString)=" + rs.getString(2)
							+ " is_in_partition_key(getString)=" + rs.getString(3));
				}
			}
			try {
				DataSourceModel config = new DataSourceModel();
				config.setUrl(URL);
				config.setDriver("com.clickhouse.jdbc.ClickHouseDriver");
				config.setUsername(USER);
				config.setPassword(PASSWORD);
				try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
						DbSession db = new DbSession(conn, config)) {
					ClickHouseDialect dialect = new ClickHouseDialect(db.getDbType());

					Map<String, TableColumnMeta> extras = dialect.columnExtras(db, "qv_it_ch");
					assertTrue(extras.get("id").getIsPrimaryKey(), "id须标记为主键(is_in_primary_key)");
					assertFalse(extras.get("id").getPartitionKey());
					assertTrue(extras.get("event_date").getPartitionKey(), "event_date须标记为分区键");
					assertFalse(extras.get("event_date").getIsPrimaryKey());
					assertEquals(1, extras.get("alias_col").getGeneratedType(), "ALIAS为虚拟生成列");
					assertEquals(2, extras.get("mat_col").getGeneratedType(), "MATERIALIZED为物化生成列");

					List<String> pks = dialect.getPrimaryKeys(db, "qv_it_ch");
					assertEquals(List.of("id"), pks);

					TablePartition partition = dialect.getTablePartition(db, "qv_it_ch");
					assertEquals("RANGE", partition.strategy());
					assertEquals("toYYYYMM(event_date)", partition.expression());

					MppTableInfo mpp = dialect.getMppTableInfo(db, "qv_it_ch");
					assertEquals("ReplacingMergeTree", mpp.engine());
					assertEquals("ver", mpp.engineArgs(), "engine_full中提取ReplacingMergeTree的ver参数");
					assertArrayEquals(new String[] { "id", "event_date" }, mpp.orderBy());
				}
			} finally {
				try (Statement st2 = ddl.createStatement()) {
					st2.execute("DROP TABLE IF EXISTS qv_it_ch");
				} catch (Exception ignore) {
					// 清理失败不掩盖原始断言失败
				}
			}
		}
	}

	private boolean reachable() {
		try {
			Class.forName("com.clickhouse.jdbc.ClickHouseDriver");
		} catch (Exception e) {
			return false;
		}
		try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD)) {
			return conn.isValid(2);
		} catch (Exception e) {
			return false;
		}
	}
}
