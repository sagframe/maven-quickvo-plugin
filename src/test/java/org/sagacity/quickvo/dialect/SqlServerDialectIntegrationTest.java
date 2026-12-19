package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * SqlServer方言分区真库回归(需sqlserver容器,不可达时跳过):
 * 分区函数boundary_value_on_right决定RANGE RIGHT/LEFT,分区键列经columnExtras回标,
 * 边界值明细按boundary_id序取(sys.partition_range_values)
 */
public class SqlServerDialectIntegrationTest {

	private static final String URL = System.getProperty("quickvo.test.mssql.url",
			"jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true;databaseName=master");
	private static final String USER = System.getProperty("quickvo.test.mssql.user", "sa");
	private static final String PASSWORD = System.getProperty("quickvo.test.mssql.password", "Sqltoy@2026");

	@Test
	public void partitionAgainstRealServer() throws Exception {
		Assumptions.assumeTrue(reachable(), "SqlServer不可达,跳过方言真库回归");
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			cleanup(st);
			st.execute("CREATE PARTITION FUNCTION qv_it_pf (date) AS RANGE RIGHT FOR VALUES ('2026-01-01','2026-07-01')");
			st.execute("CREATE PARTITION SCHEME qv_it_ps AS PARTITION qv_it_pf ALL TO ([PRIMARY])");
			st.execute("CREATE TABLE dbo.QS_IT_MSSQL (TRADE_ID bigint NOT NULL, TRADE_DATE date NOT NULL,"
					+ " PRIMARY KEY CLUSTERED (TRADE_ID, TRADE_DATE)) ON qv_it_ps(TRADE_DATE)");
			try {
				DataSourceModel config = new DataSourceModel();
				config.setUrl(URL);
				config.setDriver("com.microsoft.sqlserver.jdbc.SQLServerDriver");
				config.setUsername(USER);
				config.setPassword(PASSWORD);
				config.setSchema("dbo");
				try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
						DbSession db = new DbSession(conn, config)) {
					SqlServerDialect dialect = new SqlServerDialect(DbType.SQLSERVER);

					TablePartition partition = dialect.getTablePartition(db, "QS_IT_MSSQL");
					assertEquals("RANGE RIGHT", partition.strategy());
					assertEquals("RANGE (TRADE_DATE)", partition.expression());
					assertEquals(2, partition.defs().size(), () -> "defs=" + partition.defs());
					assertTrue(partition.defs().get(0).getValue().contains("2026-01-01"),
							() -> "defs=" + partition.defs());

					Map<String, TableColumnMeta> extras = dialect.columnExtras(db, "QS_IT_MSSQL");
					TableColumnMeta tradeDate = extras.get("TRADE_DATE");
					TableColumnMeta tradeId = extras.get("TRADE_ID");
					assertNotNull(tradeDate);
					assertNotNull(tradeId);
					assertTrue(tradeDate.getPartitionKey(), "分区键列须回标partitionKey");
					assertFalse(tradeId.getPartitionKey());
				}
			} finally {
				cleanup(st);
			}
		}
	}

	private static void cleanup(Statement st) {
		// 分区表/方案/函数按依赖序清理;sqlserver的DROP PARTITION不支持IF EXISTS,按目录存在性判断
		String[] cleanupSql = {
				"IF OBJECT_ID('dbo.QS_IT_MSSQL', 'U') IS NOT NULL DROP TABLE dbo.QS_IT_MSSQL",
				"IF EXISTS (SELECT 1 FROM sys.partition_schemes WHERE name = 'qv_it_ps') DROP PARTITION SCHEME qv_it_ps",
				"IF EXISTS (SELECT 1 FROM sys.partition_functions WHERE name = 'qv_it_pf') DROP PARTITION FUNCTION qv_it_pf" };
		for (String sql : cleanupSql) {
			try {
				st.execute(sql);
			} catch (Exception ignore) {
				// 清理失败不掩盖原始断言失败
			}
		}
	}

	private boolean reachable() {
		try {
			Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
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
