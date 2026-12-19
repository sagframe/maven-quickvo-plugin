package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.IndexModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * JDBC元数据提取缺陷回归:
 * 1) getColumns的tableNamePattern是LIKE模式,表名中的"_"会命中兄弟表(T_A命中TXA),
 *    必须按TABLE_NAME精确过滤,否则产出幽灵列/重复列;
 * 2) skip.primary.constraint只应影响@Entity(pk_constraint)输出,主键索引始终要从@Indexes排除;
 * 3) 默认值剥壳需处理嵌套括号与字符集引导符。
 */
public class JdbcDialectMetadataTest {

	private static final String URL = "jdbc:h2:mem:jdbcdialecttest;DB_CLOSE_DELAY=-1";

	private DbSession openSession(Connection conn) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl(URL);
		config.setDriver("org.h2.Driver");
		return new DbSession(conn, config);
	}

	@Test
	public void columnsMustNotLeakFromTableMatchedByUnderscorePattern() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", "")) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists T_A");
				st.execute("drop table if exists TXA");
				st.execute("create table T_A (ID varchar(10) not null primary key, ONLY_A varchar(10))");
				st.execute("create table TXA (ID varchar(10) not null primary key, ONLY_B varchar(10))");
			}
			try (DbSession session = openSession(conn)) {
				List<TableColumnMeta> cols = new JdbcDialect(DbType.H2).getColumns(session, "T_A", false);
				assertEquals(List.of("ID", "ONLY_A"), cols.stream().map(TableColumnMeta::getColName).toList(),
						"T_A 不得串入 TXA 的 ONLY_B 列");
			}
		}
	}

	@Test
	public void primaryKeyIndexMustAlwaysBeFiltered() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", "")) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists T_PK");
				st.execute("create table T_PK (ID varchar(10) not null primary key, CODE varchar(10), NAME varchar(10))");
				st.execute("create unique index UK_T_PK_CODE on T_PK (CODE)");
				st.execute("create index IDX_T_PK_NAME on T_PK (NAME)");
			}
			try (DbSession session = openSession(conn)) {
				JdbcDialect dialect = new JdbcDialect(DbType.H2);
				String pkName = dialect.getPkConstraint(session, "T_PK");
				assertFalse(pkName == null || pkName.isBlank(), "H2应返回主键约束名");
				// 与Runner一致:无论是否输出pk_constraint,都把PK约束名传入索引过滤
				List<IndexModel> indexes = dialect.getIndexInfo(session, "T_PK", pkName);
				assertFalse(indexes.stream().anyMatch(index -> pkName.equalsIgnoreCase(index.getIndexName())),
						"主键索引不得作为普通@Index输出");
				assertTrue(indexes.stream().anyMatch(index -> "UK_T_PK_CODE".equalsIgnoreCase(index.getIndexName())));
				assertTrue(indexes.stream().anyMatch(index -> "IDX_T_PK_NAME".equalsIgnoreCase(index.getIndexName())));
			}
		}
	}

	@Test
	public void clearDefaultValueShouldUnwrapNestedLiterals() {
		assertNull(JdbcDialect.clearDefaultValue(null));
		assertEquals("", JdbcDialect.clearDefaultValue("  "));
		// 基础形态(与golden基线一致,不得变化)
		assertEquals("1", JdbcDialect.clearDefaultValue("1"));
		assertEquals("false", JdbcDialect.clearDefaultValue("false"));
		assertEquals("now()", JdbcDialect.clearDefaultValue("now()"));
		assertEquals("CURRENT_TIMESTAMP", JdbcDialect.clearDefaultValue("CURRENT_TIMESTAMP"));
		assertEquals("CURRENT_TIMESTAMP(3)", JdbcDialect.clearDefaultValue("CURRENT_TIMESTAMP(3)"));
		assertEquals("round((col_amount * 1.1), 2)", JdbcDialect.clearDefaultValue("round((col_amount * 1.1), 2)"));
		assertEquals("1", JdbcDialect.clearDefaultValue("'1'"));
		// sqlserver ((value)) / postgres ::type
		assertEquals("0", JdbcDialect.clearDefaultValue("((0))"));
		assertEquals("1.000000", JdbcDialect.clearDefaultValue("((1.000000))"));
		assertEquals("abc", JdbcDialect.clearDefaultValue("('abc'::character varying)"));
		assertNull(JdbcDialect.clearDefaultValue("NULL::text"));
		assertNull(JdbcDialect.clearDefaultValue("(NULL::text)"));
		// 嵌套括号+引号、mysql8字符集引导符在括号内:历史实现会残留引号/引导符
		assertEquals("abc", JdbcDialect.clearDefaultValue("(('abc'))"));
		assertEquals("{\"a\":1}", JdbcDialect.clearDefaultValue("(_utf8mb4'{\"a\":1}')"));
		assertEquals("{\"a\":1}", JdbcDialect.clearDefaultValue("_utf8mb4'{\"a\":1}'"));
	}

	@Test
	public void defaultNullShouldRemainNullForEmptyWrappedString() {
		// 空字符串默认值剥壳后为空串,模板按defaultValue=""输出(不能误判为null)
		assertEquals("", JdbcDialect.clearDefaultValue("''"));
	}

	@Test
	public void quotedDefaultContainingCastLikeTextShouldNotBeTruncated() {
		// 字符串默认值本身含::时,不能把内容误当postgresql类型强转截断
		assertEquals("foo::bar", JdbcDialect.clearDefaultValue("'foo::bar'"));
		assertEquals("foo::bar", JdbcDialect.clearDefaultValue("'foo::bar'::text"));
		assertEquals("foo::bar", JdbcDialect.clearDefaultValue("('foo::bar'::character varying)"));
		// 表达式拼接不得被当作单个字面量剥壳
		assertEquals("'a'||'b'", JdbcDialect.clearDefaultValue("'a'||'b'"));
	}

	@Test
	public void clearDefaultValueShouldOnlyStripBalancedOuterParentheses() {
		// (1)+(2)的首尾括号并不配对,历史实现按首尾字符剥壳会产成 1)+(2 这种不平衡表达式
		assertEquals("1 + 2", JdbcDialect.clearDefaultValue("(1 + 2)"));
		assertEquals("(1)+(2)", JdbcDialect.clearDefaultValue("(1)+(2)"));
		assertEquals("(1)+(2)", JdbcDialect.clearDefaultValue("((1)+(2))"));
		assertEquals("((1)+(2))+(3)", JdbcDialect.clearDefaultValue("((1)+(2))+(3)"));
		assertEquals("('a')||('b')", JdbcDialect.clearDefaultValue("('a')||('b')"));
		assertEquals("a)", JdbcDialect.clearDefaultValue("('a)')"));
	}

	@Test
	public void hiddenColumnsFilterShouldKeepSetSemantics() {
		// 额外保障:removeHiddenColumns在空集合下不得复制/丢列
		JdbcDialect dialect = new JdbcDialect(DbType.ORACLE);
		TableColumnMeta col = new TableColumnMeta();
		col.setColName("ID");
		assertEquals(1, dialect.removeHiddenColumns("T", new java.util.ArrayList<>(List.of(col)), Set.of()).size());
	}
}
