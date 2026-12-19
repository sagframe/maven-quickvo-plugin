package org.sagacity.quickvo.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.ColumnTypeMapping;
import org.sagacity.quickvo.utils.StringUtil;

/**
 * 数据类型映射:native类型归一、默认类型映射、自定义type-mapping按精度/小数位匹配。
 *
 * @author zhongxuchen
 */
public class TypeMappingResolver {
	/**
	 * 归一native类型:剔除UNSIGNED、包名前缀、identity尾巴
	 */
	public static String normalizeNativeType(String typeName) {
		// 驱动/方言未提供类型名(部分库的未知类型TYPE_NAME为null)时按空类型处理,
		// 交由下游兜底Types.OTHER;不能在此NPE中断整张表的生成
		if (typeName == null) {
			return "";
		}
		// 剔除掉UNSIGNED对类型的干扰
		String jdbcType = typeName.replaceFirst("(?i)\\sUNSIGNED", "");
		// 包名截取须基于已剔UNSIGNED的结果,否则带包前缀的类型UNSIGNED残留导致映射失配
		if (jdbcType.indexOf(".") != -1) {
			jdbcType = jdbcType.substring(jdbcType.lastIndexOf(".") + 1);
		}
		// sqlserver和sybase数据库identity主键类别包含identity字符
		return jdbcType.replaceFirst("(?i)\\s*identity", "").trim();
	}

	/**
	 * 代码中的字段类型(模板${column.resultType}):非泛型取最后一个'.'之后的简单名;
	 * 泛型保留泛型参数并把各层全限定名缩短为简单名
	 * (java.util.List&lt;java.lang.String&gt; → List&lt;String&gt;,数组维度保留)。
	 * 历史实现一律取最后一个'.'之后,泛型全限定名会被截成"String&gt;"之类无法编译的类型
	 */
	public static String toResultType(String javaType) {
		if (StringUtil.isBlank(javaType)) {
			return javaType;
		}
		String type = javaType.trim();
		if (type.indexOf('<') < 0) {
			return type.substring(type.lastIndexOf('.') + 1);
		}
		// 仅剔除"包名点分前缀",泛型尖括号/逗号/数组方括号原样保留
		return type.replaceAll("(?:[A-Za-z_$][\\w$]*\\.)+([A-Za-z_$][\\w$]*)", "$1");
	}

	/**
	 * import使用的原始类型:去掉泛型参数与数组维度
	 * (java.util.List&lt;java.lang.String&gt; → java.util.List, java.math.BigDecimal[] → java.math.BigDecimal)。
	 * 把带泛型的全限定名当import输出会产生非法import
	 */
	public static String toImportType(String javaType) {
		if (javaType == null) {
			return null;
		}
		return javaType.replaceAll("<[\\s\\S]*>", "").replaceAll("\\[", "").replaceAll("\\]", "").trim();
	}

	/** 匹配javaType表达式中的全限定类型名(含泛型实参/通配符/数组中的类型) */
	private static final Pattern QUALIFIED_TYPE_NAME = Pattern
			.compile("(?<![\\w$.])(?:[A-Za-z_$][\\w$]*\\.)+[A-Za-z_$][\\w$]*");

	/**
	 * 收集java-type中所有需要import的全限定类型名(保持出现顺序去重)。
	 * 例如 java.util.List&lt;java.math.BigDecimal&gt; 必须同时导入 List 与 BigDecimal,
	 * 只按外层类型生成import会让泛型实参中的短名无法解析、产物编译失败。
	 */
	public static List<String> toImportTypes(String javaType) {
		List<String> result = new ArrayList<>();
		if (StringUtil.isBlank(javaType)) {
			return result;
		}
		Matcher matcher = QUALIFIED_TYPE_NAME.matcher(javaType);
		while (matcher.find()) {
			String typeName = matcher.group();
			// java.lang类型无需import(且历史默认映射未生成这些import)
			if (typeName.startsWith("java.lang.") || result.contains(typeName)) {
				continue;
			}
			result.add(typeName);
		}
		return result;
	}

