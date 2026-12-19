package org.sagacity.quickvo.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.ChangeModel;
import org.sagacity.quickvo.render.TemplateRenderer;
import org.sagacity.quickvo.utils.LoggerUtil;

/**
 * 生成类文件写出单测:自动生成区合并语义(保护区外用户代码)
 */
public class ClassFileWriterTest {

	private final ClassFileWriter writer = new ClassFileWriter(new TemplateRenderer("UTF-8"),
			LoggerUtil.getLogger(Path.of("target")));

	@Test
	public void mergeRegionShouldReplaceOnlyGeneratedArea() {
		String begin = ClassFileWriter.FIELDS_BEGIN;
		String end = ClassFileWriter.FIELDS_END;
		String oldContent = "public class A {\r\n" + begin + "\r\nOLD AREA\r\n" + end
				+ "\r\n// 用户手写方法\r\npublic void mine() {}\r\n}";
		String newContent = "public class A {\r\n" + begin + "\r\nNEW AREA\r\n" + end
				+ "\r\n// 用户手写方法\r\npublic void mine() {}\r\n}";
		ChangeModel result = writer.mergeRegion(newContent, oldContent, begin, end, "A.java");
		assertTrue(result.isModified());
		assertEquals("public class A {\r\n" + begin + "\r\nNEW AREA\r\n" + end
				+ "\r\n// 用户手写方法\r\npublic void mine() {}\r\n}", result.getResult());
	}

	@Test
	public void mergeRegionShouldSkipWhenRegionUnchanged() {
		String begin = ClassFileWriter.CONSTRUCTOR_BEGIN;
		String end = ClassFileWriter.CONSTRUCTOR_END;
		String content = "class B {\r\n" + begin + "\r\nSAME\r\n" + end + "\r\n}";
		// 空白差异视为未变化
		ChangeModel result = writer.mergeRegion(
				"class B {\n" + begin + "\nSAME\n" + end + "\n}", content, begin, end, "B.java");
		assertFalse(result.isModified());
	}

	@Test
	public void mergeRegionShouldKeepFileWhenMarkersMissing() {
		// 视图场景:新模板无构造器区,历史版本此处抛异常中断任务,现应保留原文件
		String oldContent = "class C {\r\n" + ClassFileWriter.CONSTRUCTOR_BEGIN + "\r\nOLD\r\n"
				+ ClassFileWriter.CONSTRUCTOR_END + "\r\n}";
		String newContent = "class C {\r\n// no markers\r\n}";
		ChangeModel result = writer.mergeRegion(newContent, oldContent, ClassFileWriter.CONSTRUCTOR_BEGIN,
				ClassFileWriter.CONSTRUCTOR_END, "C.java");
		assertFalse(result.isModified());
		// 用户误删标记:同样保留原文件并告警,不再抛异常
		ChangeModel oldBroken = writer.mergeRegion(newContent, "class C {\r\n// markers deleted\r\n}",
				ClassFileWriter.CONSTRUCTOR_BEGIN, ClassFileWriter.CONSTRUCTOR_END, "C.java");
		assertFalse(oldBroken.isModified());
	}

	@Test
	public void mergeRegionShouldBeQuietWhenBothSidesLackMarker() {
		// 视图parent重生成:旧文件(首次生成)与新模板均无构造器区标记,属预期形态——
		// 保留原文件且不应每次打"已保留原文件内容(请删除该文件)"的误导性告警
		String noMarker = "class V {\r\n// view has no constructor area\r\n}";
		ChangeModel result = writer.mergeRegion(noMarker, noMarker, ClassFileWriter.CONSTRUCTOR_BEGIN,
				ClassFileWriter.CONSTRUCTOR_END, "VParent.java");
		assertFalse(result.isModified());
		assertFalse(result.isModified() && result.getResult() != null);
	}

	@Test
	public void mergeImportsShouldReplaceManagedArea() {
		String oldContent = "package a;\r\n" + ClassFileWriter.IMPORTS_BEGIN + "\r\nimport java.math.BigDecimal;\r\n"
				+ ClassFileWriter.IMPORTS_END + "\r\nimport user.Custom;\r\nclass A {}";
		String newContent = "package a;\r\n" + ClassFileWriter.IMPORTS_BEGIN
				+ "\r\nimport java.time.LocalDate;\r\n" + ClassFileWriter.IMPORTS_END + "\r\nclass A {}";
		ChangeModel result = writer.mergeImports(newContent, oldContent, "A.java");
		// 标记区整体替换:BigDecimal移除,LocalDate进入;标记外用户import保留
		assertTrue(result.isModified());
		assertTrue(result.getResult().contains("import java.time.LocalDate;"));
		assertFalse(result.getResult().contains("java.math.BigDecimal"));
		assertTrue(result.getResult().contains("import user.Custom;"));
	}

