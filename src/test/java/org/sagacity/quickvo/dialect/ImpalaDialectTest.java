package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * Impala主键提取回归:DESCRIBE仅Kudu表返回primary_key列(官方文档),
 * 非Kudu表(无主键概念)须按列存在性静默返回空,不得以异常为控制流逐表刷warning;
 * Kudu表主键提取保持可用
 */
public class ImpalaDialectTest {

	private static DbSession openSession(FakeJdbc jdbc) throws Exception {
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:impala://localhost:21050/default");
		return new DbSession(jdbc.connection(), config);
	}

	@Test
	public void nonKuduDescribeShouldReturnEmptyWithoutWarning() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Impala", 4, "default");
		jdbc.setRows(List.of(Map.of("name", "id", "type", "bigint", "comment", "")));
		Logger dialectLogger = Logger.getLogger("sagacity.quickvo.dialect");
		List<LogRecord> warnings = new ArrayList<>();
		Handler capture = new Handler() {
			@Override
			public void publish(LogRecord record) {
				if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
					warnings.add(record);
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		dialectLogger.addHandler(capture);
		try (DbSession db = openSession(jdbc)) {
			List<String> pks = new ImpalaDialect(DbType.IMPALA).getPrimaryKeys(db, "my_table");
			assertTrue(pks.isEmpty());
		} finally {
			dialectLogger.removeHandler(capture);
		}
		assertTrue(warnings.isEmpty(), () -> "非Kudu表无主键属正常形态,不得刷warning: " + warnings.size());
		assertTrue(jdbc.statements.get(0).sql.contains("`my_table`"), () -> "表名须反引号转义: " + jdbc.statements.get(0).sql);
	}

	@Test
	public void kuduDescribeShouldStillExtractPrimaryKeys() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Impala", 4, "default");
		jdbc.setRows(List.of(
				Map.of("name", "id", "type", "bigint", "comment", "", "primary_key", true),
				Map.of("name", "val", "type", "string", "comment", "", "primary_key", false)));
		try (DbSession db = openSession(jdbc)) {
			List<String> pks = new ImpalaDialect(DbType.IMPALA).getPrimaryKeys(db, "kudu_table");
			assertEquals(List.of("id"), pks);
		}
	}
}