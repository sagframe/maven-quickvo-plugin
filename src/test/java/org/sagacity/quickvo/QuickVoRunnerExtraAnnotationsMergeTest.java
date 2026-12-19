package org.sagacity.quickvo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * extra-annotations多条table配置命中同一张表的合并端到端单测(H2内存库,不依赖外部数据库):
 * 字段注解按条合并(不同名保留、同名以后配置为准)的同时,配置文本的折行与注释行必须原样进入产物;
 * 重生成时对已拼装注解再拆分去重,产物须保持不变(缩进不累加、注释不丢)
 */
public class QuickVoRunnerExtraAnnotationsMergeTest {

	// 不用@TempDir:QuickVoContext会在目录内打开quickvo.log的FileHandler,Windows下文件被锁导致清理失败
	private static Path newBaseDir() throws Exception {
		Path dir = Path.of(System.getProperty("user.dir"), "target", "extra-merge-" + System.nanoTime());
		Files.createDirectories(dir);
		return dir;
	}

	private static String config(String url) {
		return """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" driver="org.h2.Driver" url="%s" username="sa" password=""/>
				<tasks dist="gen" encoding="UTF-8">
				<task active="true" include="^T_MERGE_DEMO$" datasource="demo">
				<entity package="com.demo.entity" name="#{subName}"/>
				</task>
				</tasks>
				<extra-annotations>
				<table name="T_MERGE_DEMO">
				<class-annotation>@com.example.FirstMark</class-annotation>
				<field-annotation column="status">@Tenant(field = "orgId")
				@JsonIgnore
				// 状态字段不参与序列化
				@JsonFormat(shape = JsonFormat.Shape.STRING,
				        pattern = "yyyy-MM-dd")
				@JsonProperty("st")</field-annotation>
				<imports value="org.sagacity.sqltoy.config.annotation.Tenant"/>
				</table>
				<table name="T_MERGE_.*">
				<class-annotation>@com.example.SecondMark</class-annotation>
				<field-annotation column="STATUS">@JsonProperty("status")
				@Deprecated</field-annotation>
				</table>
				</extra-annotations>
				</quickvo>
				""".formatted(url);
	}

	private static String generate(Path baseDir, String configPath) throws Exception {
		return generate(baseDir, configPath, "MergeDemo.java");
	}

	private static String generate(Path baseDir, String configPath, String entitySuffix) throws Exception {
		new QuickVoRunner(new QuickVoContext(baseDir, configPath)).run();
		try (Stream<Path> files = Files.walk(baseDir.resolve("gen"))) {
			Path entity = files.filter(p -> p.getFileName().toString().startsWith("Abstract")
					&& p.getFileName().toString().endsWith(entitySuffix)).findFirst()
					.orElseThrow(() -> new AssertionError("未生成实体基类Abstract*" + entitySuffix));
			return Files.readString(entity, StandardCharsets.UTF_8);
		}
	}

	/** status字段的注解区:首个配置注解到字段声明之间的非空行,逐行trim */
	private static List<String> statusAnnotationLines(String content) {
		int from = content.indexOf("@Tenant(field = \"orgId\")");
		int to = content.indexOf("status;", from);
		assertTrue(from >= 0 && to > from, content);
		List<String> lines = new ArrayList<>();
		for (String line : content.substring(from, to).split("\\r\\n|\\n")) {
			if (!line.trim().isEmpty()) {
				lines.add(line.trim());
			}
		}
		return lines;
	}

