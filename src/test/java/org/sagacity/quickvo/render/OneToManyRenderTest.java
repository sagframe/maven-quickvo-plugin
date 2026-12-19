package org.sagacity.quickvo.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * @OneToMany delete渲染回归:数据库外键推导出的false不输出(保持历史格式),
 * 显式配置/继承的false必须输出delete=false,否则下次重生成会把手工调优误当成未配置而被外键推导覆盖。
 */
public class OneToManyRenderTest {

	private static String renderOneToManyLine(String templateFile, Map<String, Object> exportTable) throws Exception {
		String content = Files.readString(
				Path.of(System.getProperty("user.dir"), "src/main/resources/templates", templateFile),
				StandardCharsets.UTF_8);
		String line = null;
		for (String candidate : content.split("\\r?\\n")) {
			if (candidate.contains("@OneToMany(fields=")) {
				line = candidate.trim();
				break;
			}
		}
		assertNotNull(line, () -> templateFile + " 缺少@OneToMany注解行");
		Map<String, Object> quickVO = Map.of("exportTables", List.of(exportTable));
		String loop = "<#list quickVO.exportTables as exportTable>" + line + "</#list>";
		return new TemplateRenderer("UTF-8").renderAdhoc(new String[] { "quickVO" }, new Object[] { quickVO }, loop);
	}

	private static Map<String, Object> exportTable(int deleteRule, boolean explicit) {
		Map<String, Object> exportTable = new HashMap<>();
		exportTable.put("pkColJavaName", "\"customerId\"");
		exportTable.put("pkRefColJavaName", "\"customerId\"");
		exportTable.put("deleteRule", deleteRule);
		exportTable.put("deleteRuleExplicit", explicit);
		return exportTable;
	}

	@Test
	public void explicitDeleteFalseShouldBeWrittenSoNextRunCanCarryItOver() throws Exception {
		for (String template : new String[] { "entity.ftl", "abstract-entity.ftl", "entity-lombok.ftl" }) {
			String rendered = renderOneToManyLine(template, exportTable(0, true));
			assertTrue(rendered.contains(",delete=false"), () -> template + ": " + rendered);
			// 仅外键推导出的false不输出,保持既有golden产物格式
			String derivedFalse = renderOneToManyLine(template, exportTable(0, false));
			assertFalse(derivedFalse.contains("delete="), () -> template + ": " + derivedFalse);
			String explicitTrue = renderOneToManyLine(template, exportTable(1, true));
			assertTrue(explicitTrue.contains(",delete=true"), () -> template + ": " + explicitTrue);
			assertFalse(explicitTrue.contains("delete=false"), () -> template + ": " + explicitTrue);
		}
	}
}
