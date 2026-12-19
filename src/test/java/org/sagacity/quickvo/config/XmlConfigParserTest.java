package org.sagacity.quickvo.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.QuickVoContext;
import org.sagacity.quickvo.config.XmlConfigParser.ParseResult;
import org.sagacity.quickvo.model.CascadeModel;
import org.sagacity.quickvo.model.ConfigModel;
import org.sagacity.quickvo.model.PrimaryKeyStrategy;
import org.sagacity.quickvo.model.QuickModel;

/**
 * quickvo.xml解析单测(无需数据库):以golden配置为样本验证task/主键策略/级联解析语义
 */
public class XmlConfigParserTest {

	private ConfigModel parseGoldenConfig(String database) throws Exception {
		Path projectDir = Path.of(System.getProperty("user.dir"));
		QuickVoContext context = new QuickVoContext(projectDir,
				projectDir.resolve("src/test/resources/golden/quickvo-" + database + ".xml").toString());
		ParseResult result = XmlConfigParser.parse(context);
		return result.config();
	}

	// 用target目录而非@TempDir:LoggerUtil会在baseDir创建quickvo.log并被FileHandler锁定,
	// Windows下@TempDir清理会因文件锁失败
	private final Path tempDir = Path.of(System.getProperty("user.dir"),
			"target", "parser-test-" + System.nanoTime());

	private ConfigModel parse(String xml) throws Exception {
		return parseResult(xml).config();
	}

	private ParseResult parseResult(String xml) throws Exception {
		Files.createDirectories(tempDir);
		Path config = tempDir.resolve("quickvo.xml");
		Files.writeString(config, xml);
		QuickVoContext context = new QuickVoContext(tempDir, config.toString());
		return XmlConfigParser.parse(context);
	}

	@Test
	public void shouldParseTasksWithAttributes() throws Exception {
		ConfigModel config = parseGoldenConfig("mysql");
		assertEquals(2, config.getTasks().size());
		QuickModel task1 = config.getTasks().get(0);
		assertEquals("(?i)^QUICKVO_DEMO_\\w+", task1.getIncludeTables());
		assertEquals("demo", task1.getDataSource());
		assertEquals("swagger-v3", task1.getApiDoc());
		assertTrue(task1.isHasEntity());
		assertTrue(task1.isHasVO());
		assertTrue(task1.isHasAbstractEntity());
		assertEquals("quickvo-test", task1.getAuthor());
		// lombok任务:entity单层+lombok链式
		QuickModel task2 = config.getTasks().get(1);
		assertTrue(task2.isEntityLombok());
		assertTrue(task2.isEntityLombokChain());
		// lombok强制关闭抽象类
		assertTrue(!task2.isHasAbstractEntity());
		assertTrue(!task2.isHasVO());
	}

	@Test
	public void shouldParsePrimaryKeyStrategiesAndCascade() throws Exception {
		ConfigModel config = parseGoldenConfig("mysql");
		List<PrimaryKeyStrategy> strategies = config.getPkGeneratorStrategy();
		assertEquals(2, strategies.size());
		assertEquals("QUICKVO_DEMO_STAFF", strategies.get(0).getName());
		assertEquals("generator", strategies.get(0).getStrategy());
		assertEquals(PrimaryKeyStrategy.class, strategies.get(0).getClass());
		List<CascadeModel> cascades = config.getCascadeConfig();
		assertEquals(1, cascades.size());
		assertEquals("QUICKVO_DEMO_STAFF_LOG", cascades.get(0).getTableName());
		assertEquals("delete", cascades.get(0).getUpdateSql());
		assertEquals("STATUS=1", cascades.get(0).getLoad());
		// golden配置显式声明了 delete="true"(其本意就是级联删除)
		assertEquals(Boolean.TRUE, cascades.get(0).getDelete());
	}

