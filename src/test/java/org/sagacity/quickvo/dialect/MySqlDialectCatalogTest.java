package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * MySQL未配置catalog/schema时的表清单视角回归:URL已限定当前库,
 * JDBC取列默认只查当前库,表清单/扩展信息必须回退connection.getCatalog()同视角过滤,
 * 否则实例上其它业务库的表进入清单(取0列中断构建/跨库同名表注释串扰)
 */
public class MySqlDialectCatalogTest {

	private static DbSession openSession(FakeJdbc jdbc, String catalog, String schema) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:mysql://localhost:3306/dbA");
		config.setCatalog(catalog);
		config.setSchema(schema);
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void listTablesShouldFallBackToConnectionCatalog() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		try (DbSession db = openSession(jdbc, null, null)) {
			new MySqlDialect(DbType.MYSQL).listTables(db);
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("TABLE_SCHEMA=?"), () -> "未配置catalog时须按当前库过滤: " + stmt.sql);
		assertEquals("dbA", stmt.params.get(1));
	}

	@Test
	public void columnExtrasShouldFallBackToConnectionCatalog() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		try (DbSession db = openSession(jdbc, null, null)) {
			new MySqlDialect(DbType.MYSQL).columnExtras(db, "STAFF");
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("c.TABLE_SCHEMA=?"), () -> "扩展信息须按当前库过滤: " + stmt.sql);
		assertEquals("STAFF", stmt.params.get(1));
		assertEquals("dbA", stmt.params.get(2));
	}

	@Test
	public void configuredCatalogShouldStillWin() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("MySQL", 8, "dbA");
		try (DbSession db = openSession(jdbc, "dbB", null)) {
			new MySqlDialect(DbType.MYSQL).listTables(db);
		}
		assertEquals("dbB", jdbc.statements.get(0).params.get(1));
	}
}