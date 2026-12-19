package org.sagacity.quickvo.typemapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.core.TypeMappingResolver;
import org.sagacity.quickvo.datasource.DbType;

/**
 * 类型映射表结构性单测:无死行(被前行忽略大小写遮挡)、jdbcAry覆盖jdbcTypeMapping全部native类型
 * (保证@Column type=输出的JdbcTypes枚举合法),并固化本轮回补的类型
 */
public class TypeMappingTableTest {

	/** sqltoy JdbcTypes的合法常量清单 */
	private static final Set<String> SQLTOY_JDBC_TYPES = Set.of("BIT", "TINYINT", "SMALLINT", "INTEGER", "BIGINT",
			"FLOAT", "REAL", "DOUBLE", "NUMERIC", "DECIMAL", "CHAR", "VARCHAR", "LONGVARCHAR", "DATE", "TIME",
			"TIMESTAMP", "BINARY", "VARBINARY", "LONGVARBINARY", "NULL", "OTHER", "JAVA_OBJECT", "DISTINCT",
			"STRUCT", "ARRAY", "BLOB", "CLOB", "REF", "DATALINK", "BOOLEAN", "ROWID", "NCHAR", "NVARCHAR",
			"LONGNVARCHAR", "NCLOB", "SQLXML", "REF_CURSOR", "TIME_WITH_TIMEZONE", "TIMESTAMP_WITH_TIMEZONE",
			"JSON", "JSONB", "HSTORE", "UUID", "VECTOR", "GEOMETRY");

	private void assertNoDeadRows(String table, String[][] mapping) {
		Map<String, Integer> seen = new HashMap<>();
		for (int i = 0; i < mapping.length; i++) {
			String key = mapping[i][0].toLowerCase();
			Integer prev = seen.get(key);
			final String current = mapping[i][0];
			final int prevIndex = prev == null ? -1 : prev;
			// 3元素行无条件命中,遮挡后续同key行;4元素方言限定行仅特定方言命中,不构成遮挡
			assertTrue(prev == null || mapping[prev].length == 4,
					() -> table + " 死行: " + current + " 被行" + prevIndex + "遮挡");
			if (prev == null) {
				seen.put(key, i);
			}
		}
	}

	private void assertJdbcAryCovers(String table, String[][] mapping, String[][] jdbcAry) {
		Set<String> aryTypes = new HashSet<>();
		Set<String> aryValues = new HashSet<>();
		for (String[] row : jdbcAry) {
			aryTypes.add(row[0].toLowerCase());
			aryValues.add(row[1]);
			// jdbcAry的目标值必须是sqltoy合法枚举
			assertTrue(SQLTOY_JDBC_TYPES.contains(row[1]), () -> table + " jdbcAry非法目标: " + row[0] + "->" + row[1]);
		}
		for (String[] row : mapping) {
			String key = row[0].toLowerCase();
			// native类型要么在jdbcAry有映射,要么其native名本身即合法枚举(如TIMESTAMP/BOOLEAN)
			assertTrue(aryTypes.contains(key) || SQLTOY_JDBC_TYPES.contains(row[0].toUpperCase()),
					() -> table + " jdbcTypeMapping有但jdbcAry缺失: " + row[0]);
		}
	}

	@Test
	public void defaultTableShouldBeConsistent() {
		assertNoDeadRows("Default", DefaultTypeMappings.jdbcTypeMapping);
		assertJdbcAryCovers("Default", DefaultTypeMappings.jdbcTypeMapping, DefaultTypeMappings.jdbcAry);
	}

	@Test
	public void postgresTableShouldBeConsistent() {
		assertNoDeadRows("Postgres", PostgresTypeMappings.jdbcTypeMapping);
		assertJdbcAryCovers("Postgres", PostgresTypeMappings.jdbcTypeMapping, PostgresTypeMappings.jdbcAry);
	}

	@Test
	public void oracleTableShouldBeConsistent() {
		assertNoDeadRows("Oracle", OracleTypeMappings.jdbcTypeMapping);
		assertJdbcAryCovers("Oracle", OracleTypeMappings.jdbcTypeMapping, OracleTypeMappings.jdbcAry);
	}