	@Test
	public void cascadeDeleteShouldStayUnsetWhenAbsent() throws Exception {
		// 未配置delete时为null:运行期跟随外键ON DELETE规则,显式true/false才覆盖
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<cascade><table name="T_CHILD" load="STATUS=1"/></cascade>
				</quickvo>
				""";
		ConfigModel config = parse(xml);
		assertEquals(1, config.getCascadeConfig().size());
		assertNull(config.getCascadeConfig().get(0).getDelete());
	}

	@Test
	public void taskWithoutEntityOrVoShouldFailFast() {
		// 任务能匹配到表却既不生成entity也不生成vo:历史行为是静默零产物+构建成功
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*" datasource="d"/></tasks>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("<entity>"));
		assertTrue(error.getMessage().contains("<vo>"));
	}

	@Test
	public void shouldParseTypeMappingWithPrecisionRange() throws Exception {
		ConfigModel config = parseGoldenConfig("mysql");
		// 默认两条(NUMBER按精度区分Integer/Long)+配置一条
		assertTrue(config.getTypeMapping().size() >= 3);
		var custom = config.getTypeMapping().get(config.getTypeMapping().size() - 1);
		assertEquals(1, custom.getPrecisionMin());
		assertEquals(8, custom.getPrecisionMax());
		assertEquals("java.math.BigDecimal".equals(custom.getJavaType()) ? "BigDecimal" : custom.getResultType(),
				custom.getResultType());
	}

	@Test
	public void dataVersionShouldParseAndMatchByNameOrRegex() throws Exception {
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				<data-version>
				<table name="sag_order" column="LAST_UPDATE"/>
				<table name="SYS_\\w+" column="DATA_VERSION" start-date="true"/>
				<table name="SYS_LOG" column="OTHER"/>
				</data-version>
				</quickvo>
				""";
		ConfigModel config = parse(xml);
		// 纯名称:字面精确匹配忽略大小写
		var byPlain = config.getDataVersion("SAG_ORDER");
		assertTrue(byPlain != null && byPlain.startDate() == false);
		// 正则元字符:按正则完整匹配
		var byRegex = config.getDataVersion("SYS_CONFIG");
		assertTrue(byRegex != null && byRegex.column().equals("DATA_VERSION") && byRegex.startDate());
		// 未命中返回null
		assertTrue(config.getDataVersion("OTHER_TABLE") == null);
	}

	@Test
	public void malformedPrecisionShouldFailFast() throws Exception {
		// 单点误写"1.8"历史行为静默解析为[1](精确等于1),必须改为显式报错
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				<type-mapping><sql-type native-types="NUMBER" precision="1.8" java-type="Integer"/></type-mapping>
				</quickvo>
				""";
		assertThrows(IllegalArgumentException.class, () -> parse(xml));
	}

	@Test
	public void openEndedRangeAndSingleValueShouldParse() throws Exception {
		// "10.."=≥10不限上限;单值=精确等于
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				<type-mapping>
				<sql-type native-types="NUMBER" precision="10.." java-type="Long"/>
				<sql-type native-types="DECIMAL" scale="2" java-type="Integer"/>
				</type-mapping>
				</quickvo>
				""";
		ConfigModel config = parse(xml);
		// 默认映射排在列表前部,自定义条目按配置顺序追加在尾部
		var mappings = config.getTypeMapping();
		var openEnded = mappings.get(mappings.size() - 2);
		var single = mappings.get(mappings.size() - 1);
		assertEquals(10, openEnded.getPrecisionMin());
		assertEquals(-1, openEnded.getPrecisionMax());
		assertEquals(2, single.getScaleMin());
		assertEquals(2, single.getScaleMax());
		// 收尾还原语言设置,避免污染同JVM的后续测试
		org.sagacity.quickvo.utils.Msg.setLanguage(null);
	}

	@Test
	public void logLanguageAttributeShouldApply() throws Exception {
		// tasks上log-language属性(2.0新增,唯一写法):强制英文,即使系统Locale为中文也生效
		String xmlEn = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks log-language="en"><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				</quickvo>
				""";
		parse(xmlEn);
		assertTrue(!org.sagacity.quickvo.utils.Msg.isChinese());
		String xmlZh = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks log-language="zh"><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				</quickvo>
				""";
		parse(xmlZh);
		assertTrue(org.sagacity.quickvo.utils.Msg.isChinese());
		org.sagacity.quickvo.utils.Msg.setLanguage(null);
	}

	/** 最小可用配置(数据源+单任务) */
	private static final String MINIMAL_XML = """
			<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
			<datasource name="demo" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
			<tasks><task active="true" include=".*" datasource="demo"><vo package="com.t"/></task></tasks>
			</quickvo>
			""";

