package org.sagacity.quickvo.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.QuickVoContext;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.ConfigModel;
import org.sagacity.quickvo.model.QuickColMeta;
import org.sagacity.quickvo.model.QuickModel;
import org.sagacity.quickvo.model.TableColumnMeta;
import org.sagacity.quickvo.render.TemplateRenderer;

/**
 * 重复列回归:同名/大小写不同的重复列必须只保留一列(错误仍汇总令构建失败),
 * 否则会把同名Java字段写进已有实体(产物无法编译且覆盖正确文件)
 */
public class TableProcessorDuplicateColumnTest {

	@Test
	public void duplicateColumnShouldBeSkippedButReported() throws Exception {
		QuickVoContext context = new QuickVoContext(Path.of("target"), "quickvo.xml");
		ConfigModel config = new ConfigModel();
		config.setTypeMapping(new ArrayList<>());
		QuickModel task = new QuickModel();
		task.setEntityName("#{subName}");
		task.setEntityPackage("com.demo.entity");
		List<TableColumnMeta> cols = new ArrayList<>();
		cols.add(column("ID"));
		cols.add(column("id"));
		List<QuickColMeta> result = TableProcessor.processTableCols(context, config, task, "T_DUP", cols, null,
				new ArrayList<>(), DbType.POSTGRESQL, "postgresql", false, new TemplateRenderer("UTF-8"));
		assertEquals(1, result.size(), "重复列不得同时参与生成");
		assertEquals("ID", result.get(0).getColName());
		assertTrue(context.hasErrors());
		assertTrue(context.getErrors().get(0).contains("T_DUP"));
		// 去重后字段名不再重复,字段名校验不应再报第二条错误
		TableProcessor.validateJavaFieldNames(context, "T_DUP", result);
		assertEquals(1, context.getErrors().size(), () -> String.join("\n", context.getErrors()));
	}

	private static TableColumnMeta column(String name) {
		TableColumnMeta col = new TableColumnMeta();
		col.setColName(name);
		col.setTypeName("varchar");
		col.setPrecision(32);
		col.setLength(32);
		col.setScale(0);
		col.setNullable(true);
		return col;
	}
}
