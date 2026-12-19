package org.sagacity.quickvo.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * DB2方言单测:生成列表达式归一(SYSCAT.COLUMNS.TEXT带AS/GENERATED ALWAYS AS前缀)
 * 与表分区提取(syscat.datapartitionexpression键列+syscat.datapartitions双边界明细)
 */
public class Db2DialectTest {

	@Test
	public void generatedExpressionShouldStripAsWrapper() {
		assertEquals("(BASE_VAL * 2)", Db2Dialect.generatedExpression("AS (BASE_VAL * 2)"));
		assertEquals("((A + B) * C)", Db2Dialect.generatedExpression("GENERATED ALWAYS AS ((A + B) * C)"));
		assertEquals("(A + B)", Db2Dialect.generatedExpression("AS (A + B)"));
	}

	@Test
	public void generatedExpressionShouldIgnoreBlankOrIdentityText() {
		assertNull(Db2Dialect.generatedExpression(null));
		assertNull(Db2Dialect.generatedExpression("  "));
		assertNull(Db2Dialect.generatedExpression("AS "));
	}

	@Test
	public void tablePartitionShouldAssembleRangeExpressionAndDefs() throws Exception {
		FakeJdbc jdbc = new FakeJdbc("DB2/LINUXX8664", 11, null);
		// 查询1:syscat.datapartitionexpression键列(键列名大写存储);查询2:syscat.datapartitions明细
		jdbc.setRowSets(List.of(
				List.of(positional("COL_A"), positional("COL_B")),
				List.of(positional("P1", "'2026-01-01'", "'2026-02-01'", "Y"),
						positional("P2", "'2026-02-01'", "MAXVALUE", "N"))));
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:db2://localhost:50000/SQLTOYDB");
		config.setSchema("sqltoydb");
		try (DbSession db = new DbSession(jdbc.connection(), config)) {
			TablePartition partition = new Db2Dialect(DbType.DB2).getTablePartition(db, "qs_trade");
			assertEquals("RANGE", partition.strategy());
			// 键列按序拼接并小写(与列元数据视角一致)
			assertEquals("RANGE (col_a, col_b)", partition.expression());
			// 双边界区间:low/high透传DDL就绪字面量,highinclusive='N'即ENDING EXCLUSIVE
			assertEquals(2, partition.defs().size());
			assertEquals("P1", partition.defs().get(0).getName());
			assertEquals("'2026-01-01'", partition.defs().get(0).getValue());
			assertEquals("'2026-02-01'", partition.defs().get(0).getEndValue());
			assertTrue(partition.defs().get(0).getEndInclusive());
			assertEquals("MAXVALUE", partition.defs().get(1).getEndValue());
			assertTrue(!partition.defs().get(1).getEndInclusive());
		}
		// 表名/库名按db2大写语义绑定;配置小写schema须对齐大写
		FakeJdbc.Stmt keyQuery = jdbc.statements.get(0);
		assertTrue(keyQuery.sql.contains("syscat.datapartitionexpression"), keyQuery.sql);
		assertEquals("QS_TRADE", keyQuery.params.get(1));
		assertEquals("SQLTOYDB", keyQuery.params.get(2));
		FakeJdbc.Stmt defQuery = jdbc.statements.get(1);
		assertTrue(defQuery.sql.contains("syscat.datapartitions"), defQuery.sql);
	}

	@Test
	public void tablePartitionShouldReturnNullWhenNotPartitioned() throws Exception {
		// 非分区表在syscat.datapartitionexpression落空(0行):不得误建分区信息
		FakeJdbc jdbc = new FakeJdbc("DB2/LINUXX8664", 11, null);
		jdbc.setRows(List.of());
		DataSourceModel config = new DataSourceModel();
		config.setUrl("jdbc:db2://localhost:50000/SQLTOYDB");
		try (DbSession db = new DbSession(jdbc.connection(), config)) {
			assertNull(new Db2Dialect(DbType.DB2).getTablePartition(db, "QS_STAFF"));
		}
	}

	/** 按列序号构造行(rs.getString(1)形式的定位访问) */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> positional(Object... values) {
		Map<Object, Object> row = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i++) {
			row.put(i + 1, values[i]);
		}
		return (Map<String, Object>) (Map<?, ?>) row;
	}
}
