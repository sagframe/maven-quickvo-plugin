package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * Oracle回收站表回归:DROP未purge的表以BIN$...==形态存在于user/all_tab_comments,
 * 名字非法Java标识符会使整个构建失败,表清单必须在SQL侧排除
 */
public class OracleDialectRecycleBinTest {

	private static DbSession openSession(FakeJdbc jdbc, String schema) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:oracle:thin:@localhost:1521/orcl");
		config.setSchema(schema);
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void currentUserTablesShouldExcludeRecycleBin() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Oracle", 19, null);
		try (DbSession db = openSession(jdbc, null)) {
			new OracleDialect(DbType.ORACLE).listTables(db);
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("user_tab_comments"), stmt.sql);
		assertTrue(stmt.sql.toLowerCase().contains("not like 'bin$%'"), () -> "须排除回收站表: " + stmt.sql);
	}

	@Test
	public void schemaOwnerTablesShouldExcludeRecycleBin() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Oracle", 19, null);
		try (DbSession db = openSession(jdbc, "SCOTT")) {
			new OracleDialect(DbType.ORACLE).listTables(db);
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("all_tab_comments"), stmt.sql);
		assertTrue(stmt.sql.toLowerCase().contains("not like 'bin$%'"), () -> "须排除回收站表: " + stmt.sql);
		assertEquals("SCOTT", stmt.params.get(1));
	}
}