	@Test
	public void mergeImportsShouldAppendMissingForLegacyFiles() {
		// 历史版本生成的文件无标记:只补缺失import,不动既有内容
		String oldContent = "package a;\r\nimport java.io.Serializable;\r\nimport user.Custom;\r\nclass A {}";
		String newContent = "package a;\r\n" + ClassFileWriter.IMPORTS_BEGIN
				+ "\r\nimport java.io.Serializable;\r\nimport java.math.BigDecimal;\r\n"
				+ ClassFileWriter.IMPORTS_END + "\r\nclass A {}";
		ChangeModel result = writer.mergeImports(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		assertTrue(merged.contains("import java.math.BigDecimal;"));
		assertTrue(merged.contains("import user.Custom;"));
		// 补充位置在最后一条import之后
		assertTrue(merged.indexOf("import java.math.BigDecimal;") > merged.indexOf("import user.Custom;"));
	}

	@Test
	public void mergeClassAnnotationsShouldMigrateLegacyFileWithoutMarkers() {
		// 老项目升级:旧文件无类头标记区,应按结构(类javadoc的*/到class声明)迁移,刷新数据库生成注解并补标记
		String head = "package a;\r\n" + ClassFileWriter.IMPORTS_BEGIN + "\r\nimport x.Y;\r\n"
				+ ClassFileWriter.IMPORTS_END + "\r\n/**\r\n * 类说明\r\n */\r\n";
		String tail = "public class A implements Serializable {\r\n}";
		String oldContent = head
				+ "@SqlToyEntity\r\n@Entity(tableName=\"t\")\r\n@Indexes(indexes={@Index(name=\"OLD\")})\r\n" + tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@SqlToyEntity\r\n@Entity(tableName=\"t\")\r\n@Indexes(indexes={@Index(name=\"NEW\")})\r\n"
				+ ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n" + tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		// 迁移后补上标记区,数据库生成注解被刷新(OLD→NEW),类javadoc与class声明保留
		assertTrue(merged.contains(ClassFileWriter.CLASS_ANNOTATIONS_BEGIN));
		assertTrue(merged.contains(ClassFileWriter.CLASS_ANNOTATIONS_END));
		assertTrue(merged.contains("@Index(name=\"NEW\")"));
		assertFalse(merged.contains("@Index(name=\"OLD\")"));
		assertTrue(merged.contains("类说明"));
		assertTrue(merged.contains("public class A implements Serializable {"));
	}

	@Test
	public void mergeClassAnnotationsShouldReplaceMarkedRegion() {
		// 新格式:旧文件已有标记,按区替换刷新数据库生成注解
		String head = "/**\r\n * 类说明\r\n */\r\n";
		String tail = "public class A {\r\n}";
		String oldContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@Indexes(indexes={@Index(name=\"OLD\")})\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n"
				+ tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@Indexes(indexes={@Index(name=\"NEW\")})\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n"
				+ tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		assertTrue(result.getResult().contains("@Index(name=\"NEW\")"));
		assertFalse(result.getResult().contains("@Index(name=\"OLD\")"));
	}

	@Test
	public void mergeRegionShouldDetectWhitespaceInsideContent() {
		// 空格属于注释/defaultValue 字面量内容:改动必须写盘,不能被"空白差异视为无变化"吞掉
		String begin = ClassFileWriter.FIELDS_BEGIN;
		String end = ClassFileWriter.FIELDS_END;
		String oldContent = "class B {\n" + begin + "\n@Column(comment=\"order  table\")\n" + end + "\n}";
		String newContent = "class B {\n" + begin + "\n@Column(comment=\"order table\")\n" + end + "\n}";
		ChangeModel result = writer.mergeRegion(newContent, oldContent, begin, end, "B.java");
		assertTrue(result.isModified());
		assertTrue(result.getResult().contains("order table"));
	}

	@Test
	public void mergeClassAnnotationsShouldKeepHandAnnotationsOutsideManagedRegion() {
		// 老项目升级:模板不会重新生成的手工类注解必须保留,且不能落在自动管理区内(否则下次被覆盖)
		String head = "package a;\r\n/**\r\n * 类说明\r\n */\r\n";
		String tail = "public class A implements Serializable {\r\n}";
		String oldContent = head + "@SqlToyEntity\r\n@Entity(tableName=\"t\")\r\n@Indexes(indexes={@Index(name=\"OLD\")})\r\n@SuppressWarnings(\"serial\")\r\n"
				+ tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@SqlToyEntity\r\n@Entity(tableName=\"t\")\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n"
				+ tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		assertTrue(merged.contains("@SuppressWarnings(\"serial\")"));
		int regionEnd = merged.indexOf(ClassFileWriter.CLASS_ANNOTATIONS_END);
		int handAnnotation = merged.indexOf("@SuppressWarnings");
		int classDecl = merged.indexOf("public class A");
		assertTrue(handAnnotation > regionEnd && handAnnotation < classDecl);
		// 模板/数据库生成注解按新内容为准:表上已无索引,旧的@Indexes不得残留
		assertFalse(merged.contains("@Indexes"));
		assertFalse(merged.contains("OLD"));
	}

	@Test
	public void mergeClassAnnotationsShouldNotTouchLegacyFileWithCodeBetweenJavadocAndClass() {
		// 类声明前没有类javadoc时,旧逻辑会把package/import一并当注解区替换掉;现在必须放弃迁移并保留原文件
		String oldContent = "/* header */\r\npackage a;\r\nimport x.Y;\r\n@SuppressWarnings(\"serial\")\r\n"
				+ "public class A {\r\n}";
		String newContent = "/* header */\r\npackage a;\r\nimport x.Y;\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@Entity(tableName=\"t\")\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_END
				+ "\r\npublic class A {\r\n}";
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertFalse(result.isModified());
	}

	@Test
	public void mergeClassAnnotationsShouldSkipWhenTemplateHasNoRegion() {
		// DTO/parent模板无类头标记区:直接跳过,不修改、不告警
		String content = "package a;\r\npublic class A {\r\n}";
		ChangeModel result = writer.mergeClassAnnotations(content, content, "A.java");
		assertFalse(result.isModified());
	}

	@Test
	public void legacyMigrationShouldIgnoreCommentTerminatorInsideAnnotationString() {
		// 旧格式lombok实体(无类头标记)的表注释字符串含"*/"时,不能用lastIndexOf定位javadoc结尾,
		// 否则会把字符串截断、迁移出非法Java;锚点按词法跳过字符串字面量,只认真正的块注释结束
		String head = "package a;\r\n/**\r\n * 类说明\r\n */\r\n";
		String tail = "public class A implements Serializable {\r\n}";
		String oldContent = head + "@SqlToyEntity\r\n@Entity(tableName=\"t\",comment=\"note */ more\")\r\n" + tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@SqlToyEntity\r\n@Entity(tableName=\"t\",comment=\"note */ more\")\r\n"
				+ ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n" + tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		assertTrue(merged.contains("类说明"));
		assertTrue(merged.contains("@Entity(tableName=\"t\",comment=\"note */ more\")"), merged);
		// 完整保留字符串并只输出一份@Entity(旧锚点错位会留下半截comment="note */)
		assertEquals(1, merged.split("@Entity\\(", -1).length - 1, merged);
	}

	@Test
	public void legacyMigrationShouldAnchorOnSingleLineJavadocWithEarlierBlockComment() {
		// 类javadoc被压成单行且文件头另有版权块注释时,锚点仍须落在类javadoc(而非版权注释)的结束符上:
		// 只认"行首独立结束符"会落到版权注释,迁移区间带上package被误判为含非注解代码,
		// 老格式文件每次生成都告警且永远迁不动(旧lastIndexOf在这种形态下反而能迁移)
		String head = "/*\r\n * Copyright 2026\r\n */\r\npackage a;\r\n/** 类说明 */\r\n";
		String tail = "public class A implements Serializable {\r\n}";
		String oldContent = head + "@Entity(tableName=\"t\",comment=\"old\")\r\n" + tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN
				+ "\r\n@Entity(tableName=\"t\",comment=\"new\")\r\n" + ClassFileWriter.CLASS_ANNOTATIONS_END
				+ "\r\n" + tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		// 版权注释/package/单行类javadoc原样保留,其后的注解区刷新为新内容
		assertTrue(merged.startsWith(head), merged);
		assertTrue(merged.contains(ClassFileWriter.CLASS_ANNOTATIONS_BEGIN), merged);
		assertTrue(merged.contains("comment=\"new\""), merged);
		assertFalse(merged.contains("comment=\"old\""), merged);
	}

	@Test
	public void legacyMigrationShouldSkipTerminatorTextInLineCommentAndEscapedString() {
		// 行注释里的结束符文本、注解字符串里转义引号夹着的结束符文本都不是块注释结束,锚点不得落在其上
		String head = "package a;\r\n/**\r\n * 类说明\r\n */\r\n// 不要写成 */ 否则注释会提前结束\r\n";
		String tail = "public class A implements Serializable {\r\n}";
		String annotation = "@Entity(tableName=\"t\",comment=\"say \\\"*/\\\" ok\")";
		String oldContent = head + annotation + "\r\n" + tail;
		String newContent = head + ClassFileWriter.CLASS_ANNOTATIONS_BEGIN + "\r\n" + annotation + "\r\n"
				+ ClassFileWriter.CLASS_ANNOTATIONS_END + "\r\n" + tail;
		ChangeModel result = writer.mergeClassAnnotations(newContent, oldContent, "A.java");
		assertTrue(result.isModified());
		String merged = result.getResult();
		assertTrue(merged.contains("类说明"));
		// 转义引号与结束符文本原样保留,且只输出一份@Entity
		assertEquals(1, merged.split("@Entity\\(", -1).length - 1, merged);
		assertTrue(merged.contains(annotation), merged);
	}
}
