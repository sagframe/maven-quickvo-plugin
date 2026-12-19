package org.sagacity.quickvo.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableConstractModel;

/**
 * 外键行去重回归(需PostgreSQL,不可达时跳过):
 * 1) 导出方向:不同子表可以有同名约束(约束名只需表内唯一),去重键必须包含子表名,
 *    否则后一个子表的@OneToMany会被静默丢弃;
 * 2) 约束名/列名含"|"时,字符串拼接键会碰撞,结构化键必须区分。
 */
public class MetadataReaderExportKeysTest {

	private static final String URL = System.getProperty("quickvo.test.pg.url",
			"jdbc:postgresql://localhost:5433/postgres");
	private static final String USER = System.getProperty("quickvo.test.pg.user", "postgres");
	private static final String PASSWORD = System.getProperty("quickvo.test.pg.password", "Sqltoy@2026");

	@Test
	public void duplicateFkNamesAcrossChildTablesShouldBothBeReturned() throws Exception {
		Assumptions.assumeTrue(reachable(), "PostgreSQL不可达,跳过外键去重回归");
		String schema = "qv_fk_test_" + System.nanoTime();
		DataSourceModel config = new DataSourceModel();
		config.setUrl(URL);
		config.setDriver("org.postgresql.Driver");
		config.setUsername(USER);
		config.setPassword(PASSWORD);
		config.setSchema(schema);
		boolean created = false;
		try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
				Statement st = ddl.createStatement()) {
			st.execute("create schema " + schema);
			created = true;
			st.execute("create table " + schema + ".parent (id int primary key)");
			st.execute("create table " + schema + ".child_a (user_id int,"
					+ " constraint fk_user foreign key (user_id) references " + schema + ".parent(id))");
			st.execute("create table " + schema + ".child_b (user_id int,"
					+ " constraint fk_user foreign key (user_id) references " + schema + ".parent(id))");
			st.execute("create table " + schema + ".parent_pipe (id int primary key)");
			// 两个不同外键,但字符串拼接后的旧键相同:a|b|c|id
			st.execute("create table " + schema + ".pipe_child (c int, \"b|c\" int,"
					+ " constraint \"a|b\" foreign key (c) references " + schema + ".parent_pipe(id),"
					+ " constraint \"a\" foreign key (\"b|c\") references " + schema + ".parent_pipe(id))");
			try (Connection meta = DriverManager.getConnection(URL, USER, PASSWORD);
					DbSession session = new DbSession(meta, config)) {
				MetadataReader reader = new MetadataReader(session, Logger.getLogger("metadata-test"));
				List<TableConstractModel> exportKeys = reader.getTableExportKeys("parent");
				assertEquals(2, exportKeys.size(), "两个子表各有一个同名fk_user,都必须保留");
				Set<String> children = exportKeys.stream().map(TableConstractModel::getPkRefTableName)
						.collect(Collectors.toSet());
				assertEquals(Set.of("child_a", "child_b"), children);
				// 分隔符碰撞:两个不同外键不能因为"|"拼接而合并
				assertEquals(2, reader.getTableImpForeignKeys("pipe_child").size(),
						"含|的约束名/列名不得触发去重键碰撞");
			}
		} finally {
			if (created) {
				try (Connection ddl = DriverManager.getConnection(URL, USER, PASSWORD);
						Statement st = ddl.createStatement()) {
					st.execute("drop schema " + schema + " cascade");
				} catch (SQLException ignore) {
					// 清理失败不掩盖原始断言失败
				}
			}
		}
	}

	private boolean reachable() {
		try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD)) {
			return conn.isValid(2);
		} catch (Exception e) {
			return false;
		}
	}
}
