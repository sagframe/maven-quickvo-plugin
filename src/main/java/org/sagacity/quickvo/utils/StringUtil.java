package org.sagacity.quickvo.utils;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字符串处理工具(驼峰转换/占位符/正则匹配/hash)
 *
 * @author zhongxuchen
 */
public class StringUtil {

	private StringUtil() {
	}

	/**
	 * 数据库备注 → 转成可直接放入 Java 双引号字符串字面量的内容:
	 * 转义反斜杠、双引号,以及换行/制表/回车等控制字符(避免多行备注导致生成的实体无法编译)。
	 * 入参是数据库原始文本,每个反斜杠一律加倍(连续反斜杠逐个处理,不做"已成对保持原样"假设,
	 * 否则字面含两个反斜杠的备注会被误判为已转义而丢失一个);单引号、正斜杠等原样保留。
	 */
	public static String escapeComment(String commentStr) {
		return escapeJavaString(commentStr);
	}

	/**
	 * 任意文本 → 可直接放入 Java 双引号字符串字面量的内容(转义反斜杠/双引号/换行/制表等控制字符)。
	 * 与{@link #escapeComment}同一实现,单独命名用于注解值(表名/列名/索引名/引擎参数)等非注释场景
	 */
	public static String escapeJavaString(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		StringBuilder sb = new StringBuilder(text.length() + 20);
		char[] chars = text.toCharArray();
		for (int i = 0; i < chars.length; i++) {
			char c = chars[i];
			if (c == '\\') {
				sb.append("\\\\");
			} else if (c == '"') {
				sb.append("\\\"");
			} else if (c == '\n') {
				sb.append("\\n");
			} else if (c == '\r') {
				sb.append("\\r");
			} else if (c == '\t') {
				sb.append("\\t");
			} else if (c == '\b') {
				sb.append("\\b");
			} else if (c == '\f') {
				sb.append("\\f");
			} else if (c < 0x20) {
				sb.append(String.format("\\u%04x", (int) c));
			} else {
				sb.append(c);
			}
		}
		return sb.toString();
	}

	public static boolean isNotBlank(Object str) {
		return !isBlank(str);
	}

	public static boolean isBlank(Object str) {
		return str == null || str.toString().trim().isEmpty();
	}

	public static String trim(String str) {
		return str == null ? null : str.trim();
	}

	/**
	 * XML属性/配置属性的布尔解析:兼容 xsd:boolean 的 1/0,以及 yes/no、on/off、y/n。
	 * 历史实现统一用 Boolean.parseBoolean,导致 active="1" 等 XSD 合法取值被解析为 false
	 * (任务被静默丢弃、构建成功却零产物),故非空值一律显式判定,无法识别的值直接报配置错误
	 *
	 * @param value        原始值(可null/空白,返回defaultValue)
	 * @param defaultValue 未配置时的默认值
	 */
	public static boolean toBoolean(String value, boolean defaultValue) {
		if (value == null || value.trim().isEmpty()) {
			return defaultValue;
		}
		switch (value.trim().toLowerCase(Locale.ROOT)) {
		case "true":
		case "1":
		case "yes":
		case "y":
		case "on":
			return true;
		case "false":
		case "0":
		case "no":
		case "n":
		case "off":
			return false;
		default:
			throw new IllegalArgumentException(Msg.get("非法的布尔值:", "Invalid boolean value: ") + value
					+ Msg.get("(可用:true/false/1/0/yes/no/on/off)", " (expected true/false/1/0/yes/no/on/off)"));
		}
	}

	/**
	 * 替换换行、回车、tab符
	 */
	public static String clearMistyChars(String source, String target) {
		return source == null ? null : source.replaceAll("\t|\r|\n", target);
	}

	public static String firstToUpperCase(String sourceStr) {
		if (isBlank(sourceStr)) {
			return sourceStr;
		}
		if (sourceStr.length() == 1) {
			return sourceStr.toUpperCase(Locale.ROOT);
		}
		return sourceStr.substring(0, 1).toUpperCase(Locale.ROOT)
				.concat(sourceStr.substring(1));
	}

	public static String firstToLowerCase(String sourceStr) {
		if (isBlank(sourceStr)) {
			return sourceStr;
		}
		if (sourceStr.length() == 1) {
			return sourceStr.toLowerCase(Locale.ROOT);
		}
		return sourceStr.substring(0, 1).toLowerCase(Locale.ROOT)
				.concat(sourceStr.substring(1));
	}

	private static String firstToUpperOtherToLower(String sourceStr) {
		if (sourceStr.isEmpty()) {
			return sourceStr;
		}
		return sourceStr.substring(0, 1).toUpperCase(Locale.ROOT)
				.concat(sourceStr.substring(1).toLowerCase(Locale.ROOT));
	}

