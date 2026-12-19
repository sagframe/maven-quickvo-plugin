package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * Oracle11序列默认值归一回归:DbType按版本折叠出ORACLE11,
 * 序列默认值→自增的归一不得只认ORACLE而漏掉ORACLE11(否则产物带非法defaultValue且丢失自增策略)
 */
public class Oracle11SequenceDefaultTest {

	private static List<TableColumnMeta> mergeOneColumn(int oracleMajorVersion) throws Exception {
		FakeJdbc jdbc = new FakeJdbc("Oracle", oracleMajorVersion, null);
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:oracle:thin:@localhost:1521/orcl");
		try (DbSession db = new DbSession(jdbc.connection(), config)) {
			var rs = jdbc.resultSet(List.of(Map.of(
					"TABLE_NAME", "T_SEQ", "COLUMN_NAME", "ID", "COLUMN_DEF", "SEQ_ID.NEXTVAL",
					"DATA_TYPE", 2, "TYPE_NAME", "NUMBER", "COLUMN_SIZE", 10, "DECIMAL_DIGITS", 0,
					"NUM_PREC_RADIX", 10, "IS_AUTOINCREMENT", "NO", "NULLABLE", 1)));
			return new JdbcDialect(db.getDbType()).mergeColumnMeta(db, rs, null, "T_SEQ");
		}
	}

	@Test
	public void oracle11SequenceDefaultShouldNormalizeToAutoIncrement() throws Exception {
		List<TableColumnMeta> cols = mergeOneColumn(11);
		assertEquals(1, cols.size());
		assertTrue(cols.get(0).isAutoIncrement(), "Oracle11序列默认值须归一为自增");
		assertNull(cols.get(0).getColDefault(), "序列表达式不得残留为defaultValue");
	}

	@Test
	public void oracle12PlusSequenceDefaultShouldStillNormalize() throws Exception {
		List<TableColumnMeta> cols = mergeOneColumn(19);
		assertEquals(1, cols.size());
		assertTrue(cols.get(0).isAutoIncrement());
		assertNull(cols.get(0).getColDefault());
	}
}