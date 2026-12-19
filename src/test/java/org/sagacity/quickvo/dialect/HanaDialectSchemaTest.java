package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * HANA的catalog是数据库名(HXE)不是schema:columnExtras/getTablePartition
 * 不得拿catalog充当SCHEMA_NAME过滤(与fillGeneratedExpressions的既定语义一致),
 * 否则只配catalog时过滤出0行,计算列标记/分区信息静默丢失
 */
public class HanaDialectSchemaTest {

	private static DbSession openSession(FakeJdbc jdbc, String catalog, String schema) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:sap://localhost:30015");
		config.setCatalog(catalog);
		config.setSchema(schema);
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void catalogMustNotBeUsedAsSchemaFilter() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("HDB", 2, "HXE");
		try (DbSession db = openSession(jdbc, "HXE", null)) {
			HanaDialect dialect = new HanaDialect(DbType.HANA);
			dialect.columnExtras(db, "T_TRADE");
			dialect.getTablePartition(db, "T_TRADE");
		}
		for (FakeJdbc.Stmt stmt : jdbc.statements) {
			assertFalse(stmt.sql.contains("SCHEMA_NAME = ?"), () -> "catalog不得充当SCHEMA_NAME过滤: " + stmt.sql);
			assertEquals(1, stmt.params.size(), () -> "只应绑定表名: " + stmt.params);
		}
	}

	@Test
	public void configuredSchemaShouldStillFilter() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("HDB", 2, "HXE");
		try (DbSession db = openSession(jdbc, "HXE", "MYSCHEMA")) {
			new HanaDialect(DbType.HANA).columnExtras(db, "T_TRADE");
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertEquals("MYSCHEMA", stmt.params.get(2));
	}
}