	/**
	 * native类型转标准jdbc类型(clickhouse的datetime转TIMESTAMP等)
	 */
	public static String toJdbcType(String nativeType, DbType dbType) {
		if (dbType == DbType.CLICKHOUSE && nativeType.equalsIgnoreCase("datetime")) {
			return "TIMESTAMP";
		}
		String lookupName = normalizeJdbcLookupName(nativeType);
		for (String[] types : dbType.jdbcTypeAry()) {
			if (lookupName.equalsIgnoreCase(types[0])) {
				return types[1];
			}
		}
		return nativeType;
	}

	/**
	 * 归一jdbc查找名:剔除精度括号、统一时区后缀空白形态——oracle/h2上报的标准名
	 * "TIMESTAMP(6) WITH TIME ZONE"与映射表的"TIMESTAMP WITH TIMEZONE"差括号和空白,
	 * 不归一则落入原样返回,模板拼出含空格的非法JdbcTypes常量
	 */
	private static String normalizeJdbcLookupName(String nativeType) {
		String normalized = nativeType.replaceAll("\\(\\d+\\)", "").replaceAll("\\s+", " ").trim();
		// 驱动上报大小写不统一(如H2全大写),时区后缀归一必须忽略大小写
		return normalized.replaceAll("(?i)\\s+WITH\\s+LOCAL\\s+TIME\\s+ZONE", " WITH TIMEZONE")
				.replaceAll("(?i)\\s+WITH\\s+TIME\\s+ZONE", " WITH TIMEZONE");
	}

