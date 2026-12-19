package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.golden.QuickVoTestRunner;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * Doris的@MppTable真库回归(需doris容器,不可达时跳过),分两层:
 * 1) 解析层:SHOW CREATE TABLE解析ENGINE=OLAP/keyModel/DISTRIBUTED BY/BUCKETS/PROPERTIES,
 *    环境默认属性(replication/storage等)过滤,仅保留用户显式设置的表级属性;
 * 2) 渲染层:quickvo.xml端到端跑一次完整生成(方言解析->注解拼装->模板渲染->import管理),
 *    断言产物实体携带@MppTable注解关键内容(contains断言,不做字节级基线比对,
 *    避免Doris版本回显漂移导致的假红与基线维护成本)。
 * Doris兼容mysql协议,经mysql驱动连接FE的查询端口(容器内9030,宿主机映射9031;9030留给StarRocks)
 */
public class DorisMppTableIntegrationTest {

	private static final String SERVER_URL = System.getProperty("quickvo.test.doris.server.url",
			"jdbc:mysql://localhost:9031/?useSSL=false");
	private static final String URL = System.getProperty("quickvo.test.doris.url",
			"jdbc:mysql://localhost:9031/quickvo_demo?useSSL=false");
	private static final String USER = System.getProperty("quickvo.test.doris.user", "root");
	private static final String PASSWORD = System.getProperty("quickvo.test.doris.password", "");