	@Test
	public void sqlServerTableShouldBeConsistent() {
		assertNoDeadRows("SqlServer", SqlServerTypeMappings.jdbcTypeMapping);
		assertJdbcAryCovers("SqlServer", SqlServerTypeMappings.jdbcTypeMapping, SqlServerTypeMappings.jdbcAry);
	}

	@Test
	public void iotdbTableShouldBeConsistent() {
		assertNoDeadRows("IoTDB", IoTDBTypeMappings.jdbcTypeMapping);
		assertJdbcAryCovers("IoTDB", IoTDBTypeMappings.jdbcTypeMapping, IoTDBTypeMappings.jdbcAry);
	}

	@Test
	public void iotdbTypesShouldMapAccurately() {
		assertEquals("Integer", TypeMappingResolver.defaultJavaType("INT32", "iotdb", DbType.IOTDB)[0]);
		assertEquals("Long", TypeMappingResolver.defaultJavaType("INT64", "iotdb", DbType.IOTDB)[0]);
		assertEquals("Float", TypeMappingResolver.defaultJavaType("FLOAT", "iotdb", DbType.IOTDB)[0]);
		assertEquals("Double", TypeMappingResolver.defaultJavaType("DOUBLE", "iotdb", DbType.IOTDB)[0]);
		assertEquals("Boolean", TypeMappingResolver.defaultJavaType("BOOLEAN", "iotdb", DbType.IOTDB)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("STRING", "iotdb", DbType.IOTDB)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("TEXT", "iotdb", DbType.IOTDB)[0]);
		assertEquals("byte[]", TypeMappingResolver.defaultJavaType("BLOB", "iotdb", DbType.IOTDB)[0]);
		assertEquals("Timestamp", TypeMappingResolver.defaultJavaType("TIMESTAMP", "iotdb", DbType.IOTDB)[0]);
		assertEquals("LocalDate", TypeMappingResolver.defaultJavaType("DATE", "iotdb", DbType.IOTDB)[0]);
		assertEquals("INTEGER", TypeMappingResolver.toJdbcType("INT32", DbType.IOTDB));
		assertEquals("BIGINT", TypeMappingResolver.toJdbcType("INT64", DbType.IOTDB));
		assertEquals("VARCHAR", TypeMappingResolver.toJdbcType("STRING", DbType.IOTDB));
		assertEquals("VARCHAR", TypeMappingResolver.toJdbcType("TEXT", DbType.IOTDB));
		assertEquals("BLOB", TypeMappingResolver.toJdbcType("BLOB", DbType.IOTDB));
		assertEquals("TIMESTAMP", TypeMappingResolver.toJdbcType("TIMESTAMP", DbType.IOTDB));
		assertEquals("DATE", TypeMappingResolver.toJdbcType("DATE", DbType.IOTDB));
	}

	@Test
	public void floatPrecisionShouldMatchDialect() {
		// SQL Server的float默认8字节双精度,映射Double避免精度丢失;real才是4字节单精度
		assertEquals("Double", TypeMappingResolver.defaultJavaType("float", "sqlserver", DbType.SQLSERVER)[0]);
		assertEquals("Float", TypeMappingResolver.defaultJavaType("real", "sqlserver", DbType.SQLSERVER)[0]);
		// MySQL的float是4字节单精度,保持Float
		assertEquals("Float", TypeMappingResolver.defaultJavaType("float", "mysql", DbType.MYSQL)[0]);
		// FLOAT8为8字节双精度,与_FLOAT8->Double[]一致
		assertEquals("Double", TypeMappingResolver.defaultJavaType("float8", "mysql", DbType.MYSQL)[0]);
		assertEquals("Double", TypeMappingResolver.defaultJavaType("float8", "postgresql", DbType.POSTGRESQL)[0]);
	}