	/**
	 * 是否已知jdbc类型名(各方言映射目标并集、java.sql.Types常量、模板特判的INT别名或纯数字):模板对非数字
	 * dataType拼JdbcTypes.<名称>,未知名称会产出无法解析的常量导致生成物编译失败,调用方据此兜底Types.OTHER
	 */
	public static boolean isKnownJdbcType(String dataType) {
		if (dataType == null || dataType.matches("\\d+")) {
			return true;
		}
		// 模板(entity/abstract-entity/entity-lombok)把INT特判渲染为JdbcTypes.INTEGER:
		// 自定义jdbc-type="INT"属合法别名,不能因映射表与Types常量均无此名而误兜底Types.OTHER
		if ("INT".equalsIgnoreCase(dataType)) {
			return true;
		}
		if (JDBC_TYPE_CONSTANTS.contains(dataType.toUpperCase(java.util.Locale.ROOT))) {
			return true;
		}
		for (DbType type : DbType.values()) {
			for (String[] types : type.jdbcTypeAry()) {
				if (dataType.equalsIgnoreCase(types[1])) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * java.sql.Types的公开int常量名:自定义jdbc-type常写标准名(如NUMERIC/NVARCHAR/REF_CURSOR),
	 * 映射表目标值未覆盖这些名字,仅按映射表判定会把合法配置误兜底成Types.OTHER
	 */
	private static final java.util.Set<String> JDBC_TYPE_CONSTANTS = loadJdbcTypeConstants();

	private static java.util.Set<String> loadJdbcTypeConstants() {
		java.util.Set<String> names = new java.util.HashSet<>();
		for (java.lang.reflect.Field field : java.sql.Types.class.getFields()) {
			if (field.getType() == int.class) {
				names.add(field.getName().toUpperCase(java.util.Locale.ROOT));
			}
		}
		return names;
	}

	/**
	 * 默认native类型到java类型映射;返回[0]=java类型,[1]=需import类型(空表示无需import),未命中返回null
	 */
	public static String[] defaultJavaType(String sqlType, String dialect, DbType dbType) {
		// typeName可能带精度括号/时区空白变体(如H2的 TIMESTAMP(6) WITH TIME ZONE),
		// 与toJdbcType使用同一归一规则,否则JDBC类型合法却找不到Java类型而静默退化为String
		String normalizedType = normalizeJdbcLookupName(sqlType);
		for (String[] jdbcTypeMap : dbType.jdbcTypeMapping()) {
			if (normalizedType.equalsIgnoreCase(jdbcTypeMap[0]) || sqlType.equalsIgnoreCase(jdbcTypeMap[0])) {
				// 针对一些数据库要求提供数据库类型和数据类型双重判断
				if ((jdbcTypeMap.length == 4 && dialect.equals(jdbcTypeMap[3])) || jdbcTypeMap.length == 3) {
					return new String[] { jdbcTypeMap[1], StringUtil.isBlank(jdbcTypeMap[2]) ? null
							: jdbcTypeMap[2] };
				}
			}
		}
		return null;
	}

	/**
	 * 自定义类型映射(逆向匹配,后配置优先);命中返回映射,未命中返回null。
	 * tableField为表.字段小写形式,precision/scale为列实际精度(scale超出maxScale时截断)
	 */
	public static ColumnTypeMapping matchCustomMapping(List<ColumnTypeMapping> typeMappings, String tableField,
			String sqlType, int precision, int scale, int maxScale) {
		return matchCustomMapping(typeMappings, tableField, sqlType, null, precision, scale, maxScale);
	}

	/**
	 * 自定义类型映射(保留原始类型限定信息):sqlType是归一后的基础类型名,配置写基础名
	 * (如BIGINT/VARCHAR)仍匹配所有同基础类型;rawSqlType是驱动上报的原始类型名,配置写
	 * 带限定符的原生名(如BIGINT UNSIGNED)时只匹配原始名完全相同的列,不能被去限定符后的
	 * 基础类型匹配扩散到有符号字段。长度/小数位限定请使用precision/scale属性。
	 */
	public static ColumnTypeMapping matchCustomMapping(List<ColumnTypeMapping> typeMappings, String tableField,
			String sqlType, String rawSqlType, int precision, int scale, int maxScale) {
		if (typeMappings == null || typeMappings.isEmpty()) {
			return null;
		}
		if (maxScale != -1 && scale > maxScale) {
			scale = maxScale;
		}
		String rawType = rawSqlType == null ? null : rawSqlType.trim().toLowerCase(java.util.Locale.ROOT);
		// 逆向进行匹配
		for (int j = typeMappings.size() - 1; j >= 0; j--) {
			ColumnTypeMapping colTypeMapping = typeMappings.get(j);
			if (StringUtil.isBlank(colTypeMapping.getTableField())
					|| colTypeMapping.getTableField().equals(tableField)) {
				// 类型一致(小写):基础名匹配归一类型;带限定符的原生名只匹配原始类型
				java.util.Map<String, String> nativeTypes = colTypeMapping.getNativeTypes();
				boolean typeMatched = nativeTypes.containsKey(sqlType)
						|| (rawType != null && nativeTypes.containsKey(rawType));
				if (typeMatched && precisionScaleMatch(colTypeMapping, precision, scale)) {
					return colTypeMapping;
				}
			}
		}
		return null;
	}

	/**
	 * 精度/小数位区间匹配:min..max、min..、..max、单值(=min==max)四种形式统一按上下界独立判断,
	 * -1表示该侧不设限。修复历史缺陷——旧实现以max==-1为"不判断"开关,导致"min.."开区间的min被忽略
	 * (如precision="10.."会错误匹配precision=1)
	 */
	private static boolean precisionScaleMatch(ColumnTypeMapping mapping, int precision, int scale) {
		boolean precisionOk = (mapping.getPrecisionMin() == -1 || precision >= mapping.getPrecisionMin())
				&& (mapping.getPrecisionMax() == -1 || precision <= mapping.getPrecisionMax());
		boolean scaleOk = (mapping.getScaleMin() == -1 || scale >= mapping.getScaleMin())
				&& (mapping.getScaleMax() == -1 || scale <= mapping.getScaleMax());
		return precisionOk && scaleOk;
	}

}
