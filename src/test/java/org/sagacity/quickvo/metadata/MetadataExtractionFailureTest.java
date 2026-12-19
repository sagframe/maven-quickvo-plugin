package org.sagacity.quickvo.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * 元数据提取失败必须经errorSink令构建失败;但方言自己的兜底查询不能吞掉终态异常。
 * MySQL的getPrimaryKeys会用DESC兜底、Impala用DESCRIBE兜底:兜底也失败时必须上抛,
 * 只有驱动明确不支持(SQLFeatureNotSupportedException/SQLState 0A)才允许降级为空集。
 */
public class MetadataExtractionFailureTest {

	@Test
	public void mysqlPrimaryKeyFailureAfterDescFallbackShouldReachErrorSink() throws Exception {
		SQLException jdbcFailure = new SQLException("metadata permission denied", "42000");
		SQLException descFailure = new SQLException("DESC connection lost", "08006");
		List<String> errors = new ArrayList<>();
		DataSourceModel config = config("jdbc:mysql://localhost:3306/demo");
		try (DbSession session = new DbSession(
				fakeConnection("MySQL", 8, jdbcFailure, descFailure), config)) {
			MetadataReader reader = new MetadataReader(session, Logger.getLogger("metadata-failure-test"),
					errors::add);
			assertTrue(reader.getTablePrimaryKeys("t_order").isEmpty());
		}
		assertEquals(1, errors.size(), errors.toString());
		assertTrue(errors.get(0).contains("DESC connection lost"), errors.toString());
	}

	@Test
	public void mysqlUnsupportedPrimaryKeyMetadataShouldRemainEmptyWithoutError() throws Exception {
		SQLFeatureNotSupportedException unsupported = new SQLFeatureNotSupportedException(
				"primary key metadata not supported", "0A000");
		List<String> errors = new ArrayList<>();
		DataSourceModel config = config("jdbc:mysql://localhost:3306/demo");
		try (DbSession session = new DbSession(
				fakeConnection("MySQL", 8, unsupported, unsupported), config)) {
			MetadataReader reader = new MetadataReader(session, Logger.getLogger("metadata-failure-test"),
					errors::add);
			assertTrue(reader.getTablePrimaryKeys("t_order").isEmpty());
		}
		assertTrue(errors.isEmpty(), errors.toString());
	}

	@Test
	public void impalaDescribeFailureShouldReachErrorSink() throws Exception {
		SQLException describeFailure = new SQLException("DESCRIBE permission denied", "42000");
		List<String> errors = new ArrayList<>();
		DataSourceModel config = config("jdbc:impala://localhost:21050/default");
		try (DbSession session = new DbSession(
				fakeConnection("Impala", 4, describeFailure, describeFailure), config)) {
			MetadataReader reader = new MetadataReader(session, Logger.getLogger("metadata-failure-test"),
					errors::add);
			assertTrue(reader.getTablePrimaryKeys("t_order").isEmpty());
		}
		assertEquals(1, errors.size(), errors.toString());
		assertTrue(errors.get(0).contains("DESCRIBE permission denied"), errors.toString());
	}

	private static DataSourceModel config(String url) {
		DataSourceModel config = new DataSourceModel();
		config.setUrl(url);
		return config;
	}

	/**
	 * 轻量JDBC桩:DatabaseMetaData.getPrimaryKeys与Connection.createStatement抛出指定异常,
	 * 分别模拟MySQL主键查询/DESC兜底、Impala DESCRIBE的失败路径。
	 */
	private static Connection fakeConnection(String product, int majorVersion, SQLException metadataFailure,
			SQLException statementFailure) {
		DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
				MetadataExtractionFailureTest.class.getClassLoader(), new Class<?>[] { DatabaseMetaData.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getDatabaseProductName" -> product;
				case "getDatabaseMajorVersion" -> majorVersion;
				case "getSchemas" -> emptyResultSet();
				case "getPrimaryKeys" -> throw metadataFailure;
				default -> defaultValue(method.getReturnType());
				});
		return (Connection) Proxy.newProxyInstance(MetadataExtractionFailureTest.class.getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getMetaData" -> metadata;
				case "isClosed" -> false;
				case "createStatement" -> throw statementFailure;
				default -> defaultValue(method.getReturnType());
				});
	}

	private static ResultSet emptyResultSet() {
		return (ResultSet) Proxy.newProxyInstance(MetadataExtractionFailureTest.class.getClassLoader(),
				new Class<?>[] { ResultSet.class }, (proxy, method, args) -> switch (method.getName()) {
				case "next" -> false;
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