	@Test
	public void mppTableInfoShouldMatchRealShowCreate() throws Exception {
		Assumptions.assumeTrue(reachable(), "Doris不可达,跳过MPP真库回归");
		prepareDatabase();
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			createMppTable(st, "QS_IT_DORIS");
			// 打印真实SHOW CREATE回显,锁定ENGINE=OLAP判据在当前Doris版本下的事实
			try (ResultSet rs = st.executeQuery("SHOW CREATE TABLE QS_IT_DORIS")) {
				if (rs.next()) {
					System.out.println("[doris] show create:\n" + rs.getString(2));
				}
			}
			try {
				try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
						DbSession db = new DbSession(conn, dorisConfig())) {
					MppTableInfo info = new MySqlDialect(DbType.MYSQL).getMppTableInfo(db, "QS_IT_DORIS");
					assertEquals("OLAP", info.engine());
					assertEquals("UNIQUE", info.keyModel());
					assertArrayEquals(new String[] { "TRADE_ID", "TRADE_DATE" }, info.orderBy());
					assertArrayEquals(new String[] { "TRADE_ID" }, info.distributedBy());
					assertEquals(1, info.buckets());
					// 环境默认属性过滤,用户显式设置的表级语义属性(bloom filter)保留
					assertTrue(java.util.Arrays.asList(info.properties()).contains("bloom_filter_columns=TRADE_ID"),
							() -> "properties=" + java.util.Arrays.toString(info.properties()));
					for (String prop : info.properties()) {
						assertFalse(prop.startsWith("replication_"), "replication属性须过滤: " + prop);
					}
				}
			} finally {
				dropTable(st, "QS_IT_DORIS");
			}
		}
	}

	@Test
	public void generatedEntityShouldRenderMppTableAnnotation() throws Exception {
		Assumptions.assumeTrue(reachable(), "Doris不可达,跳过MPP渲染真库回归");
		prepareDatabase();
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			createMppTable(st, "QS_MPP_DORIS");
			try {
				// 用target目录而非@TempDir:LoggerUtil会在baseDir创建quickvo.log并被FileHandler锁定,
				// Windows下@TempDir清理会因文件锁失败(与XmlConfigParserTest的既定做法一致)
				Path workDir = Path.of(System.getProperty("user.dir"), "target",
						"doris-mpp-" + System.nanoTime());
				Files.createDirectories(workDir);
				Path config = workDir.resolve("quickvo.xml");
				Files.writeString(config, quickvoXml());
				QuickVoTestRunner.run(config, workDir);
				Path genRoot = workDir.resolve("target/gen");
				assertTrue(Files.isDirectory(genRoot), "生成目录不存在: " + genRoot);
				String annotated = null;
				List<Path> generated;
				try (var files = Files.walk(genRoot)) {
					generated = files.filter(Files::isRegularFile).toList();
				}
				for (Path file : generated) {
					String content = Files.readString(file);
					if (content.contains("@MppTable(")) {
						annotated = content;
					}
				}
				assertNotNull(annotated, () -> "生成产物须包含@MppTable注解,实际产物: " + generated);
				final String annotation = annotated;
				// 注解各属性与import按真实渲染格式断言(csvQuoted为"v1","v2"形态)
				assertTrue(annotation.contains("@MppTable(engine=\"OLAP\""), () -> annotation);
				assertTrue(annotation.contains("keyModel=\"UNIQUE\""), () -> annotation);
				assertTrue(annotation.contains("orderBy={\"TRADE_ID\",\"TRADE_DATE\"}"), () -> annotation);
				assertTrue(annotation.contains("distributedBy={\"TRADE_ID\"}"), () -> annotation);
				assertTrue(annotation.contains("buckets=1"), () -> annotation);
				// Doris不同版本会自动追加默认属性(fast_schema_evolution等),仅断言显式配置的属性存在
				assertTrue(annotation.contains("bloom_filter_columns=TRADE_ID"), () -> annotation);
				assertTrue(annotation.contains("import org.sagacity.sqltoy.config.annotation.MppTable;"),
						() -> annotation);
			} finally {
				dropTable(st, "QS_MPP_DORIS");
			}
		}
	}

	/** 库不存在时URL带库名会连接失败,先经服务器级连接幂等建库 */
	private static void prepareDatabase() throws Exception {
		try (Connection server = DriverManager.getConnection(SERVER_URL, USER, PASSWORD);
				Statement st = server.createStatement()) {
			st.execute("CREATE DATABASE IF NOT EXISTS quickvo_demo");
		}
	}

	private static void createMppTable(Statement st, String tableName) throws Exception {
		st.execute("DROP TABLE IF EXISTS " + tableName);
		// replication_allocation在部分Doris版本不受支持(单节点默认副本即可),仅保留bloom_filter
		st.execute("CREATE TABLE " + tableName + " (TRADE_ID bigint NOT NULL, TRADE_DATE date NOT NULL)"
				+ " ENGINE=OLAP UNIQUE KEY(TRADE_ID, TRADE_DATE)"
				+ " DISTRIBUTED BY HASH(TRADE_ID) BUCKETS 1"
				+ " PROPERTIES(\"bloom_filter_columns\" = \"TRADE_ID\")");
	}

	private static void dropTable(Statement st, String tableName) {
		try {
			st.execute("DROP TABLE IF EXISTS " + tableName);
		} catch (Exception ignore) {
			// 清理失败不掩盖原始断言失败
		}
	}

	private static DataSourceModel dorisConfig() {
		DataSourceModel config = new DataSourceModel();
		config.setUrl(URL);
		config.setDriver("com.mysql.cj.jdbc.Driver");
		config.setUsername(USER);
		config.setPassword(PASSWORD);
		config.setCatalog("quickvo_demo");
		return config;
	}

	/** 端到端生成用quickvo.xml(与golden配置同构,仅指向Doris数据源) */
	private static String quickvoXml() {
		return "<quickvo xmlns=\"http://www.sagframe.com/schema/quickvo\">\n"
				+ "<property name=\"project.version\" value=\"1.0.0\"/>\n"
				+ "<property name=\"project.name\" value=\"doris-mpp-verify\"/>\n"
				+ "<datasource name=\"demo\" driver=\"com.mysql.cj.jdbc.Driver\" url=\"" + xmlEscape(URL)
				+ "\" username=\"" + xmlEscape(USER) + "\" password=\"" + xmlEscape(PASSWORD)
				+ "\" catalog=\"quickvo_demo\"/>\n"
				+ "<tasks dist=\"target/gen\" encoding=\"UTF-8\">\n"
				+ "<task active=\"true\" author=\"verify\" include=\"(?i)^QS_MPP_DORIS$\" datasource=\"demo\">\n"
				+ "<entity package=\"com.qv.doris.entity\" substr=\"QS_\" name=\"#{subName}\"/>\n"
				+ "</task>\n"
				+ "</tasks>\n"
				+ "</quickvo>\n";
	}

	private static String xmlEscape(String value) {
		return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
				.replace("\"", "&quot;");
	}

	private boolean reachable() {
		try {
			Class.forName("com.mysql.cj.jdbc.Driver");
		} catch (Exception e) {
			return false;
		}
		// 服务器级探测:库尚不存在时带库名的URL必然连接失败,会误判不可达
		try (Connection conn = DriverManager.getConnection(SERVER_URL, USER, PASSWORD)) {
			return conn.isValid(2);
		} catch (Exception e) {
			return false;
		}
	}
}
