package org.sagacity.quickvo.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * ${}占位符解析单测:属性值展开与定义顺序无关(前向引用/嵌套链均正确解析),
 * 未命中的占位符保留字面量(历史实现在put时即解析,前向引用永不展开)
 */
public class PropertyResolverTest {

	@Test
	public void forwardReferenceShouldResolve() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("project.name", "${project.prefix}-demo", "project.prefix", "quickvo"));
		assertEquals("quickvo-demo", resolver.replace("${project.name}"));
	}

	@Test
	public void chainedPlaceholdersShouldResolve() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("a", "${b}", "b", "${c}", "c", "x"));
		assertEquals("x", resolver.replace("${a}"));
	}

	@Test
	public void unknownPlaceholderShouldKeepLiteral() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("a", "1"));
		assertEquals("${undefined}", resolver.replace("${undefined}"));
		assertEquals("1/${undefined}", resolver.replace("${a}/${undefined}"));
	}

	@Test
	public void circularReferenceShouldNotLoopForever() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("a", "${b}", "b", "${a}"));
		// 循环引用有限轮次后停止,保留字面量
		assertEquals("${a}", resolver.replace("${b}"));
	}

	@Test
	public void circularReferenceShouldWarn() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "a", "${b}", "b", "${a}");
		assertTrue(!warnings.isEmpty(), "循环引用必须在收敛分支也告警");
		assertTrue(warnings.stream().anyMatch(w -> w.contains("a")), warnings.toString());
	}

	@Test
	public void undefinedPlaceholderShouldWarn() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "c", "${missing}");
		assertEquals("${missing}", resolver.getKeyValue("c"));
		assertTrue(warnings.stream().anyMatch(w -> w.contains("c")), warnings.toString());
	}

	@Test
	public void selfReferenceShouldWarnWithoutInflation() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "x", "v${x}");
		assertTrue(!warnings.isEmpty(), "自引用膨胀必须告警");
		// 不能把值迭代膨胀成上千字符,保留首次解析前的字面量
		assertEquals("v${x}", resolver.getKeyValue("x"));
	}

	@Test
	public void crossReferenceGrowthShouldRollbackToOriginalValue() throws Exception {
		// 交叉增长环(a=${b},b=v${a}):膨胀键b替换后含${a}不含${b},绕过自引用冻结逐轮翻倍,
		// 历史实现10轮内把b污染成上千字符垃圾;必须回滚用户原文并告警
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "a", "${b}", "b", "v${a}");
		assertEquals("v${a}", resolver.getKeyValue("b"));
		assertTrue(warnings.stream().anyMatch(w -> w.contains("b")), warnings.toString());
	}

	@Test
	public void lengthCapFrozenKeyShouldRollbackToOriginalValue() throws Exception {
		// 交叉增长环触发64K长度上限冻结:冻结发生在"上一轮膨胀值"上(数十KB垃圾),
		// 冻结键不参与"最后一轮变更"回滚,历史实现会把垃圾中间态留在配置里
		String seed = "y".repeat(100);
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "a", "${b}", "b", seed + "${a}");
		assertEquals(seed + "${a}", resolver.getKeyValue("b"));
		assertTrue(warnings.stream().anyMatch(w -> w.contains("b")), warnings.toString());
	}

	@Test
	public void deepChainedPlaceholdersShouldResolveWithinRoundBudget() throws Exception {
		// 10层嵌套链在轮次预算内完全收敛:不得被"未收敛回滚"误伤
		String[] pairs = new String[20];
		for (int i = 0; i < 9; i++) {
			pairs[2 * i] = "k" + i;
			pairs[2 * i + 1] = "${k" + (i + 1) + "}";
		}
		pairs[18] = "k9";
		pairs[19] = "x";
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, pairs);
		assertEquals("x", resolver.getKeyValue("k0"));
		assertTrue(warnings.isEmpty(), warnings.toString());
	}

	@Test
	public void chainedExpansionShouldNotWarn() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		List<String> warnings = loadAndCaptureWarnings(resolver, "a", "${b}${b}", "b", "x${c}", "c", "y");
		assertEquals("xyxy", resolver.getKeyValue("a"));
		assertTrue(warnings.isEmpty(), warnings.toString());
	}

	/** 加载属性并捕获sagacity.quickvo logger的WARNING记录(不影响其它用例的全局日志设置) */
	private static List<String> loadAndCaptureWarnings(PropertyResolver resolver, String... pairs) throws Exception {
		Logger logger = Logger.getLogger("sagacity.quickvo");
		Level oldLevel = logger.getLevel();
		List<String> warnings = new ArrayList<>();
		Handler handler = new Handler() {
			@Override
			public void publish(LogRecord record) {
				if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
					warnings.add(record.getMessage());
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		logger.setLevel(Level.ALL);
		logger.addHandler(handler);
		try {
			resolver.loadProperties(props(pairs));
		} finally {
			logger.removeHandler(handler);
			logger.setLevel(oldLevel);
		}
		return warnings;
	}

	@Test
	public void globaIdentityShouldStillReplace() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("instance", "node-##{globa.identity}"));
		String guid = System.getProperty("globa.identity");
		assertEquals("node-" + (guid == null ? "" : guid), resolver.replace("${instance}"));
	}

	@Test
	public void getPropertyValueShouldReturnNullWhenAbsent() throws Exception {
		// 未配置时返回null:生成物头注释据此省略@project/@version行,
		// 历史实现返回key本身,产物里留下"@version project.version"字面量
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("project.version", "1.0.0"));
		assertEquals("1.0.0", resolver.getPropertyValue("project.version"));
		assertEquals("1.0.0", resolver.getPropertyValue("${project.version}"));
		assertNull(resolver.getPropertyValue("project.name"));
		assertNull(resolver.getPropertyValue("${project.name}"));
	}

	@Test
	public void getPropertyValueShouldFallBackToSystemProperty() throws Exception {
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("a", "1"));
		System.setProperty("quickvo.test.sysprop", "from-system");
		try {
			assertEquals("from-system", resolver.getPropertyValue("quickvo.test.sysprop"));
			// 已配置的key优先于系统属性
			assertEquals("1", resolver.getPropertyValue("a"));
		} finally {
			System.clearProperty("quickvo.test.sysprop");
		}
	}

	@Test
	public void boolValueShouldSupportOneAndRejectInvalidValues() throws Exception {
		// 1/0 与 yes/no 等写法必须与true/false等价;非法值报配置错误而非静默false
		PropertyResolver resolver = new PropertyResolver(null);
		resolver.loadProperties(props("a", "1", "b", "0", "c", "yes", "d", "off", "bad", "ture"));
		assertEquals(true, resolver.boolValue("a", false));
		assertEquals(false, resolver.boolValue("b", true));
		assertEquals(true, resolver.boolValue("c", false));
		assertEquals(false, resolver.boolValue("d", true));
		// 未配置返回默认值
		assertEquals(true, resolver.boolValue("absent", true));
		assertThrows(IllegalArgumentException.class, () -> resolver.boolValue("bad", true));
	}

	/** 内存DOM构造property元素列表 */
	private static NodeList props(String... nameValuePairs) throws Exception {
		Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		Element root = doc.createElement("properties");
		doc.appendChild(root);
		for (int i = 0; i < nameValuePairs.length; i += 2) {
			Element property = doc.createElement("property");
			property.setAttribute("name", nameValuePairs[i]);
			property.setAttribute("value", nameValuePairs[i + 1]);
			root.appendChild(property);
		}
		return root.getElementsByTagName("property");
	}

	@Test
	public void utf8BomShouldNotCorruptFirstKey() throws Exception {
		// Windows记事本"UTF-8 with BOM"保存的properties:Properties.load(Reader)不剥U+FEFF,
		// 首个key会带上BOM前缀静默失效
		java.nio.file.Path dir = java.nio.file.Path.of(System.getProperty("user.dir"), "target",
				"bom-test-" + System.nanoTime());
		java.nio.file.Files.createDirectories(dir);
		java.nio.file.Path file = dir.resolve("db.properties");
		java.nio.file.Files.writeString(file, "\uFEFFdb.url=jdbc:h2:mem:bom\ndb.user=sa\n",
				java.nio.charset.StandardCharsets.UTF_8);
		Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		Element property = doc.createElement("property");
		property.setAttribute("file", file.toString());
		doc.appendChild(property);
		PropertyResolver resolver = new PropertyResolver(dir);
		resolver.loadProperties(doc.getElementsByTagName("property"));
		assertEquals("jdbc:h2:mem:bom", resolver.replace("${db.url}"));
		assertEquals("sa", resolver.replace("${db.user}"));
	}
}
