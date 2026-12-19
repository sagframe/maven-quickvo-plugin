package org.sagacity.quickvo.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.QuickVoContext;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.ColumnTypeMapping;
import org.sagacity.quickvo.model.ConfigModel;
import org.sagacity.quickvo.model.QuickColMeta;
import org.sagacity.quickvo.model.QuickModel;
import org.sagacity.quickvo.model.TableColumnMeta;
import org.sagacity.quickvo.render.TemplateRenderer;

/**
 * 自定义type-mapping的native-types匹配口径:基础类型名匹配所有同基础类型列;
 * 带UNSIGNED限定的原始名只能匹配同原始类型,不能因为归一化扩散到有符号列;
 * jdbc-type校验:模板特判的INT别名放行,非法名称兜底Types.OTHER。
 */
public class TableProcessorCustomTypeMappingTest {

	@Test
	public void unsignedRawTypeMappingShouldNotLeakToSignedColumns() throws Exception {
		ColumnTypeMapping unsignedToLong = mapping("INT UNSIGNED", "Long");
		assertEquals("Long", process(unsignedToLong, "INT UNSIGNED").getResultType());
		assertEquals("Integer", process(unsignedToLong, "INT").getResultType(), "有符号INT不得命中INT UNSIGNED专用映射");

		ColumnTypeMapping baseToLong = mapping("INT", "Long");
		assertEquals("Long", process(baseToLong, "INT").getResultType());
		assertEquals("Long", process(baseToLong, "INT UNSIGNED").getResultType(), "基础类型名应继续匹配unsigned列");
	}

	@Test
	public void intJdbcTypeAliasShouldBeKeptWhileUnknownStillFallsBack() throws Exception {
		// 模板把INT特判渲染为JdbcTypes.INTEGER:自定义jdbc-type="INT"合法,校验不得兜底成Types.OTHER
		ColumnTypeMapping intAlias = mapping("INT", "Integer");
		intAlias.setJdbcType("INT");
		assertEquals("INT", process(intAlias, "INT").getDataType());
		// 真正非法的名称仍须兜底Types.OTHER,避免产物拼出无法解析的JdbcTypes常量
		ColumnTypeMapping weird = mapping("INT", "Integer");
		weird.setJdbcType("WEIRD_TYPE");
		assertEquals(String.valueOf(java.sql.Types.OTHER), process(weird, "INT").getDataType());
	}

	private QuickColMeta process(ColumnTypeMapping mapping, String typeName) throws Exception {
		QuickVoContext context = new QuickVoContext(Path.of("target"), "quickvo.xml");
		ConfigModel config = new ConfigModel();
		config.setTypeMapping(new ArrayList<>(List.of(mapping)));
		QuickModel task = new QuickModel();
		task.setEntityName("#{subName}");
		task.setEntityPackage("com.demo.entity");
		TableColumnMeta column = new TableColumnMeta();
		column.setColName("VALUE");
		column.setTypeName(typeName);
		column.setNullable(true);
		List<TableColumnMeta> columns = new ArrayList<>();
		columns.add(column);
		List<String> imports = new ArrayList<>();
		return TableProcessor.processTableCols(context, config, task, "T_RAW_TYPE", columns, null, imports,
				DbType.MYSQL, "mysql", false, new TemplateRenderer("UTF-8")).get(0);
	}

	private ColumnTypeMapping mapping(String nativeType, String javaType) {
		ColumnTypeMapping mapping = new ColumnTypeMapping();
		mapping.putNativeTypes(new String[] { nativeType });
		mapping.setJavaType(javaType);
		mapping.setResultType(javaType);
		return mapping;
	}
}