	public static int indexOfIgnoreCase(String source, String pattern) {
		if (source == null || pattern == null) {
			return -1;
		}
		return source.toLowerCase(Locale.ROOT).indexOf(pattern.toLowerCase(Locale.ROOT));
	}

	public static String replaceStr(String source, String template, String target) {
		return replaceStr(source, template, target, 0);
	}

	public static String replaceStr(String source, String template, String target, int fromIndex) {
		if (source == null || template == null) {
			return source;
		}
		int index = source.indexOf(template, fromIndex);
		if (index != -1) {
			source = source.substring(0, index).concat(target)
					.concat(source.substring(index + template.length()));
		}
		return source;
	}

	public static String replaceAllStr(String source, String template, String target) {
		if (source == null || template == null || template.equals(target)) {
			return source;
		}
		return source.replace(template, target);
	}

	/**
	 * 正则匹配(匹配语义为"包含",即find,非full match)
	 */
	public static boolean matches(String source, String regex) {
		return matches(source, Pattern.compile(regex));
	}

	public static boolean matches(String source, Pattern p) {
		return p.matcher(source).find();
	}

	/**
	 * 将下划线分隔的字符串转换为驼峰形式
	 *
	 * @param source           原始字符串(如 STAFF_ID)
	 * @param firstIsUpperCase 首字母是否大写
	 * @param removeUnderscore 是否移除下划线(true=STAFF_ID→StaffId;false=STAFF_ID→Staff_Id)
	 */
	public static String toHumpStr(String source, boolean firstIsUpperCase, boolean removeUnderscore) {
		if (isBlank(source)) {
			return source;
		}
		String[] humpAry = source.split("_");
		StringBuilder result = new StringBuilder();
		for (int i = 0; i < humpAry.length; i++) {
			String cell = humpAry[i];
			if (!removeUnderscore && i > 0) {
				result.append("_");
			}
			if (cell.toUpperCase(Locale.ROOT).equals(cell)) {
				result.append(firstToUpperOtherToLower(cell));
			} else {
				result.append(firstToUpperCase(cell));
			}
		}
		return firstIsUpperCase ? firstToUpperCase(result.toString())
				: firstToLowerCase(result.toString());
	}

	public static String subStart(String source, String start) {
		if (isBlank(start) || source == null) {
			return source;
		}
		// regionMatches逐字符忽略大小写比较,不受默认Locale影响,也不会因大小写折叠改变长度
		if (source.regionMatches(true, 0, start, 0, start.length())) {
			return source.substring(start.length());
		}
		return source;
	}

	/**
	 * 表名剥离前缀后转驼峰:先在原始表名上按字面剥离(下划线参与匹配,支持 README 约定的
	 * SAG_STAFF_INFO + SAG_ → StaffInfo),再回退到驼峰名比较(兼容 QuickvoDemo 这类
	 * 不含下划线的驼峰前缀写法)。前缀匹配忽略大小写。
	 *
	 * @param tableName 数据库原始表名
	 * @param substr    表名前缀(可为空)
	 * @return 剥离前缀后的驼峰名(首字母大写)
	 */
	public static String subHumpStr(String tableName, String substr) {
		String humped = toHumpStr(tableName, true, true);
		if (isBlank(tableName) || isBlank(substr)) {
			return humped;
		}
		// 忽略大小写且按字符长度匹配:避免toLowerCase改变长度(如İ)导致substring截取位置错位
		if (tableName.regionMatches(true, 0, substr, 0, substr.length())) {
			return toHumpStr(tableName.substring(substr.length()), true, true);
		}
		return subStart(humped, substr);
	}

	/**
	 * 字符串hash(用于serialVersionUID,算法值不可变更)
	 */
	public static long hash(String key) {
		java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(
				key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		int seed = 0x1234ABCD;
		java.nio.ByteOrder byteOrder = buf.order();
		buf.order(java.nio.ByteOrder.LITTLE_ENDIAN);
		long m = 0xc6a4a7935bd1e995L;
		int r = 47;
		long h = seed ^ (buf.remaining() * m);
		long k;
		while (buf.remaining() >= 8) {
			k = buf.getLong();
			k *= m;
			k ^= k >>> r;
			k *= m;
			h ^= k;
			h *= m;
		}
		if (buf.remaining() > 0) {
			java.nio.ByteBuffer finish = java.nio.ByteBuffer.allocate(8)
					.order(java.nio.ByteOrder.LITTLE_ENDIAN);
			finish.put(buf).rewind();
			h ^= finish.getLong();
			h *= m;
		}
		h ^= h >>> r;
		h *= m;
		h ^= h >>> r;
		buf.order(byteOrder);
		return Math.abs(h);
	}

	public static int matchCnt(String source, String regex) {
		return matchCnt(source, Pattern.compile(regex));
	}

	public static int matchCnt(String source, Pattern p) {
		Matcher m = p.matcher(source);
		int count = 0;
		while (m.find()) {
			count++;
		}
		return count;
	}
}
