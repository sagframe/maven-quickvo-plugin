package org.sagacity.quickvo.golden;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * golden基线测试:用demo库表完整跑一遍代码生成,与expected目录逐文件比对。
 * 数据库不可达时自动跳过(本地需启动sqltoy-mysql9/sqltoy-pgvector容器)。
 */
public class GoldenGenerateTest {

	/**
	 * mysql服务器级连接(不带库名):golden测试的建库脚本先CREATE DATABASE,
	 * 若连到尚不存在的quickvo_demo会直接连接失败,导致全新容器上用例被误判为"数据库不可达"跳过
	 */
	private static final String MYSQL_SERVER_URL = "jdbc:mysql://localhost:3307/?"
			+ "useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
	private static final String PG_URL = "jdbc:postgresql://localhost:5433/postgres";
	private static final String PG_USER = "postgres";
	private static final String PG_PASSWORD = "Sqltoy@2026";

	/**
	 * 生成产物必须与expected基线一致(规范化换行后逐文件字节比对)
	 */
	@ParameterizedTest
	@ValueSource(strings = { "mysql", "postgresql", "fullmysql", "fullpg" })
	public void generatedFilesMatchGoldenBaseline(String database) throws Exception {
		boolean full = database.startsWith("full");
		String physical = full ? (database.equals("fullmysql") ? "mysql" : "postgresql") : database;
		Assumptions.assumeTrue(databaseReachable(physical), "数据库 " + physical + " 不可达,跳过golden测试");
		// pg基线含TypeMatrix的vector列:镜像缺少pgvector扩展时无法建表,必须给出明确跳过原因,
		// 而不是让CREATE TABLE静默失败后报"缺失文件"掩盖根因
		if ("postgresql".equals(physical)) {
			Assumptions.assumeTrue(extensionAvailable(PG_URL, PG_USER, PG_PASSWORD, "vector"),
					"数据库 postgresql 缺少pgvector扩展(vector列无法创建),跳过golden测试;请使用sqltoy-pgvector镜像");
		}
		// 4套基线(基础+全类型)的表集合均由fullcoverage脚本创建:
		// 基础postgresql基线含TypeMatrix/SpecialNote/SeqBill(fullcoverage独有),
		// 基础mysql基线含TypeMatrix/SpecialNote(同样fullcoverage独有)。
		// 历史实现只在full模式执行DDL,依赖"容器里先跑过fullcoverage"的隐式状态,
		// clean环境必然失败(且pg脚本会DROP SCHEMA很难与demo脚本共存),故统一按确定脚本建库
		applyDdl(physical, projectSqlDir().resolve(
				"mysql".equals(physical) ? "demo-fullcoverage-mysql.sql" : "demo-fullcoverage-postgresql.sql"));
		Path projectDir = Path.of(System.getProperty("user.dir"));
		Path expectedRoot = projectDir.resolve("src/test/resources/golden/expected/" + database);
		Path workRoot = projectDir.resolve("target/golden/verify/" + database);
		deleteRecursively(workRoot);
		Files.createDirectories(workRoot.getParent());

		Path config = projectDir.resolve((full ? "src/test/resources/fullcoverage/quickvo-fullcoverage-"
				: "src/test/resources/golden/quickvo-") + physical + ".xml");
		QuickVoTestRunner.run(config, workRoot);

		Path genRoot = workRoot.resolve("target/golden/gen/" + database);
		assertTrue(Files.isDirectory(genRoot), "生成目录不存在: " + genRoot);
		List<String> mismatches = new ArrayList<>();
		compareDirectories(expectedRoot, genRoot, mismatches);
		assertTrue(mismatches.isEmpty(),
				() -> "golden比对失败(" + database + "):\n" + String.join("\n", mismatches));

		// 二次运行走增量合并路径:不抛异常且产物零变化(视图无区域标记等场景不可中断任务)
		QuickVoTestRunner.run(config, workRoot);
		List<String> rerunMismatches = new ArrayList<>();
		compareDirectories(expectedRoot, genRoot, rerunMismatches);
		assertTrue(rerunMismatches.isEmpty(),
				() -> "二次运行后产物发生变化(" + database + "):\n" + String.join("\n", rerunMismatches));
	}

	private Path projectSqlDir() {
		return Path.of(System.getProperty("user.dir")).resolve("src/test/resources/sql");
	}

