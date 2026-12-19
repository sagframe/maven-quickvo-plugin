package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.golden.QuickVoTestRunner;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;
import org.sagacity.quickvo.model.TableMeta;

/**
 * IoTDB 2.0 table model 真库回归(iotdb-jdbc 2.0.12,不可达时自动跳过):
 * 1) DbSession 无 schema 配置时按 connection.getSchema() 取数据库名;
 * 2) JDBC 元数据 + information_schema.category 得出 time+all TAG 主键、仅 TIME 非空、注释和类型名;
 * 3) quickvo.xml 端到端生成:INT32->Integer、INT64->Long、nullable、@Id、无合成 pk_constraint。
 */
public class IoTDBDialectIntegrationTest {

	private static final String URL = System.getProperty("quickvo.test.iotdb.url",
			"jdbc:iotdb://127.0.0.1:6667/sqltoy_iotdb_probe?sql_dialect=table");
	private static final String USER = System.getProperty("quickvo.test.iotdb.user", "root");
	private static final String PASSWORD = System.getProperty("quickvo.test.iotdb.password", "root");

	private static final String TABLE = "qs_iotdb_entity";

	@Test
	public void metadataDiscoverTimePlusTagsAndNullableCatalog() throws Exception {
		Assumptions.assumeTrue(reachable(), "IoTDB不可达,跳过方言真库回归");
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD); Statement st = ddl.createStatement()) {
			createTable(st);
			try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
					DbSession db = new DbSession(conn, config(false))) {
				assertEquals(DbType.IOTDB, db.getDbType());
				// 未配置 schema 时回退 connection.getSchema()(数据库名); driver getCatalog() 是 Apache IoTDB 不可用
				assertEquals("sqltoy_iotdb_probe", db.getSchema());
				assertNull(db.getCatalog());
				MetadataDialect dialect = Dialects.of(db);
				assertTrue(dialect instanceof IoTDBDialect);

				TableMeta table = null;
				for (TableMeta candidate : dialect.listTables(db)) {
					if (TABLE.equalsIgnoreCase(candidate.getTableName())) {
						table = candidate;
					}
				}
				assertTrue(table != null, "listTables 应返回 " + TABLE);
				assertEquals("device metric table", table.getTableRemark());

				List<TableColumnMeta> columns = dialect.getColumns(db, TABLE, false);
				TableColumnMeta time = find(columns, "time");
				TableColumnMeta device = find(columns, "device_id");
				TableColumnMeta temperature = find(columns, "temperature");
				TableColumnMeta status = find(columns, "status");
				assertEquals("TIMESTAMP", time.getTypeName());
				assertFalse(time.isNullable());
				assertTrue(device.isNullable(), "TAG 列可空");
				assertTrue(temperature.isNullable(), "FIELD 列可空");
				assertEquals("FLOAT", temperature.getTypeName());
				assertEquals("INT32", status.getTypeName());
				assertEquals("temperature value", temperature.getColRemark());

				assertEquals(List.of("time", "device_id", "region"), dialect.getPrimaryKeys(db, TABLE));
				assertNull(dialect.getPkConstraint(db, TABLE), "IoTDB无命名主键约束,不能输出合成PRIMARY");
				assertTrue(dialect.getIndexInfo(db, TABLE, null).isEmpty(), "IoTDB无二级索引");
			} finally {
				dropTable(st);
			}
		}
	}

	@Test
	public void wrongSchemaShouldYieldNoTablesInsteadOfNpe() throws Exception {
		Assumptions.assumeTrue(reachable(), "IoTDB不可达,跳过方言真库回归");
		DataSourceModel wrongSchema = config(false);
		wrongSchema.setSchema("no_such_db");
		try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
				DbSession db = new DbSession(conn, wrongSchema)) {
			assertEquals("no_such_db", db.getSchema());
			// 驱动对不存在的库返回null结果集,须按空表清单处理而不是抛NPE
			assertTrue(Dialects.of(db).listTables(db).isEmpty(), "库名不存在时应返回空表清单");
		}
	}

	@Test
	public void urlWithoutDatabaseShouldNotUseQueryStringAsSchema() throws Exception {
		Assumptions.assumeTrue(reachable(), "IoTDB不可达,跳过方言真库回归");
		String url = URL.replaceFirst("/[^/?]*\\?", "/?");
		DataSourceModel config = config(false);
		config.setUrl(url);
		try (Connection conn = DriverManager.getConnection(url, USER, PASSWORD); DbSession db = new DbSession(conn, config)) {
			// URL未选库时驱动connection.getSchema()回显"?sql_dialect=table",不得采信为schema
			assertNull(db.getSchema());
			assertTrue(Dialects.of(db).listTables(db).isEmpty(), "未选库时应返回空表清单");
		}
	}

	@Test
	public void quickvoShouldGenerateCompilableIoTDBEntityMetadata() throws Exception {
		Assumptions.assumeTrue(reachable(), "IoTDB不可达,跳过quickvo生成回归");
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD); Statement st = ddl.createStatement()) {
			createTable(st);
			try {
				// 沿用Doris集成测试约定:用target下的独立目录,避免Windows下quickvo.log文件锁无法清理
				Path workDir = Path.of(System.getProperty("user.dir"), "target", "iotdb-" + System.nanoTime());
				Files.createDirectories(workDir);
				Path config = workDir.resolve("quickvo.xml");
				Files.writeString(config, quickvoXml());
				QuickVoTestRunner.run(config, workDir);

				Path genRoot = workDir.resolve("target/gen");
				String entity = null;
				try (var files = Files.walk(genRoot)) {
					for (Path file : files.filter(Files::isRegularFile).toList()) {
						String content = Files.readString(file);
						if (content.contains("@Entity(tableName=\"" + TABLE + "\"")) {
							entity = content;
							break;
						}
					}
				}
				assertTrue(entity != null, "未找到 IoTDB 实体生成物: " + genRoot);
				String source = entity;
				assertTrue(source.contains("@Id") && count(source, "@Id") == 3, source);
				assertTrue(source.contains("@Column(name=\"status\""), source);
				assertTrue(source.contains("type=JdbcTypes.INTEGER,nativeType=\"INT32\""), source);
				assertTrue(source.contains("protected Integer status;"), source);
				assertTrue(source.contains("type=JdbcTypes.BIGINT,nativeType=\"INT64\""), source);
				assertTrue(source.contains("protected Long count64;"), source);
				assertTrue(source.contains("type=JdbcTypes.BOOLEAN,nativeType=\"BOOLEAN\""), source);
				assertTrue(source.contains("type=JdbcTypes.DOUBLE,nativeType=\"DOUBLE\""), source);
				assertTrue(source.contains("type=JdbcTypes.FLOAT,nativeType=\"FLOAT\""), source);
				assertTrue(source.contains("type=JdbcTypes.VARCHAR,nativeType=\"TEXT\""), source);
				assertFalse(source.contains("BigInteger count64"), "INT64应映射Long而不是BigInteger");
				assertFalse(source.contains("Long status"), "INT32应映射Integer而不是Long");
				// TIMESTAMP 的 time 列 nullable=false,而 TAG/ATTRIBUTE/FIELD 为 true
				assertTrue(source.contains("name=\"time\"") && source.contains("nullable=false"), source);
				assertTrue(source.contains("name=\"temperature\""), source);
				assertTrue(source.contains("comment=\"temperature value\""), source);
				assertFalse(source.contains("pk_constraint="), "IoTDB不应生成合成主键约束名");
			} finally {
				dropTable(st);
			}
		}
	}

	private static DataSourceModel config(boolean withSchema) {
		DataSourceModel config = new DataSourceModel();
		config.setUrl(URL);
		config.setDriver("org.apache.iotdb.jdbc.IoTDBDriver");
		config.setUsername(USER);
		config.setPassword(PASSWORD);
		if (withSchema) {
			config.setSchema("sqltoy_iotdb_probe");
		}
		return config;
	}

	private static void createTable(Statement st) throws Exception {
		st.execute("DROP TABLE IF EXISTS " + TABLE);
		st.execute("CREATE TABLE " + TABLE + " ("
				+ "time TIMESTAMP TIME, device_id STRING TAG, region STRING TAG, "
				+ "model STRING ATTRIBUTE COMMENT 'device model', temperature FLOAT FIELD COMMENT 'temperature value', "
				+ "humidity DOUBLE FIELD, status INT32 FIELD, count64 INT64 FIELD, active BOOLEAN FIELD, "
				+ "note TEXT FIELD, payload BLOB FIELD) COMMENT 'device metric table'");
	}

	private static void dropTable(Statement st) {
		try {
			st.execute("DROP TABLE IF EXISTS " + TABLE);
		} catch (Exception ignore) {
			// 清理失败不掩盖原始断言失败
		}
	}

	private static TableColumnMeta find(List<TableColumnMeta> columns, String name) {
		for (TableColumnMeta column : columns) {
			if (name.equalsIgnoreCase(column.getColName())) {
				return column;
			}
		}
		throw new AssertionError("column not found: " + name);
	}

	private static int count(String source, String token) {
		int count = 0;
		int index = -1;
		while ((index = source.indexOf(token, index + 1)) >= 0) {
			count++;
			// 只统计注解行,avoid import中Id标识符被命中
			if (index > 0 && source.charAt(index - 1) == '.') {
				count--;
			}
		}
		return count;
	}

	private boolean reachable() {
		try {
			Class.forName("org.apache.iotdb.jdbc.IoTDBDriver");
		} catch (Exception e) {
			return false;
		}
		try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD)) {
			return conn.isValid(2);
		} catch (Exception e) {
			return false;
		}
	}

	private String quickvoXml() {
		return "<quickvo xmlns=\"http://www.sagframe.com/schema/quickvo\">\n"
				+ "<property name=\"project.version\" value=\"1.0.0\"/>\n"
				+ "<property name=\"project.name\" value=\"iotdb-verify\"/>\n"
				+ "<datasource name=\"demo\" driver=\"org.apache.iotdb.jdbc.IoTDBDriver\" url=\"" + xmlEscape(URL)
				+ "\" username=\"" + xmlEscape(USER) + "\" password=\"" + xmlEscape(PASSWORD) + "\"/>\n"
				+ "<tasks dist=\"target/gen\" encoding=\"UTF-8\">\n"
				+ "<task active=\"true\" author=\"verify\" include=\"(?i)^" + TABLE + "$\" datasource=\"demo\">\n"
				+ "<entity package=\"com.qv.iotdb.entity\" substr=\"qs_\" name=\"#{subName}\"/>\n"
				+ "</task>\n" + "</tasks>\n" + "</quickvo>\n";
	}

	private static String xmlEscape(String value) {
		return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
				.replace("\"", "&quot;");
	}
}
