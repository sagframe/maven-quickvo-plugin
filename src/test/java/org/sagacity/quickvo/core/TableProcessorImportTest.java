package org.sagacity.quickvo.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.QuickVoContext;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.ColumnTypeMapping;
import org.sagacity.quickvo.model.ConfigModel;
import org.sagacity.quickvo.model.QuickModel;
import org.sagacity.quickvo.model.TableColumnMeta;
import org.sagacity.quickvo.render.TemplateRenderer;

/**
 * java-type/import-types的import推导:简单类型List默认补java.util.List,
 * 但显式指定了其它包的List时不得再追加(否则同名import冲突)
 */
public class TableProcessorImportTest {

	@Test
	public void simpleListShouldImportJavaUtilList() throws Exception {
		List<String> imports = process(mapping("json", "List<Float>", "java.util.List"));
		assertEquals(1, imports.stream().filter("java.util.List"::equals).count());
	}

	@Test
	public void explicitOtherListShouldNotAddJavaUtilList() throws Exception {
		// import-types指定com.foo.List时,java-type简名List不能再补java.util.List
		List<String> imports = process(mapping("json", "List", "com.foo.List"));
		assertTrue(imports.contains("com.foo.List"));
		assertFalse(imports.contains("java.util.List"));
	}

	@Test
	public void qualifiedJavaTypeShouldBeImportedOnce() throws Exception {
		List<String> imports = process(mapping("json", "java.util.List<java.lang.String>", null));
		assertTrue(imports.contains("java.util.List"));
		assertEquals(1, imports.stream().filter("java.util.List"::equals).count());
	}

	@Test
	public void qualifiedJavaTypeWithOtherListImportShouldNotConflict() throws Exception {
		// 全限定java-type与import-types同时给出不同包的List时,以显式import-types为准,避免两个同名import
		List<String> imports = process(mapping("json", "java.util.List<java.lang.String>", "com.foo.List"));
		assertTrue(imports.contains("com.foo.List"));
		assertEquals(1, imports.stream().filter(imp -> imp.endsWith(".List")).count());
	}

	@Test
	public void genericTypeArgumentsShouldAlsoBeImported() throws Exception {
		// 泛型实参里的全限定类型(如BigDecimal)此前只导入最外层List,生成List<BigDecimal>缺import无法编译
		List<String> imports = process(mapping("json", "java.util.List<java.math.BigDecimal>", null));
		assertTrue(imports.contains("java.util.List"));
		assertTrue(imports.contains("java.math.BigDecimal"));
		assertEquals(1, imports.stream().filter("java.math.BigDecimal"::equals).count());
	}

	@Test
	public void genericArgumentImportShouldRespectExplicitImportTypes() throws Exception {
		// import-types显式指定同名类型时以其为准,避免同一简单名两个import冲突
		List<String> imports = process(
				mapping("json", "java.util.List<java.math.BigDecimal>", "com.foo.BigDecimal"));
		assertTrue(imports.contains("java.util.List"));
		assertTrue(imports.contains("com.foo.BigDecimal"));
		assertFalse(imports.contains("java.math.BigDecimal"));
	}

	private List<String> process(ColumnTypeMapping mapping) throws Exception {
		QuickVoContext context = new QuickVoContext(Path.of("target"), "quickvo.xml");
		ConfigModel config = new ConfigModel();
		config.setTypeMapping(new ArrayList<>(List.of(mapping)));
		QuickModel task = new QuickModel();
		task.setEntityName("#{subName}");
		task.setEntityPackage("com.demo.entity");
		List<TableColumnMeta> cols = new ArrayList<>();
		TableColumnMeta col = new TableColumnMeta();
		col.setColName("EXT");
		col.setTypeName("json");
		col.setNullable(true);
		cols.add(col);
		List<String> imports = new ArrayList<>();
		TableProcessor.processTableCols(context, config, task, "T_IMPORT", cols, null, imports, DbType.POSTGRESQL,
				"postgresql", false, new TemplateRenderer("UTF-8"));
		return imports;
	}

	private ColumnTypeMapping mapping(String nativeType, String javaType, String importTypes) {
		ColumnTypeMapping mapping = new ColumnTypeMapping();
		mapping.putNativeTypes(new String[] { nativeType });
		mapping.setJavaType(javaType);
		int lt = javaType.indexOf('<');
		mapping.setResultType(lt > -1
				? javaType.replaceAll("(?:[A-Za-z_$][\\w$]*\\.)+([A-Za-z_$][\\w$]*)", "$1")
				: javaType.substring(javaType.lastIndexOf('.') + 1));
		mapping.setImportTypes(importTypes);
		return mapping;
	}
}
