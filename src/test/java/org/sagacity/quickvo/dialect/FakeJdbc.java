package org.sagacity.quickvo.dialect;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 方言SQL回归用轻量JDBC桩:记录prepareStatement的SQL与绑定参数,
 * ResultSet按预置行返回,无需真实数据库即可验证方言查询的过滤条件
 */
final class FakeJdbc {

	static final class Stmt {
		final String sql;
		final Map<Integer, String> params = new LinkedHashMap<>();

		Stmt(String sql) {
			this.sql = sql;
		}
	}

	final List<Stmt> statements = new ArrayList<>();
	private final String product;
	private final int majorVersion;
	private final String catalog;
	private List<Map<String, Object>> rows = List.of();
	/** 顺序多结果集:多查询方言路径(分区键查询->分区明细查询)按执行序逐个消费 */
	private final java.util.Deque<List<Map<String, Object>>> rowSets = new java.util.ArrayDeque<>();

	FakeJdbc(String product, int majorVersion, String catalog) {
		this.product = product;
		this.majorVersion = majorVersion;
		this.catalog = catalog;
	}

	void setRows(List<Map<String, Object>> rows) {
		this.rows = rows;
		rowSets.clear();
	}

	/** 按执行序预置多组结果集(耗尽后回落到setRows的单一结果集) */
	void setRowSets(List<List<Map<String, Object>>> sets) {
		rowSets.clear();
		rowSets.addAll(sets);
	}

	private List<Map<String, Object>> nextRows() {
		return rowSets.isEmpty() ? rows : rowSets.poll();
	}

	Connection connection() {
		return (Connection) proxy(Connection.class, (m, args) -> switch (m.getName()) {
		case "getMetaData" -> metadata();
		case "getCatalog" -> catalog;
		case "isClosed" -> false;
		case "prepareStatement" -> preparedStatement((String) args[0]);
		case "createStatement" -> statement();
		default -> defaultValue(m.getReturnType());
		});
	}

	private java.sql.Statement statement() {
		return (java.sql.Statement) proxy(java.sql.Statement.class, (m, args) -> switch (m.getName()) {
		case "executeQuery" -> {
			statements.add(new Stmt((String) args[0]));
			yield resultSet(nextRows());
		}
		default -> defaultValue(m.getReturnType());
		});
	}

	private DatabaseMetaData metadata() {
		return (DatabaseMetaData) proxy(DatabaseMetaData.class, (m, args) -> switch (m.getName()) {
		case "getDatabaseProductName" -> product;
		case "getDatabaseMajorVersion" -> majorVersion;
		case "getSchemas" -> resultSet(List.of());
		default -> defaultValue(m.getReturnType());
		});
	}

	private PreparedStatement preparedStatement(String sql) {
		Stmt stmt = new Stmt(sql);
		statements.add(stmt);
		return (PreparedStatement) proxy(PreparedStatement.class, (m, args) -> switch (m.getName()) {
		case "setString" -> {
			stmt.params.put((Integer) args[0], (String) args[1]);
			yield null;
		}
		case "setInt" -> {
			stmt.params.put((Integer) args[0], String.valueOf(args[1]));
			yield null;
		}
		case "executeQuery" -> resultSet(nextRows());
		default -> defaultValue(m.getReturnType());
		});
	}

	ResultSet resultSet(List<Map<String, Object>> rows) {
		int[] cursor = { -1 };
		return (ResultSet) proxy(ResultSet.class, (m, args) -> switch (m.getName()) {
		case "next" -> ++cursor[0] < rows.size();
		case "getString" -> {
			Object value = cell(rows.get(cursor[0]), args[0]);
			yield value == null ? null : value.toString();
		}
		case "getInt" -> {
			Object value = cell(rows.get(cursor[0]), args[0]);
			yield value instanceof Number n ? n.intValue() : 0;
		}
		case "getBoolean" -> {
			Object value = cell(rows.get(cursor[0]), args[0]);
			yield value instanceof Boolean b && b;
		}
		case "wasNull" -> false;
		case "getMetaData" -> resultSetMetaData(rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet()));
		default -> defaultValue(m.getReturnType());
		});
	}

	private java.sql.ResultSetMetaData resultSetMetaData(List<String> labels) {
		return (java.sql.ResultSetMetaData) proxy(java.sql.ResultSetMetaData.class, (m, args) -> switch (m.getName()) {
		case "getColumnCount" -> labels.size();
		case "getColumnLabel", "getColumnName" -> labels.get((Integer) args[0] - 1);
		default -> defaultValue(m.getReturnType());
		});
	}

	/** JDBC列标签按规范大小写不敏感 */
	private static Object cell(Map<String, Object> row, Object key) {
		if (key instanceof Integer idx) {
			return row.get(idx);
		}
		String label = (String) key;
		if (row.containsKey(label)) {
			return row.get(label);
		}
		for (Map.Entry<String, Object> entry : row.entrySet()) {
			if (entry.getKey().equalsIgnoreCase(label)) {
				return entry.getValue();
			}
		}
		return null;
	}

	private interface Handler {
		Object invoke(java.lang.reflect.Method m, Object[] args) throws Exception;
	}

	private static Object proxy(Class<?> iface, Handler handler) {
		return Proxy.newProxyInstance(FakeJdbc.class.getClassLoader(), new Class<?>[] { iface }, (p, m, args) -> {
			if (m.getDeclaringClass() == Object.class) {
				return switch (m.getName()) {
				case "toString" -> "FakeJdbc:" + iface.getSimpleName();
				case "hashCode" -> System.identityHashCode(p);
				default -> p == args[0];
				};
			}
			return handler.invoke(m, args);
		});
	}

	private static Object defaultValue(Class<?> type) {
		if (!type.isPrimitive() || type == void.class) {
			return null;
		}
		if (type == boolean.class) {
			return false;
		}
		if (type == int.class) {
			return 0;
		}
		if (type == long.class) {
			return 0L;
		}
		if (type == short.class) {
			return (short) 0;
		}
		if (type == byte.class) {
			return (byte) 0;
		}
		if (type == char.class) {
			return (char) 0;
		}
		if (type == float.class) {
			return 0f;
		}
		return 0d;
	}
}