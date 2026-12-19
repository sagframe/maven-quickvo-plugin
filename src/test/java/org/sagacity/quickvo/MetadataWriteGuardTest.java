package org.sagacity.quickvo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * 元数据读取失败既要让构建失败,也不能先覆盖既有正确产物:
 * 首次正常生成本地H2实体,再模拟主键元数据读取失败,断言本次运行跳过全部写入且原文件逐字节不变。
 */
public class MetadataWriteGuardTest {

	@Test
	public void metadataFailureShouldNotOverwriteExistingArtifacts() throws Exception {
		Path baseDir = Path.of(System.getProperty("user.dir"), "target",
				"metadata-write-guard-" + System.nanoTime());
		Files.createDirectories(baseDir);
		Path config = baseDir.resolve("quickvo.xml");
		String url = MetadataFailureDriver.PREFIX + "write_guard_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
		Files.writeString(config, """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" driver="%s" url="%s" username="sa" password=""/>
				<tasks dist="gen" encoding="UTF-8">
				<task active="true" include="^T_GUARD$" datasource="demo">
				<entity package="com.demo.entity" name="#{subName}"/>
				</task>
				</tasks>
				</quickvo>
				""".formatted(MetadataFailureDriver.class.getName(), url));
		// 首次引用触发测试驱动静态注册,随后DriverManager才能识别专用URL
		Class.forName(MetadataFailureDriver.class.getName());
		try (Connection conn = DriverManager.getConnection(url, "sa", "");
				java.sql.Statement st = conn.createStatement()) {
			st.execute("create table T_GUARD (ID integer not null primary key, NAME varchar(20))");
		}

		MetadataFailureDriver.failPrimaryKeys = false;
		new QuickVoRunner(new QuickVoContext(baseDir, config.toString())).run();
		Map<String, byte[]> before = snapshot(baseDir.resolve("gen"));
		assertFalse(before.isEmpty(), "首次正常生成应产生实体文件");
		assertTrue(before.values().stream()
				.anyMatch(bytes -> new String(bytes, StandardCharsets.UTF_8).contains("@Id")),
				"首次正常生成的实体应包含@Id注解");

		MetadataFailureDriver.failPrimaryKeys = true;
		try {
			QuickVoException error = assertThrows(QuickVoException.class,
					() -> new QuickVoRunner(new QuickVoContext(baseDir, config.toString())).run());
			assertTrue(error.getMessage().contains("simulated primary key permission denied"), error.getMessage());
			Map<String, byte[]> after = snapshot(baseDir.resolve("gen"));
			assertEquals(before.keySet(), after.keySet(), "失败运行不得新增或删除生成文件");
			for (Map.Entry<String, byte[]> entry : before.entrySet()) {
				assertArrayEquals(entry.getValue(), after.get(entry.getKey()),
						() -> "失败运行改写了已有产物: " + entry.getKey());
			}
		} finally {
			MetadataFailureDriver.failPrimaryKeys = false;
		}
	}

	private static Map<String, byte[]> snapshot(Path root) throws Exception {
		Map<String, byte[]> files = new TreeMap<>();
		try (Stream<Path> paths = Files.walk(root)) {
			for (Path file : paths.filter(Files::isRegularFile).toList()) {
				files.put(root.relativize(file).toString(), Files.readAllBytes(file));
			}
		}
		return files;
	}

	/**
	 * 测试专用JDBC驱动:把专用URL前缀映射为H2内存库,并可在连接上开启
	 * "DatabaseMetaData.getPrimaryKeys抛出权限错误"的故障开关。
	 */
	public static class MetadataFailureDriver implements Driver {
		static final String PREFIX = "jdbc:quickvo-metadata-failure:";
		static volatile boolean failPrimaryKeys;

		static {
			try {
				DriverManager.registerDriver(new MetadataFailureDriver());
			} catch (SQLException e) {
				throw new ExceptionInInitializerError(e);
			}
		}

		@Override
		public Connection connect(String url, Properties info) throws SQLException {
			if (!acceptsURL(url)) {
				return null;
			}
			Properties h2Info = new Properties();
			h2Info.setProperty("user", "sa");
			h2Info.setProperty("password", "");
			String h2Url = "jdbc:h2:mem:" + url.substring(PREFIX.length());
			Connection real = new org.h2.Driver().connect(h2Url, h2Info);
			DatabaseMetaData realMeta = real.getMetaData();
			DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
					MetadataWriteGuardTest.class.getClassLoader(), new Class<?>[] { DatabaseMetaData.class },
					(proxy, method, args) -> {
						if ("getPrimaryKeys".equals(method.getName()) && failPrimaryKeys) {
							throw new SQLException("simulated primary key permission denied", "42000");
						}
						try {
							return method.invoke(realMeta, args);
						} catch (InvocationTargetException e) {
							throw e.getCause();
						}
					});
			return (Connection) Proxy.newProxyInstance(MetadataWriteGuardTest.class.getClassLoader(),
					new Class<?>[] { Connection.class }, (proxy, method, args) -> {
						if ("getMetaData".equals(method.getName())) {
							return metadata;
						}
						try {
							return method.invoke(real, args);
						} catch (InvocationTargetException e) {
							throw e.getCause();
						}
					});
		}

		@Override
		public boolean acceptsURL(String url) {
			return url != null && url.startsWith(PREFIX);
		}

		@Override
		public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
			return new DriverPropertyInfo[0];
		}

		@Override
		public int getMajorVersion() {
			return 1;
		}

		@Override
		public int getMinorVersion() {
			return 0;
		}

		@Override
		public boolean jdbcCompliant() {
			return false;
		}

		@Override
		public Logger getParentLogger() throws SQLFeatureNotSupportedException {
			return Logger.getLogger("quickvo-metadata-failure-driver");
		}
	}
}
