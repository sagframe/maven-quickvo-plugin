package org.sagacity.quickvo.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * 级联集合setter命名回归:实体名以s结尾时字段/getter补e(addresses/getAddresses),
 * setter必须同规则,否则JavaBean属性断裂(BeanUtils拷贝/Jackson反序列化静默失效)。
 * 直接截取真实模板的getter/setter块渲染,避免构造完整QuickVO模型
 */
public class CascadeSetterNamingTest {

	private static String renderCascadeBlock(String templateFile, String refJavaName) throws Exception {
		String content = Files.readString(
				Path.of(System.getProperty("user.dir"), "src/main/resources/templates", templateFile),
				StandardCharsets.UTF_8);
		String marker = "<#if (quickVO.exportTables?exists)>";
		int start = content.lastIndexOf(marker);
		assertTrue(start > 0, () -> templateFile + " 缺少级联getter/setter块");
		int end = content.indexOf("\n</#if>", start);
		assertTrue(end > start, () -> templateFile + " 级联块未闭合");
		String block = content.substring(start, end + "\n</#if>".length());
		Map<String, Object> quickVO = Map.of("exportTables",
				List.of(Map.of("pkRefTableJavaName", refJavaName)));
		return new TemplateRenderer("UTF-8").renderAdhoc(new String[] { "quickVO" }, new Object[] { quickVO }, block);
	}

	@Test
	public void setterShouldMatchGetterForNameEndingWithS() throws Exception {
		for (String template : new String[] { "entity.ftl", "abstract-entity.ftl" }) {
			String out = renderCascadeBlock(template, "address");
			assertTrue(out.contains("getAddresses()"), () -> template + " getter应为getAddresses: " + out);
			assertTrue(out.contains("setAddresses("), () -> template + " setter应为setAddresses: " + out);
			assertFalse(out.contains("setAddresss("), () -> template + " setter复数少了e: " + out);
		}
	}

	@Test
	public void setterShouldKeepNormalPluralForOtherNames() throws Exception {
		for (String template : new String[] { "entity.ftl", "abstract-entity.ftl" }) {
			String out = renderCascadeBlock(template, "order");
			assertTrue(out.contains("getOrders()"), () -> template + ": " + out);
			assertTrue(out.contains("setOrders("), () -> template + ": " + out);
		}
	}
}