	@Test
	public void classpathConfigShouldFallBackToProjectResources() throws Exception {
		// maven插件执行期TCCL是插件自身realm,工程的src/main/resources不在其中:
		// 默认值classpath:quickvo.xml必须回退到工程资源目录,否则不显式配置configFile的用法直接失败
		Path resources = tempDir.resolve("src/main/resources");
		Files.createDirectories(resources);
		Files.writeString(resources.resolve("quickvo-fallback-probe.xml"), MINIMAL_XML);
		QuickVoContext context = new QuickVoContext(tempDir, "classpath:quickvo-fallback-probe.xml");
		ParseResult result = XmlConfigParser.parse(context);
		assertEquals(1, result.config().getTasks().size());
		assertEquals("demo", result.config().getTasks().get(0).getDataSource());
	}

	@Test
	public void classpathConfigShouldFallBackToBaseDir() throws Exception {
		// 配置文件放在执行根路径(常见于项目根下直接执行mvn quickvo:quickvo)
		Files.createDirectories(tempDir);
		Files.writeString(tempDir.resolve("quickvo-root-probe.xml"), MINIMAL_XML);
		QuickVoContext context = new QuickVoContext(tempDir, "classpath:quickvo-root-probe.xml");
		assertEquals(1, XmlConfigParser.parse(context).config().getTasks().size());
	}

	@Test
	public void doctypeShouldBeRejected() {
		// XXE加固:配置文件携带DOCTYPE/实体声明应被直接拒绝,而非尝试解析外部实体
		String xml = """
				<!DOCTYPE quickvo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*" datasource="demo"><entity package="p"/></task></tasks>
				</quickvo>
				""";
		assertThrows(Exception.class, () -> parse(xml));
	}

	@Test
	public void invalidTableRegexShouldFailWithGuidance() {
		// 通配符风格"*_LOG"不是合法正则:应在解析期报错并给出写法指引,而非提取表时裸PatternSyntaxException
		IllegalArgumentException excludeError = assertThrows(IllegalArgumentException.class,
				() -> parse(taskXml(" include=\".*\" exclude=\"*_LOG\"")));
		assertTrue(excludeError.getMessage().contains(".*_LOG"), excludeError.getMessage());
		assertTrue(excludeError.getMessage().contains("exclude"), excludeError.getMessage());
		IllegalArgumentException includeError = assertThrows(IllegalArgumentException.class,
				() -> parse(taskXml(" include=\"(STAFF\"")));
		assertTrue(includeError.getMessage().contains("include"), includeError.getMessage());
	}

	private String taskXml(String taskAttrs) {
		return """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" datasource="demo"%s><entity package="p"/></task></tasks>
				</quickvo>
				""".formatted(taskAttrs);
	}

