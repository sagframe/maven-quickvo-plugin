package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * JdbcDialect默认值启发式单测:引号标识符(列引用)判定不得把字符串字面量内的双引号
 * (json/文本默认值)误判为STORED生成列,误判会使列被sqltoy排除出insert/update
 */
public class JdbcDialectTest {

	@Test
	public void jsonLiteralDefaultShouldNotBeTreatedAsGeneratedColumn() {
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("'{\"a\":1}'::jsonb"));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("'{\"type\":\"x\"}'"));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("'say \"hi\"'"));
		// 含''转义的单引号字面量
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("'it''s \"x\"'"));
	}

	@Test
	public void columnReferenceDefaultShouldBeTreatedAsGeneratedColumn() {
		assertTrue(JdbcDialect.isQuotedIdentifierGeneratedDefault("\"SALARY\"+\"BONUS\""));
	}

	@Test
	public void sequenceAndPlainDefaultShouldNotBeTreatedAsGeneratedColumn() {
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("\"SCHEMA\".\"SEQ_X\".nextval"));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("nextval('seq'::regclass)"));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault(null));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("1"));
		assertFalse(JdbcDialect.isQuotedIdentifierGeneratedDefault("CURRENT_TIMESTAMP"));
	}

	@Test
	public void systemSchemasShouldBeRecognized() {
		// 未配置schema时JDBC会返回这些系统schema的表/视图,不能当业务表生成
		assertTrue(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "information_schema"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "INFORMATION_SCHEMA"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "pg_catalog"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "pg_toast"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "pg_temp_3"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.SQLSERVER, "sys"));
		assertFalse(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, "public"));
		assertFalse(JdbcDialect.isSystemSchema(DbType.SQLSERVER, "dbo"));
		assertFalse(JdbcDialect.isSystemSchema(DbType.POSTGRESQL, null));
	}

	@Test
	public void db2AndDmSystemSchemasShouldBeRecognized() {
		// 真库实测:DB2未配schema时getTables返回398个对象中332个为SYSCAT/SYSIBM/SYSIBMADM/
		// SYSSTAT/SYSTOOLS系统schema,达梦305个中264个为SYS/SYSAUDITOR/SYSSSO/SYSGEO;
		// 系统schema全部SYS开头,按前缀排除,DB2GSE为空间扩展
		assertTrue(JdbcDialect.isSystemSchema(DbType.DB2, "SYSCAT"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.DB2, "sysibmadm"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.DB2, "DB2GSE"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.DM, "SYSAUDITOR"));
		assertTrue(JdbcDialect.isSystemSchema(DbType.DM, "sysgeo"));
		// 业务schema不受通用名单误伤:db2用户schema、达梦业务schema
		assertFalse(JdbcDialect.isSystemSchema(DbType.DB2, "DB2INST1"));
		assertFalse(JdbcDialect.isSystemSchema(DbType.DM, "SYSDBA"));
		// 业务schema恰以SYS开头会被前缀排除,显式配置schema即豁免(此处仅验证名单行为)
		assertTrue(JdbcDialect.isSystemSchema(DbType.DB2, "SYSTEM_LOG"));
	}

	@Test
	public void expressionIndexColumnsShouldNotBeIndexable() {
		// SQLite表达式索引COLUMN_NAME为null、PG为"lower(name)"文本,写入@Index会导致NPE或非法列引用
		assertTrue(JdbcDialect.isIndexableColumnName("STAFF_ID"));
		assertTrue(JdbcDialect.isIndexableColumnName("用户ID"));
		assertTrue(JdbcDialect.isIndexableColumnName("COL$1"));
		assertFalse(JdbcDialect.isIndexableColumnName(null));
		assertFalse(JdbcDialect.isIndexableColumnName("lower(name)"));
		assertFalse(JdbcDialect.isIndexableColumnName("a b"));
		assertFalse(JdbcDialect.isIndexableColumnName("a,b"));
	}

	@Test
	public void hiddenColumnsShouldBeRemovedButOthersKept() {
		// Oracle/达梦的invisible列经JDBC getColumns仍会返回,须按数据字典HIDDEN_COLUMN剔除
		JdbcDialect dialect = new JdbcDialect(DbType.ORACLE);
		List<TableColumnMeta> cols = new ArrayList<>();
		for (String name : new String[] { "ID", "SECRET_COL", "NAME" }) {
			TableColumnMeta col = new TableColumnMeta();
			col.setColName(name);
			cols.add(col);
		}
		List<TableColumnMeta> result = dialect.removeHiddenColumns("T_PROBE", cols, Set.of("SECRET_COL"));
		assertEquals(2, result.size());
		assertFalse(result.stream().anyMatch(c -> "SECRET_COL".equals(c.getColName())));
		// 无隐藏列时原样返回
		assertEquals(3, dialect.removeHiddenColumns("T_PROBE", cols, Set.of()).size());
	}
}
