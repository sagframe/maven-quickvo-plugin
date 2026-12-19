package org.sagacity.quickvo.metadata;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.TableMeta;

/**
 * 元数据读取同名表检测单测:未配置schema/catalog时跨schema同名表会导致列提取
 * 按连接默认schema解析查错表、产物按包名+类名落盘互相覆盖,须显式报错拦截
 */
public class MetadataReaderTest {

	@Test
	public void duplicateTableNamesShouldFail() {
		List<TableMeta> tables = new ArrayList<>();
		tables.add(meta("CHILD_C"));
		tables.add(meta("STAFF"));
		tables.add(meta("CHILD_C"));
		SQLException error = assertThrows(SQLException.class, () -> MetadataReader.checkDuplicateTables(tables));
		// 报错须指明表名与配置指引
		assertTrue(error.getMessage().contains("CHILD_C"), error.getMessage());
		assertTrue(error.getMessage().contains("schema"), error.getMessage());
	}

	@Test
	public void caseOnlyDuplicateTableNamesShouldFail() {
		// 类名派生会把FOO/foo都折叠成Foo:仅大小写不同的表同样要拦截,否则产物互相覆盖
		List<TableMeta> tables = new ArrayList<>();
		tables.add(meta("FOO"));
		tables.add(meta("foo"));
		assertThrows(SQLException.class, () -> MetadataReader.checkDuplicateTables(tables));
	}

	@Test
	public void uniqueTableNamesShouldPass() {
		List<TableMeta> tables = new ArrayList<>();
		tables.add(meta("STAFF"));
		tables.add(meta("STAFF_LOG"));
		tables.add(meta("V_STAFF"));
		assertDoesNotThrow(() -> MetadataReader.checkDuplicateTables(tables));
	}

	@Test
	public void emptyTableListShouldPass() {
		assertDoesNotThrow(() -> MetadataReader.checkDuplicateTables(new ArrayList<>()));
	}

	private static TableMeta meta(String tableName) {
		TableMeta tableMeta = new TableMeta();
		tableMeta.setTableName(tableName);
		tableMeta.setTableType("TABLE");
		return tableMeta;
	}
}