	@Test
	public void newlyAddedTypesShouldMap() {
		// pg系统类型(此前兜底String+警告)
		assertEquals("String", TypeMappingResolver.defaultJavaType("oid", "postgresql", DbType.POSTGRESQL)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("interval", "postgresql", DbType.POSTGRESQL)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("inet", "postgresql", DbType.POSTGRESQL)[0]);
		// oracle系:RAW/ROWID/二进制浮点
		assertEquals("byte[]", TypeMappingResolver.defaultJavaType("RAW", "oracle", DbType.ORACLE)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("ROWID", "oracle", DbType.ORACLE)[0]);
		assertEquals("Float", TypeMappingResolver.defaultJavaType("BINARY_FLOAT", "oracle", DbType.ORACLE)[0]);
		assertEquals("Double", TypeMappingResolver.defaultJavaType("BINARY_DOUBLE", "oracle", DbType.ORACLE)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("XMLTYPE", "oracle", DbType.ORACLE)[0]);
		// 通用:XML/SQL_VARIANT
		assertEquals("String", TypeMappingResolver.defaultJavaType("XML", "mysql", DbType.MYSQL)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("SQL_VARIANT", "sqlserver", DbType.SQLSERVER)[0]);
	}

	@Test
	public void previouslyIllegalEnumsShouldMapToValidJdbcType() {
		// 此前SHORT/BIGDECIMAL/DATETIMEOFFSET/BINARY_INTEGER的jdbcAry缺失会生成非法JdbcTypes枚举
		assertEquals("SMALLINT", TypeMappingResolver.toJdbcType("SHORT", DbType.MYSQL));
		assertEquals("DECIMAL", TypeMappingResolver.toJdbcType("BIGDECIMAL", DbType.MYSQL));
		assertEquals("TIMESTAMP_WITH_TIMEZONE", TypeMappingResolver.toJdbcType("DATETIMEOFFSET", DbType.SQLSERVER));
		assertEquals("INTEGER", TypeMappingResolver.toJdbcType("BINARY_INTEGER", DbType.ORACLE));
		// h2的CHARACTER VARYING
		assertEquals("VARCHAR", TypeMappingResolver.toJdbcType("CHARACTER VARYING", DbType.H2));
	}

	@Test
	public void h2StandardSqlTypeNamesShouldMapToJavaTypes() {
		// H2 2.5的TYPE_NAME上报标准SQL长名称,JDBC映射表已有但Java类型映射缺失会退化成String
		assertEquals("DOUBLE", TypeMappingResolver.toJdbcType("DOUBLE PRECISION", DbType.H2));
		assertEquals("BLOB", TypeMappingResolver.toJdbcType("BINARY LARGE OBJECT", DbType.H2));
		assertEquals("CLOB", TypeMappingResolver.toJdbcType("CHARACTER LARGE OBJECT", DbType.H2));
		assertEquals("Double", TypeMappingResolver.defaultJavaType("double precision", "h2", DbType.H2)[0]);
		assertEquals("byte[]", TypeMappingResolver.defaultJavaType("binary large object", "h2", DbType.H2)[0]);
		assertEquals("String", TypeMappingResolver.defaultJavaType("character large object", "h2", DbType.H2)[0]);
	}

	@Test
	public void timezoneTypeNamesShouldMapToOffsetTypes() {
		// 各驱动上报的时区类型名空白/大小写/精度变体不同,Java映射必须与JDBC类型映射使用同一归一规则
		assertEquals("OffsetDateTime",
				TypeMappingResolver.defaultJavaType("TIMESTAMP WITH TIME ZONE", "h2", DbType.H2)[0]);
		assertEquals("OffsetDateTime",
				TypeMappingResolver.defaultJavaType("timestamp(6) with time zone", "oracle", DbType.ORACLE)[0]);
		assertEquals("OffsetDateTime",
				TypeMappingResolver.defaultJavaType("timestamp(6) with local time zone", "oracle", DbType.ORACLE)[0]);
		assertEquals("OffsetTime", TypeMappingResolver.defaultJavaType("TIME WITH TIME ZONE", "h2", DbType.H2)[0]);
		assertEquals("TIMESTAMP_WITH_TIMEZONE",
				TypeMappingResolver.toJdbcType("timestamp(6) with time zone", DbType.ORACLE));
	}
}
