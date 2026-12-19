package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * DB2方言真库回归(需db2容器,不可达时跳过):
 * 表分区(syscat.datapartitionexpression键列+syscat.datapartitions双边界明细,
 * EXCLUSIVE边界与MAXVALUE透传)与生成列(SYSCAT.COLUMNS.TEXT的AS前缀剥离)提取
 */
public class Db2DialectIntegrationTest {

	private static final String URL = System.getProperty("quickvo.test.db2.url",
			"jdbc:db2://localhost:50000/SQLTOYDB");
	private static final String USER = System.getProperty("quickvo.test.db2.user", "db2inst1");
	private static final String PASSWORD = System.getProperty("quickvo.test.db2.password", "Sqltoy@2026");

	@Test
	public void partitionAndGeneratedColumnAgainstRealServer() throws Exception {
		Assumptions.assumeTrue(reachable(), "DB2不可达,跳过方言真库回归");
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			try {
				st.execute("DROP TABLE SQLTOYDB.QS_IT_DB2");
			} catch (Exception ignore) {
				// 首次运行表不存在
			}
			st.execute("CREATE TABLE SQLTOYDB.QS_IT_DB2 ("
					+ " TRADE_ID BIGINT NOT NULL,"
					+ " TRADE_DATE DATE NOT NULL,"
					+ " GEN_COL BIGINT GENERATED ALWAYS AS (TRADE_ID * 2),"
					+ " PRIMARY KEY (TRADE_ID))"
					+ " PARTITION BY RANGE (TRADE_DATE)"
					+ " (PARTITION P1 STARTING('2026-01-01') ENDING('2026-07-01') EXCLUSIVE,"
					+ " PARTITION P2 STARTING('2026-07-01') ENDING MAXVALUE)");
			try {
				DataSourceModel config = new DataSourceModel();
				config.setUrl(URL);
				config.setDriver("com.ibm.db2.jcc.DB2Driver");
				config.setUsername(USER);
				config.setPassword(PASSWORD);
				config.setSchema("SQLTOYDB");
				try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
						DbSession db = new DbSession(conn, config)) {
					Db2Dialect dialect = new Db2Dialect(DbType.DB2);

					TablePartition partition = dialect.getTablePartition(db, "QS_IT_DB2");
					assertEquals("RANGE", partition.strategy());
					assertEquals("RANGE (trade_date)", partition.expression());
					assertEquals(2, partition.defs().size(), () -> "defs=" + partition.defs());
					assertEquals("P1", partition.defs().get(0).getName());
					assertEquals("'2026-01-01'", partition.defs().get(0).getValue());
					assertEquals("'2026-07-01'", partition.defs().get(0).getEndValue());
					assertTrue(!partition.defs().get(0).getEndInclusive(), "ENDING EXCLUSIVE边界");
					assertEquals("P2", partition.defs().get(1).getName());
					assertEquals("MAXVALUE", partition.defs().get(1).getEndValue());

					List<TableColumnMeta> columns = dialect.getColumns(db, "QS_IT_DB2", false);
					TableColumnMeta tradeDate = find(columns, "TRADE_DATE");
					TableColumnMeta genCol = find(columns, "GEN_COL");
					assertNotNull(tradeDate);
					assertNotNull(genCol);
					assertTrue(tradeDate.getPartitionKey(), "分区键列须回标partitionKey");
					assertEquals(2, genCol.getGeneratedType(), "db2计算列为STORED形态");
					assertEquals("(TRADE_ID * 2)", genCol.getColDefault());
				}
			} finally {
				try (Statement st2 = ddl.createStatement()) {
					st2.execute("DROP TABLE SQLTOYDB.QS_IT_DB2");
				} catch (Exception ignore) {
					// 清理失败不掩盖原始断言失败
				}
			}
		}
	}

	private static TableColumnMeta find(List<TableColumnMeta> columns, String name) {
		for (TableColumnMeta col : columns) {
			if (name.equalsIgnoreCase(col.getColName())) {
				return col;
			}
		}
		return null;
	}

	private boolean reachable() {
		try {
			Class.forName("com.ibm.db2.jcc.DB2Driver");
		} catch (Exception e) {
			return false;
		}
		try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD)) {
			return conn.isValid(5);
		} catch (Exception e) {
			return false;
		}
	}
}