	/** 通过JDBC执行DDL建表脚本(语句以;结尾分隔) */
	private void applyDdl(String database, Path sqlFile) throws Exception {
		String url = "mysql".equals(database) ? MYSQL_SERVER_URL : PG_URL;
		String user = "mysql".equals(database) ? "root" : PG_USER;
		String password = "mysql".equals(database) ? "Sqltoy@2026" : PG_PASSWORD;
		String sql = Files.readString(sqlFile);
		// 统一按LF执行:脚本中的多行注释字面量会原样进入数据库注释,再经clearMistyChars
		// 把换行归一为空格(CRLF会变成两个空格、LF一个);仓库行尾随平台checkout变化,
		// 不统一会让同一脚本在不同平台产出不同注释内容,导致基线比对随机失败
		sql = sql.replace("\r\n", "\n").replace("\r", "\n");
		try (Connection conn = DriverManager.getConnection(url, user, password);
				java.sql.Statement st = conn.createStatement()) {
			// mysql脚本以USE开始(假定库已由容器初始化):全新服务器上先幂等建库,保证基线可复现
			if ("mysql".equals(database)) {
				// 基线脚本按任意顺序DROP/CREATE,存在外键时先DROP父表会失败;
				// 本连接只做建删表准备,关闭外键检查避免上一次失败残留状态导致重跑卡死
				st.execute("set foreign_key_checks=0");
				st.execute("create database if not exists quickvo_demo default character set utf8mb4"
						+ " collate utf8mb4_general_ci");
			}
			for (String part : sql.split(";\\s*[\\r\\n]")) {
				String stmt = part.replaceAll("(?m)^\\s*--.*$", "").trim();
				if (stmt.isEmpty()) {
					continue;
				}
				try {
					st.execute(stmt);
				} catch (SQLException e) {
					// 不再容忍一切DDL错误:CREATE EXTENSION/建表失败会让后续基线比对报"缺失文件",
					// 掩盖真正的环境/脚本根因,此处带语句片段直接失败
					throw new SQLException("DDL执行失败(" + sqlFile.getFileName() + "): "
							+ stmt.substring(0, Math.min(180, stmt.length())), e);
				}
			}
		}
	}

	/** 数据库是否提供指定扩展(pg的vector等):缺少时基线表无法创建,应给出明确跳过原因 */
	private boolean extensionAvailable(String url, String user, String password, String extension) {
		try (Connection conn = DriverManager.getConnection(url, user, password);
				java.sql.PreparedStatement ps = conn
						.prepareStatement("select 1 from pg_available_extensions where name = ?")) {
			ps.setString(1, extension);
			try (java.sql.ResultSet rs = ps.executeQuery()) {
				return rs.next();
			}
		} catch (Exception e) {
			return false;
		}
	}

	private boolean databaseReachable(String database) {
		String url = "mysql".equals(database) ? MYSQL_SERVER_URL : PG_URL;
		String user = "mysql".equals(database) ? "root" : "postgres";
		try (Connection conn = DriverManager.getConnection(url, user, "Sqltoy@2026")) {
			return conn.isValid(2);
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * 递归比对两个目录:文件集合一致且内容(换行规范化后)一致
	 */
	private void compareDirectories(Path expected, Path actual, List<String> mismatches) throws IOException {
		List<Path> expectedFiles = listFiles(expected);
		List<Path> actualFiles = listFiles(actual);
		List<String> expectedNames = expectedFiles.stream()
				.map(p -> expected.relativize(p).toString().replace('\\', '/')).sorted().toList();
		List<String> actualNames = actualFiles.stream()
				.map(p -> actual.relativize(p).toString().replace('\\', '/')).sorted().toList();
		if (!expectedNames.equals(actualNames)) {
			List<String> missing = new ArrayList<>(expectedNames);
			missing.removeAll(actualNames);
			List<String> extra = new ArrayList<>(actualNames);
			extra.removeAll(expectedNames);
			if (!missing.isEmpty()) {
				mismatches.add("缺失文件: " + missing);
			}
			if (!extra.isEmpty()) {
				mismatches.add("多余文件: " + extra);
			}
			return;
		}
		for (Path expectedFile : expectedFiles) {
			String relative = expected.relativize(expectedFile).toString();
			Path actualFile = actual.resolve(relative);
			String expectedContent = Files.readString(expectedFile).replace("\r\n", "\n");
			String actualContent = Files.readString(actualFile).replace("\r\n", "\n");
			if (!expectedContent.equals(actualContent)) {
				mismatches.add("内容不一致: " + relative);
			}
		}
	}

	private List<Path> listFiles(Path root) throws IOException {
		try (Stream<Path> stream = Files.walk(root)) {
			return stream.filter(Files::isRegularFile).toList();
		}
	}

	private void deleteRecursively(Path path) throws IOException {
		if (!Files.exists(path)) {
			return;
		}
		// 先遍历收集再删除:Files.walk持有目录句柄时边遍历边删目录在Windows上可能失败
		List<Path> paths;
		try (Stream<Path> stream = Files.walk(path)) {
			paths = stream.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList();
		}
		for (Path p : paths) {
			Files.deleteIfExists(p);
		}
	}
}
