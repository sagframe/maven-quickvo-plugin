package org.sagacity.quickvo.typemapping;

/**
 * Apache IoTDB 2.0 表模型数据类型映射。
 *
 * 不直接复用 DefaultTypeMappings:其中的 ClickHouse 风格 Int32/Int64 在大小写不敏感匹配下
 * 会把 IoTDB INT32 映射为 Long、INT64 映射为 BigInteger,与实际 32/64 位整型语义不符。
 *
 * @author zhongxuchen
 */
public class IoTDBTypeMappings {
	/** IoTDB 原生类型 → sqltoy JdbcTypes 常量名 */
	public static final String[][] jdbcAry = { { "BOOLEAN", "BOOLEAN" }, { "INT32", "INTEGER" },
			{ "INT64", "BIGINT" }, { "FLOAT", "FLOAT" }, { "DOUBLE", "DOUBLE" }, { "STRING", "VARCHAR" },
			{ "TEXT", "VARCHAR" }, { "BLOB", "BLOB" }, { "TIMESTAMP", "TIMESTAMP" }, { "DATE", "DATE" } };

	/** IoTDB 原生类型 → Java 类型。TIMESTAMP 对应 java.sql.Timestamp(与 sqltoy IoTDB 冒烟实体一致)。 */
	public static final String[][] jdbcTypeMapping = { { "BOOLEAN", "Boolean", "" }, { "INT32", "Integer", "" },
			{ "INT64", "Long", "" }, { "FLOAT", "Float", "" }, { "DOUBLE", "Double", "" }, { "STRING", "String", "" },
			{ "TEXT", "String", "" }, { "BLOB", "byte[]", "" },
			{ "TIMESTAMP", "Timestamp", "java.sql.Timestamp" }, { "DATE", "LocalDate", "java.time.LocalDate" } };
}
