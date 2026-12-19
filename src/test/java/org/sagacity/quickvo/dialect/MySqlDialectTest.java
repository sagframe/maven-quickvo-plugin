package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * MySqlDialect标识符/正则转义单测:表名反引号转义、分区键REGEXP列名元字符转义
 */
public class MySqlDialectTest {

	@Test
	public void quoteIdentifierShouldEscapeBacktick() {
		assertEquals("`staff`", MySqlDialect.quoteIdentifier("staff"));
		assertEquals("`a``b`", MySqlDialect.quoteIdentifier("a`b"));
		// 表名本身就是一个反引号:开引号+转义的两个反引号+闭引号
		assertEquals("````", MySqlDialect.quoteIdentifier("`"));
	}

	@Test
	public void regexpEscapedColumnShouldMatchColumnLiterally() {
		String expr = MySqlDialect.regexpEscapedColumn();
		// 含正则元字符的列名转义后,作为正则须能字面匹配原列名(未转义时(.$等会改变语义)
		for (String col : new String[] { "a(b", "a.b", "price$", "a|b", "a*b", "a+b", "a?b", "a[b", "a{b", "a^b",
				"a\\b", "normal_col", "col_1" }) {
			String escaped = evalRegexpEscape(expr, col);
			assertTrue(Pattern.compile(escaped).matcher(col).matches(),
					() -> "列名[" + col + "]转义为[" + escaped + "]后无法字面匹配自身");
		}
		// 反斜杠列名:a\b(单反斜杠)须转义为a\\b(双反斜杠)才能匹配字面反斜杠
		assertEquals("a\\\\b", evalRegexpEscape(expr, "a\\b"));
		assertEquals("a\\(b", evalRegexpEscape(expr, "a(b"));
	}

	@Test
	public void generationExpressionShouldUnescapeSqlLiterals() {
		// information_schema对生成列表达式按SQL字面量转义,写入defaultValue前须还原一层
		assertEquals("json_unquote(json_extract(`EXT_INFO`,_utf8mb4'$.tag'))",
				MySqlDialect.unescapeGenerationExpression(
						"json_unquote(json_extract(`EXT_INFO`,_utf8mb4\\'$.tag\\'))"));
		assertEquals("concat(`COL_CHAR`,_utf8mb4'-gen')",
				MySqlDialect.unescapeGenerationExpression("concat(`COL_CHAR`,_utf8mb4\\'-gen\\')"));
		assertEquals("(`COL_AMOUNT` * 1.1)",
				MySqlDialect.unescapeGenerationExpression("(`COL_AMOUNT` * 1.1)"));
		// 反斜杠本身还原;未知转义(如LIKE的\%)保持原样
		assertEquals("a\\b", MySqlDialect.unescapeGenerationExpression("a\\\\b"));
		assertEquals("a\\%b", MySqlDialect.unescapeGenerationExpression("a\\%b"));
	}

	/**
	 * 模拟MySQL语义求值嵌套REPLACE表达式:从COLUMN_NAME出发逐层REPLACE,
	 * SQL字符串字面量按MySQL规则解析(\\转\、未知转义丢弃反斜杠)
	 */
	private static String evalRegexpEscape(String expr, String col) {
		if (expr.equals("COLUMN_NAME")) {
			return col;
		}
		String content = expr.substring("REPLACE(".length(), expr.length() - 1);
		List<String> args = splitArgs(content);
		String inner = evalRegexpEscape(args.get(0).trim(), col);
		return inner.replace(parseSqlLiteral(args.get(1)), parseSqlLiteral(args.get(2)));
	}

	/** 按顶层逗号拆分REPLACE的三个参数(引号内的逗号/括号不参与拆分) */
	private static List<String> splitArgs(String content) {
		List<String> args = new ArrayList<>();
		int depth = 0;
		boolean inQuote = false;
		StringBuilder cur = new StringBuilder();
		for (int i = 0; i < content.length(); i++) {
			char c = content.charAt(i);
			if (inQuote) {
				cur.append(c);
				if (c == '\\' && i + 1 < content.length()) {
					cur.append(content.charAt(++i));
				} else if (c == '\'') {
					inQuote = false;
				}
				continue;
			}
			if (c == '\'') {
				inQuote = true;
				cur.append(c);
			} else if (c == '(') {
				depth++;
				cur.append(c);
			} else if (c == ')') {
				depth--;
				cur.append(c);
			} else if (c == ',' && depth == 0) {
				args.add(cur.toString());
				cur.setLength(0);
			} else {
				cur.append(c);
			}
		}
		args.add(cur.toString());
		return args;
	}

	private static String parseSqlLiteral(String lit) {
		String s = lit.trim();
		s = s.substring(1, s.length() - 1);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '\\' && i + 1 < s.length()) {
				sb.append(s.charAt(++i));
			} else {
				sb.append(c);
			}
		}
		return sb.toString();
	}
}