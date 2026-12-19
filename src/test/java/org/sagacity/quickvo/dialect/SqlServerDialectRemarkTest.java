package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * SQLServer表注释查询回归:扩展属性须限定MS_Description(表上可有多个扩展属性),
 * 配置schema时须按schema过滤(不同schema同名表注释不得串扰),与columnExtras写法对齐
 */
public class SqlServerDialectRemarkTest {

	private static DbSession openSession(FakeJdbc jdbc, String schema) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:sqlserver://localhost:1433;databaseName=demo");
		config.setSchema(schema);
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void tableRemarkShouldFilterMsDescriptionAndSchema() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Microsoft SQL Server", 15, null);
		try (DbSession db = openSession(jdbc, "dbo")) {
			new SqlServerDialect(DbType.SQLSERVER).getTableRemark(db, "T_TRADE");
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("MS_Description"), () -> "须限定MS_Description扩展属性: " + stmt.sql);
		assertTrue(stmt.sql.contains("s.name=?"), () -> "须按schema过滤: " + stmt.sql);
		assertEquals("T_TRADE", stmt.params.get(1));
		assertEquals("dbo", stmt.params.get(2));
	}

	@Test
	public void tableRemarkWithoutSchemaShouldStillFilterMsDescription() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Microsoft SQL Server", 15, null);
		try (DbSession db = openSession(jdbc, null)) {
			new SqlServerDialect(DbType.SQLSERVER).getTableRemark(db, "T_TRADE");
		}
		FakeJdbc.Stmt stmt = jdbc.statements.get(0);
		assertTrue(stmt.sql.contains("MS_Description"), stmt.sql);
		assertEquals(1, stmt.params.size());
	}
}