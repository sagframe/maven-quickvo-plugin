package org.sagacity.quickvo.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * IoTDB省略schema时用connection.getSchema()回退,回退值必须命中实际的数据库清单。
 * 数据库数量超过探测上限时仍须命中靠后的合法库,不能因清单截断清空schema。
 */
public class DbSessionIoTDBSchemaTest {

	@Test
	public void iotdbUrlDatabaseBeyondFirstFiftyShouldStillBeResolved() throws Exception {
		List<String> databases = new ArrayList<>();
		for (int i = 1; i <= 60; i++) {
			databases.add(String.format("db_%02d", i));
		}
		try (DbSession session = new DbSession(fakeConnection(databases, "db_60"),
				config("jdbc:iotdb://127.0.0.1:6667/db_60?sql_dialect=table"))) {
			assertEquals(DbType.IOTDB, session.getDbType());
			assertNull(session.getCatalog());
			assertEquals("db_60", session.getSchema());
		}
	}

	@Test
	public void iotdbInvalidUrlSchemaShouldStillBeRejectedBeyondFiftyDatabases() throws Exception {
		List<String> databases = new ArrayList<>();
		for (int i = 1; i <= 60; i++) {
			databases.add(String.format("db_%02d", i));
		}
		try (DbSession session = new DbSession(fakeConnection(databases, "?sql_dialect=table"),
				config("jdbc:iotdb://127.0.0.1:6667/?sql_dialect=table"))) {
			assertNull(session.getSchema(), "URL未选库时驱动回显的查询串不能因清单超过50条而被当作schema");
		}
	}

	private static DataSourceModel config(String url) {
		DataSourceModel config = new DataSourceModel();
		config.setUrl(url);
		config.setDriver("org.apache.iotdb.jdbc.IoTDBDriver");
		return config;
	}

	/** 轻量JDBC桩:模拟SHOW DATABASES返回的清单和connection.getSchema()回显值 */
	private static Connection fakeConnection(List<String> databases, String reportedSchema) {
		final int[] cursor = { -1 };
		ResultSet schemas = (ResultSet) Proxy.newProxyInstance(
				DbSessionIoTDBSchemaTest.class.getClassLoader(), new Class<?>[] { ResultSet.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "next" -> ++cursor[0] < databases.size();
				case "getString" -> databases.get(cursor[0]);
				case "isClosed" -> false;
				default -> defaultValue(method.getReturnType());
				});
		DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
				DbSessionIoTDBSchemaTest.class.getClassLoader(), new Class<?>[] { DatabaseMetaData.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getDatabaseProductName" -> "IoTDB";
				case "getDatabaseMajorVersion" -> 2;
				case "getSchemas" -> schemas;
				default -> defaultValue(method.getReturnType());
				});
		return (Connection) Proxy.newProxyInstance(DbSessionIoTDBSchemaTest.class.getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getMetaData" -> metadata;
				case "getSchema" -> reportedSchema;
				case "isClosed" -> false;
				default -> defaultValue(method.getReturnType());
				});
	}

	private static Object defaultValue(Class<?> type) {
		if (!type.isPrimitive() || type == void.class) {
			return null;
		}
		if (type == boolean.class) {
			return false;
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
			return '\0';
		}
		if (type == float.class) {
			return 0f;
		}
		if (type == double.class) {
			return 0d;
		}
		return 0;
	}
}
