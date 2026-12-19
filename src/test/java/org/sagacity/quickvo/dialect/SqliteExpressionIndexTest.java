package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.IndexModel;

/**
 * 复合表达式索引单测:表达式列在前时整条索引作废,后续普通列不得重建出残缺索引。
 * 测的是JdbcDialect.getIndexInfo的全方言共用逻辑,sqlite仅作嵌入式载体(自建库自清理);
 * sqlite-jdbc已在默认test依赖中,历史仅在-Pdialect-verify profile提供导致默认构建恒跳过。
 */
public class SqliteExpressionIndexTest {

	@Test
	public void compositeExpressionIndexShouldBeSkippedEntirely() throws Exception {
		Assumptions.assumeTrue(sqliteDriverAvailable(), "sqlite-jdbc not on test classpath");
		Files.createDirectories(Path.of("target"));
		Path dbFile = Path.of("target", "sqlite-index-" + System.nanoTime() + ".db");
		String url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
		try {
			try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement()) {
				st.execute("CREATE TABLE STAFF (STAFF_ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(40) NOT NULL, STATUS VARCHAR(4))");
				st.execute("CREATE INDEX IDX_STATUS ON STAFF(STATUS)");
				st.execute("CREATE INDEX IDX_EXPR_STATUS ON STAFF(LOWER(NAME), STATUS)");
			}
			DataSourceModel config = new DataSourceModel();
			config.setUrl(url);
			config.setDriver("org.sqlite.JDBC");
			try (Connection conn = DriverManager.getConnection(url);
					DbSession session = new DbSession(conn, config)) {
				List<IndexModel> indexes = new JdbcDialect(DbType.SQLITE).getIndexInfo(session, "STAFF", null);
				assertTrue(indexes.stream().anyMatch(index -> "IDX_STATUS".equals(index.getIndexName())));
				// 表达式列在前的复合索引必须整条跳过,不能只剩 STATUS 一列
				assertFalse(indexes.stream().anyMatch(index -> "IDX_EXPR_STATUS".equals(index.getIndexName())));
			}
		} finally {
			Files.deleteIfExists(dbFile);
		}
	}

	private static boolean sqliteDriverAvailable() {
		try {
			Class.forName("org.sqlite.JDBC");
			return true;
		} catch (Exception e) {
			return false;
		}
	}
}