	@Test
	public void mergedFieldAnnotationsShouldKeepConfigTextAndStayStableOnRegeneration() throws Exception {
		String url = "jdbc:h2:mem:extra_merge_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("create table T_MERGE_DEMO (ID varchar(10) not null primary key, STATUS varchar(10))");
		}
		Path baseDir = newBaseDir();
		String configPath = baseDir.resolve("quickvo.xml").toString();
		Files.writeString(Path.of(configPath), config(url));
		String first = generate(baseDir, configPath);
		// 两条table配置同时命中:类注解累加,不同名各留一条
		assertTrue(first.contains("@com.example.FirstMark"), first);
		assertTrue(first.contains("@com.example.SecondMark"), first);
		// 字段注解:不同名保留、同名(@JsonProperty)以后配置为准;折行与注释行原样进入产物
		List<String> block = statusAnnotationLines(first);
		assertEquals(List.of("@Tenant(field = \"orgId\")", "@JsonIgnore", "// 状态字段不参与序列化",
				"@JsonFormat(shape = JsonFormat.Shape.STRING,", "pattern = \"yyyy-MM-dd\")",
				"@JsonProperty(\"status\")", "@Deprecated"), block.subList(0, 7), block.toString());
		assertFalse(first.contains("@JsonProperty(\"st\")"), first);
		// 重生成:旧文件注解继承与配置去重后产物不变(对已拼装注解再拆分不累加缩进、不丢注释)
		assertEquals(first, generate(baseDir, configPath));
	}

	@Test
	public void classAnnotationBundleShouldDedupPerAnnotationNotPerElement() throws Exception {
		// 一个class-annotation元素写多条注解时,去重须按条而非按整个元素文本:
		// 否则后一条配置的同名注解无法命中前一条捆绑元素,产物重复输出同名注解(不可重复注解编译失败);
		// 继承路径同理:旧文件白名单注解已含在配置捆绑元素内时不得再追加一份
		String url = "jdbc:h2:mem:extra_cls_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("create table T_CLS_DEMO (ID varchar(10) not null primary key, STATUS varchar(10))");
		}
		Path baseDir = newBaseDir();
		String configPath = baseDir.resolve("quickvo.xml").toString();
		Files.writeString(Path.of(configPath), """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" driver="org.h2.Driver" url="%s" username="sa" password=""/>
				<tasks dist="gen" encoding="UTF-8">
				<task active="true" include="^T_CLS_DEMO$" datasource="demo">
				<entity package="com.demo.entity" name="#{subName}"/>
				</task>
				</tasks>
				<extra-annotations>
				<table name="T_CLS_DEMO">
				<class-annotation>@com.example.FirstMark
				@org.sagacity.sqltoy.config.annotation.Tenant(field = "orgId")</class-annotation>
				<imports value="org.sagacity.sqltoy.config.annotation.Tenant"/>
				</table>
				<table name="T_CLS_.*">
				<class-annotation>@com.example.FirstMark(value="x")</class-annotation>
				</table>
				</extra-annotations>
				</quickvo>
				""".formatted(url));
		String first = generate(baseDir, configPath, "ClsDemo.java");
		// 同名@FirstMark以后配置为准且仅一份;捆绑的另一条@Tenant保留
		assertEquals(1, first.split("@com\\.example\\.FirstMark", -1).length - 1, first);
		assertTrue(first.contains("@com.example.FirstMark(value=\"x\")"), first);
		assertEquals(1, first.split("Tenant\\(field", -1).length - 1, first);
		// 重生成:旧文件继承的@Tenant与配置捆绑元素内的@Tenant按条去重,不得重复
		String second = generate(baseDir, configPath, "ClsDemo.java");
		assertEquals(1, second.split("Tenant\\(field", -1).length - 1, second);
		assertEquals(first, second);
	}

	@Test
	public void classAnnotationDedupShouldIgnoreTrailingComments() throws Exception {
		// splitAnnotations把注解后的注释归入该条原文;取简单名时必须只取注解类型标识符,
		// 否则"@FirstMark+注释"与后配置的@FirstMark(value="x")不同名,两条都会输出
		String url = "jdbc:h2:mem:extra_cls_comment_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("create table T_CLS_NOTE_DEMO (ID varchar(10) not null primary key, STATUS varchar(10))");
		}
		Path baseDir = newBaseDir();
		String configPath = baseDir.resolve("quickvo.xml").toString();
		Files.writeString(Path.of(configPath), """
				<quickvo xmlns="http://www.sagframe.com/schema/quickvo">
				<datasource name="demo" driver="org.h2.Driver" url="%s" username="sa" password=""/>
				<tasks dist="gen" encoding="UTF-8">
				<task active="true" include="^T_CLS_NOTE_DEMO$" datasource="demo">
				<entity package="com.demo.entity" name="#{subName}"/>
				</task>
				</tasks>
				<extra-annotations>
				<table name="T_CLS_NOTE_DEMO">
				<class-annotation>@com.example.FirstMark
				// 这条注释归属于上一条注解
				@org.sagacity.sqltoy.config.annotation.Tenant(field="orgId")</class-annotation>
				<imports value="org.sagacity.sqltoy.config.annotation.Tenant"/>
				</table>
				<table name="T_CLS_NOTE_.*">
				<class-annotation>@com.example.FirstMark(value="x")</class-annotation>
				</table>
				</extra-annotations>
				</quickvo>
				""".formatted(url));
		String first = generate(baseDir, configPath, "ClsNoteDemo.java");
		// 后配置覆盖旧@FirstMark,且不能连带丢掉同一条捆绑元素中的@Tenant
		assertEquals(1, first.split("@com\\.example\\.FirstMark", -1).length - 1, first);
		assertTrue(first.contains("@com.example.FirstMark(value=\"x\")"), first);
		assertEquals(1, first.split("Tenant\\(field", -1).length - 1, first);
		assertEquals(first, generate(baseDir, configPath, "ClsNoteDemo.java"));
	}
}