	@Test
	public void invalidPrimaryKeyTableRegexShouldFailFast() {
		// primary-key/table@name通配写法应在解析期报错,而非提取表时裸PatternSyntaxException
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<primary-key><table name="*_LOG" generator="default"/></primary-key>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("primary-key/table@name"), error.getMessage());
	}

	@Test
	public void invalidDataVersionTableRegexShouldFailFast() {
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<data-version><table name="(SYS" column="DATA_VERSION"/></data-version>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("data-version/table@name"), error.getMessage());
	}

	@Test
	public void sqlTypeMissingNativeTypesShouldFailFast() {
		// native-types缺失会落成空串键永不命中,应解析期报错
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<type-mapping><sql-type java-type="Integer"/></type-mapping>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("native-types"), error.getMessage());
	}

	@Test
	public void sqlTypeMissingJavaTypeShouldFailFast() {
		// java-type缺失会生成空类型字段无法编译,应解析期报错
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<type-mapping><sql-type native-types="NUMBER"/></type-mapping>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("java-type"), error.getMessage());
	}

	@Test
	public void placeholdersShouldApplyToTaskAndDatasourceNames() throws Exception {
		// L13:author/datasource/api-doc/fields-rid-prefix与<datasource name>此前不走${}解析,
		// 导致<task author="${proj.author}">原样输出到生成物、任务与数据源注册名对不上
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<property name="proj.author" value="zhongxuchen"/>
				<property name="proj.ds" value="demo"/>
				<property name="proj.doc" value="v3"/>
				<property name="proj.prefix" value="F_"/>
				<property name="proj.pkg" value="com.probe.entity"/>
				<datasource name="${proj.ds}" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*" datasource="${proj.ds}" author="${proj.author}"
				      api-doc="${proj.doc}" fields-rid-prefix="${proj.prefix}">
				<entity package="${proj.pkg}"/>
				</task></tasks>
				</quickvo>
				""";
		ParseResult result = parseResult(xml);
		QuickModel task = result.config().getTasks().get(0);
		assertEquals("zhongxuchen", task.getAuthor());
		assertEquals("demo", task.getDataSource());
		// api-doc别名归一位于占位符解析之后,同样生效
		assertEquals("swagger-v3", task.getApiDoc());
		// fields-rid-prefix按列比较惯例小写化
		assertEquals("f_", task.getFieldRidPrefix());
		assertEquals("com.probe.entity", task.getEntityPackage());
		// 数据源注册名与任务引用名同步解析
		assertTrue(result.dataSources().contains("demo"));
		assertTrue(!result.dataSources().contains("${proj.ds}"));
	}

	@Test
	public void logLanguageResetsToAutoWhenAbsent() throws Exception {
		// 未配置时重置为自动检测(清除同JVM前一用例的遗留覆盖)
		String xmlNone = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t" substr="T_"/></task></tasks>
				</quickvo>
				""";
		parse(xmlNone);
		assertEquals("zh".equalsIgnoreCase(java.util.Locale.getDefault().getLanguage()),
				org.sagacity.quickvo.utils.Msg.isChinese());
		org.sagacity.quickvo.utils.Msg.setLanguage(null);
	}

	@Test
	public void xsdBooleanLiteralOneShouldNotSilentlyDisableTask() throws Exception {
		// xsd:boolean允许1/0;历史实现Boolean.parseBoolean("1")=false,
		// 会让active="1"的任务被静默丢弃并"构建成功零产物"
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks include-partition="1" fail-on-empty="1">
				<task active="1" include=".*" datasource="d">
				<entity package="com.t" has-abstract="1" lombok="0"/>
				</task></tasks>
				</quickvo>
				""";
		ParseResult result = parseResult(xml);
		assertEquals(1, result.config().getTasks().size());
		QuickModel task = result.config().getTasks().get(0);
		assertTrue(task.isHasAbstractEntity());
		assertTrue(!task.isEntityLombok());
		// 任务/数据源名仍按占位符解析逻辑工作
		assertEquals("d", task.getDataSource());
	}

	@Test
	public void booleanOneShouldParseForSwitchAttributes() throws Exception {
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks include-partition="1" fail-on-empty="1">
				<task active="1" include=".*" datasource="d"><entity package="com.t"/></task>
				</tasks>
				<primary-key><table name="T" generator="default" force="1"/></primary-key>
				<cascade><table name="T_CHILD" delete="1"/></cascade>
				<data-version><table name="T" column="VER" start-date="1"/></data-version>
				</quickvo>
				""";
		Path configPath = tempDir.resolve("quickvo.xml");
		Files.createDirectories(tempDir);
		Files.writeString(configPath, xml);
		QuickVoContext context = new QuickVoContext(tempDir, configPath.toString());
		ConfigModel config = XmlConfigParser.parse(context).config();
		// 属性形式(优先于property元素)的布尔值同样支持1/0
		assertTrue(context.getProperties().boolValue("include.partition", false));
		assertTrue(context.getProperties().boolValue("fail-on-empty", false));
		assertTrue(config.getPkGeneratorStrategy().get(0).isForce());
		assertEquals(Boolean.TRUE, config.getCascadeConfig().get(0).getDelete());
		assertTrue(config.getDataVersion("T").startDate());
	}

	@Test
	public void activeZeroShouldDisableTask() throws Exception {
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="0" include=".*"><vo package="com.t"/></task></tasks>
				</quickvo>
				""";
		// 全部失效时parse返回空配置,由Runner按"无可执行任务"处理
		assertNull(parse(xml));
	}

	@Test
	public void duplicateDatasourceNameShouldFailFast() {
		// 同名数据源静默后者覆盖前者会连到"另一个"库,极难排查
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" url="jdbc:h2:mem:a" driver="org.h2.Driver" username="sa" password=""/>
				<datasource name="demo" url="jdbc:h2:mem:b" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				</quickvo>
				""";
		Exception error = assertThrows(Exception.class, () -> parse(xml));
		assertTrue(error.getMessage().contains("demo"), error.getMessage());
	}

	@Test
	public void emptyClasspathConfigShouldFailWithClearMessage() {
		QuickVoContext context = new QuickVoContext(tempDir, "classpath:");
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> XmlConfigParser.parse(context));
		assertTrue(error.getMessage().toLowerCase(java.util.Locale.ROOT).contains("classpath"), error.getMessage());
	}

	@Test
	public void invalidAbstractPathShouldFailFast() {
		// abstract-path会拼进package声明与import:非法包名/空值必须解析期报错
		String bad = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks abstract-path="base-entity.x"><task active="true" include=".*"><entity package="com.t"/></task></tasks>
				</quickvo>
				""";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(bad));
		assertTrue(error.getMessage().contains("abstract-path"), error.getMessage());
		String empty = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks abstract-path=""><task active="true" include=".*"><entity package="com.t"/></task></tasks>
				</quickvo>
				""";
		assertThrows(IllegalArgumentException.class, () -> parse(empty));
	}

	@Test
	public void fullyQualifiedGenericJavaTypeShouldProduceUsableResultType() throws Exception {
		// java.util.List<java.lang.String>此前被截成"String>",同时产出非法import
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<type-mapping><sql-type native-types="JSONB" java-type="java.util.List&lt;java.lang.String&gt;"/></type-mapping>
				</quickvo>
				""";
		ConfigModel config = parse(xml);
		var mapping = config.getTypeMapping().get(config.getTypeMapping().size() - 1);
		assertEquals("List<String>", mapping.getResultType());
		assertEquals("java.util.List<java.lang.String>", mapping.getJavaType());
	}

	@Test
	public void blankIncludeShouldFailLikeMissing() throws Exception {
		// 空串/纯空白会拼成"(?i)"按find语义命中所有表,与漏配include同样风险,须同样报错
		for (String blank : new String[] { "", "   " }) {
			String xml = """
					<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
					<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
					<tasks><task active="true" include="__BLANK__"><vo package="com.t"/></task></tasks>
					</quickvo>
					""".replace("__BLANK__", blank);
			assertThrows(IllegalArgumentException.class, () -> parse(xml));
		}
	}

	@Test
	public void apiDocImportStripShouldAnchorAtPrefix() throws Exception {
		// import剔除须锚定行首:find语义+substring(6)硬编码偏移会把"import"不在行首的条目错切
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks><task active="true" include=".*"><vo package="com.t"/></task></tasks>
				<api-doc><imports value="import com.x.Y;com.x.Z;x import y"/></api-doc>
				</quickvo>
				""";
		ConfigModel config = parse(xml);
		assertArrayEquals(new String[] { "com.x.Y", "com.x.Z", "x import y" }, config.getDocApiImports());
	}

	@Test
	public void emptyExcludeAndPlaceholderTaskSwitchesShouldWork() throws Exception {
		// exclude为空(含占位符解析为空)应等同未配置:空正则按find语义会排除全部表
		// tasks上的布尔开关与dist等属性一致,也应支持${}占位符
		String xml = """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<property name="switch.off" value="false"/>
				<property name="empty.exclude" value=""/>
				<datasource name="d" url="jdbc:h2:mem:t" driver="org.h2.Driver" username="sa" password=""/>
				<tasks include-partition="${switch.off}" fail-on-empty="${switch.off}">
				<task active="true" include=".*" exclude="${empty.exclude}" datasource="d">
				<entity package="com.t"/></task></tasks>
				</quickvo>
				""";
		Path configPath = tempDir.resolve("quickvo.xml");
		Files.createDirectories(tempDir);
		Files.writeString(configPath, xml);
		QuickVoContext context = new QuickVoContext(tempDir, configPath.toString());
		ConfigModel config = XmlConfigParser.parse(context).config();
		QuickModel task = config.getTasks().get(0);
		assertEquals("(?i).*", task.getIncludeTables());
		assertNull(task.getExcludeTables());
		assertEquals("false", context.getProperties().getKeyValue("include.partition"));
		assertEquals(false, context.getProperties().boolValue("include.partition", true));
		assertEquals(false, context.getProperties().boolValue("fail-on-empty", true));
	}
}
