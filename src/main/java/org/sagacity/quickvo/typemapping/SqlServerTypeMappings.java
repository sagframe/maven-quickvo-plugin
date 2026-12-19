package org.sagacity.quickvo.typemapping;

/**
 * SQL Server默认类型映射表
 *
 * @project sagacity-quickvo
 * @description 基于DefaultTypeMappings派生保持单一数据源,仅覆盖SQL Server差异项:
 *              SQL Server的float默认8字节双精度(float(53)),映射Double避免精度丢失;
 *              4字节单精度在SQL Server中是real(默认表REAL->Float已正确)
 */
public class SqlServerTypeMappings {
	/**
	 * SQL Server数据类型匹配关系,派生自DefaultTypeMappings仅覆盖FLOAT
	 */
	public static final String[][] jdbcTypeMapping = buildJdbcTypeMapping();

	private static String[][] buildJdbcTypeMapping() {
		String[][] source = DefaultTypeMappings.jdbcTypeMapping;
		String[][] result = new String[source.length][];
		for (int i = 0; i < source.length; i++) {
			// SQL Server的float为8字节双精度
			result[i] = source[i][0].equalsIgnoreCase("FLOAT")
					? new String[] { "FLOAT", "Double", "" }
					: source[i];
		}
		return result;
	}

	/**
	 * native->jdbc类型映射与默认表一致(FLOAT->FLOAT为合法JdbcTypes枚举)
	 */
	public static final String[][] jdbcAry = DefaultTypeMappings.jdbcAry;
}
