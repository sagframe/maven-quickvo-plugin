package org.sagacity.quickvo.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.core.AnnotationCarryOver.CarryOverResult;
import org.sagacity.quickvo.model.TableConstractModel;

/**
 * 重新生成时的注解继承解析单测:白名单/类级/字段级(含带初始化字段)/级联/BusinessId/import
 */
public class AnnotationCarryOverTest {

	private static final String SAMPLE = """
import org.sagacity.sqltoy.config.annotation.Tenant;
import org.sagacity.sqltoy.config.annotation.Partition;
import org.sagacity.sqltoy.config.annotation.OneToMany;

@org.sagacity.sqltoy.config.annotation.DataVersion(field = "entryDate")
public abstract class AbstractStaff implements Serializable {
\t@Tenant(field = "staffId")
\t@org.sagacity.sqltoy.config.annotation.BusinessId(generator = "redis", length = 12)
\tprotected String staffId;

\t@SqlToyFieldAlias("staff_code")
\tprotected String staffCode;

\t@OneToMany(fields={"staffId"},mappedFields={"staffId"},load="DELETED=0",delete=true)
\tprotected List<Order> orders=new ArrayList<Order>();
}
""";

	@Test
	public void shouldParseClassLevelAnnotations() {
		CarryOverResult result = AnnotationCarryOver.parse(SAMPLE);
		assertEquals(1, result.classAnnotations.size());
		assertTrue(result.classAnnotations.get(0).contains("DataVersion"));
	}

	@Test
	public void shouldParseFieldAnnotationsIncludingInitializedFields() {
		CarryOverResult result = AnnotationCarryOver.parse(SAMPLE);
		// staffId两条/staffcode一条/orders一条(带=new ArrayList初始化的字段)
		assertEquals(2, result.fieldAnnotations.get("staffid").size());
		assertEquals(1, result.fieldAnnotations.get("staffcode").size());
		assertTrue(result.fieldAnnotations.containsKey("orders"));
	}

	@Test
	public void shouldExtractOneToManyAndBusinessId() {
		CarryOverResult result = AnnotationCarryOver.parse(SAMPLE);
		assertTrue(result.oneToManyByField.get("orders").contains("load=\"DELETED=0\""));
		assertTrue(result.businessIdByField.get("staffid").contains("BusinessId"));
	}

	@Test
	public void carryImportsShouldOnlyAddImportsReferencedByCarriedAnnotations() {
		// 旧文件的全部普通import都收集进allImports,但只有被继承注解实际引用到的才补入产物:
		// Tenant/OneToMany随字段注解继承,Partition没有对应的继承注解,不得带入
		CarryOverResult result = AnnotationCarryOver.parse(SAMPLE);
		assertEquals(List.of("org.sagacity.sqltoy.config.annotation.Tenant",
				"org.sagacity.sqltoy.config.annotation.Partition",
				"org.sagacity.sqltoy.config.annotation.OneToMany"), result.allImports);
		List<String> imports = new ArrayList<>();
		for (List<String> annotations : result.fieldAnnotations.values()) {
			for (String annotation : annotations) {
				AnnotationCarryOver.addCarryImports(imports, result, annotation);
			}
		}
		for (String annotation : result.classAnnotations) {
			AnnotationCarryOver.addCarryImports(imports, result, annotation);
		}
		assertEquals(List.of("org.sagacity.sqltoy.config.annotation.Tenant",
				"org.sagacity.sqltoy.config.annotation.OneToMany"), imports);
	}

	@Test
	public void shouldReturnNullForBlankContent() {
		assertEquals(null, AnnotationCarryOver.parse(""));
		assertEquals(null, AnnotationCarryOver.parse(null));
	}

	@Test
	public void shouldCarryOverMultilineFoldedAnnotation() {
		// 注解参数折行书写:两条续行必须完整合并继承,而非只取首行截断
		String content = "\t@Translate(key=\"dictName\"\r\n\t,type=Dict.class)\r\n\tprotected String status;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		List<String> annotations = result.fieldAnnotations.get("status");
		assertEquals(1, annotations.size());
		assertEquals("@Translate(key=\"dictName\",type=Dict.class)", annotations.get(0));
	}

	@Test
	public void shouldCarryOverFoldedContainerAnnotationWithMemberLeadingLines() {
		// 容器注解折行且成员行以@开头(IDE格式化常见):必须整体合并为一条完整注解,
		// 切分会产生"括号未闭合+多余})"的两条残缺注解,继承后无法编译
		String content = "\t@Translates({ @Translate(cacheName=\"staffDict\", keyField=\"typeId\"),\r\n"
				+ "\t\t@Translate(cacheName=\"sexDict\", keyField=\"sex\") })\r\n"
				+ "\tprotected String typeName;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		List<String> annotations = result.fieldAnnotations.get("typename");
		assertEquals(1, annotations.size());
		assertEquals("@Translates({ @Translate(cacheName=\"staffDict\", keyField=\"typeId\"),"
				+ "@Translate(cacheName=\"sexDict\", keyField=\"sex\") })", annotations.get(0));
	}

	@Test
	public void shouldCarryOverFoldedClassLevelSecureConfig() {
		// 类级容器注解折行(@Secure成员行以@开头)同样整体继承
		String content = "@SecureConfig(secures = {\r\n\t\t@Secure(field = \"staffName\") })\r\n"
				+ "public abstract class AbstractStaff implements Serializable {\r\n}\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(1, result.classAnnotations.size());
		assertEquals("@SecureConfig(secures = {@Secure(field = \"staffName\") })", result.classAnnotations.get(0));
	}

	@Test
	public void shouldNotMergeBalancedAnnotations() {
		// 已闭合的容器注解后跟行首@的新注解:不得因合并逻辑过度吞并
		String content = "\t@Translates({ @Translate(cacheName=\"a\") })\r\n\t@Tenant\r\n\tprotected String status;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(2, result.fieldAnnotations.get("status").size());
		assertTrue(result.fieldAnnotations.get("status").get(0).startsWith("@Translates"));
		assertTrue(result.fieldAnnotations.get("status").get(1).startsWith("@Tenant"));
	}

	@Test
	public void shouldIgnoreParenthesesInsideStringLiteral() {
		// 字符串字面量内的括号不得干扰闭合判断(如cacheName="dict(x)")
		String content = "\t@Translate(cacheName=\"dict(x)\",\r\n\t\tkeyField=\"typeId\")\r\n\tprotected String typeName;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		List<String> annotations = result.fieldAnnotations.get("typename");
		assertEquals(1, annotations.size());
		assertEquals("@Translate(cacheName=\"dict(x)\",keyField=\"typeId\")", annotations.get(0));
	}

	@Test
	public void shouldTolerateSpaceIndentFromIdeReformat() {
		// IDE重排为4空格缩进后继承不应失效
		String content = "    @DataVersion(field=\"lastUpdate\")\n    private Date lastUpdate;\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(1, result.fieldAnnotations.get("lastupdate").size());
	}

	@Test
	public void shouldTolerateColumnCommentWithSemicolon() {
		// @Column参数中含分号(列备注"状态;1有效")时字段块匹配不受影响,白名单注解正常继承
		String content = "\t@Column(name=\"STATUS\",comment=\"状态;1有效\")\r\n\t@Tenant\r\n\tprotected Integer status;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(1, result.fieldAnnotations.get("status").size());
		assertTrue(result.fieldAnnotations.get("status").get(0).startsWith("@Tenant"));
	}

	@Test
	public void shouldCarryOverAnnotationsWithInterleavedComments() {
		// M1:注解之间夹单行//注释时,前后手工注解都不应丢失
		String c1 = "\t@Tenant(field=\"x\")\r\n\t// TODO verify\r\n\t@Translate(cacheName=\"dict\")\r\n\tprotected String status;\r\n";
		CarryOverResult r1 = AnnotationCarryOver.parse(c1);
		assertEquals(2, r1.fieldAnnotations.get("status").size());
		assertTrue(r1.fieldAnnotations.get("status").get(0).startsWith("@Tenant"));
		assertTrue(r1.fieldAnnotations.get("status").get(1).startsWith("@Translate"));

		// M1:注解与字段声明之间夹单行块注释/** */时,注解不应丢失,且注释不被并入注解原文
		String c2 = "\t@DataVersion(field=\"d\")\n\t/** remark */\n\tprivate Date d;\n";
		CarryOverResult r2 = AnnotationCarryOver.parse(c2);
		assertEquals(1, r2.fieldAnnotations.get("d").size());
		assertEquals("@DataVersion(field=\"d\")", r2.fieldAnnotations.get("d").get(0));
	}

	@Test
	public void shouldCarryOverAnnotationsOnGenericFields() {
		// 字段类型含逗号/通配符(如Map<String, Object>、Collection<? extends Foo>)时不得漏继承
		String content = "\t@Tenant\r\n\tprivate Map<String, Object> ext;\r\n"
				+ "\t@Translate(cacheName=\"dict\")\r\n\tprivate Collection<? extends Foo> foos;\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(1, result.fieldAnnotations.get("ext").size());
		assertEquals(1, result.fieldAnnotations.get("foos").size());
	}

	@Test
	public void splitAnnotationsShouldSplitMultiLineExtraAnnotationConfig() {
		// extra-annotations的字段注解是多行文本时,重生成前必须先拆成单条再与旧文件去重,
		// 否则整段只被识别为一个简单名,相同注解会逐次叠加成非法Java
		List<String> annotations = AnnotationCarryOver.splitAnnotations("@DataVersion\r\n\t@Secure");
		assertEquals(List.of("@DataVersion", "@Secure"), annotations);
		// 折行的单条注解仍必须保持为一条
		assertEquals(1, AnnotationCarryOver.splitAnnotations("@Translate(cacheName=\"dict\",\r\n\tkeyField=\"x\")").size());
	}

	@Test
	public void splitAnnotationsShouldKeepFoldedLinesAndInterleavedComments() {
		// extra-annotations配置文本要原样进产物:拆分只按结构切条,不能压成单行、不能丢弃注释行
		// 首个注解之前的注释行独立成条(无注解名,不参与同名去重),折行注解保留原缩进
		String block = "// 主键\r\n@JsonProperty(\"id\")\r\n@Foo(values = {\r\n        \"a\",\r\n        \"b\"\r\n})";
		assertEquals(List.of("// 主键", "@JsonProperty(\"id\")",
				"@Foo(values = {\r\n\t        \"a\",\r\n\t        \"b\"\r\n\t})"),
				AnnotationCarryOver.splitAnnotations(block));
		// 注解之间的注释行归属前一条;容器注解内以@起始的成员行不另起一条
		assertEquals(List.of("@JsonIgnore\r\n\t// 不参与序列化",
				"@Translates({\r\n\t@Translate(cacheName=\"a\")\r\n\t})"),
				AnnotationCarryOver.splitAnnotations(
						"@JsonIgnore\r\n// 不参与序列化\r\n@Translates({\r\n\t@Translate(cacheName=\"a\")\r\n\t})"));
	}

	@Test
	public void splitAnnotationsShouldBeInverseOfJoin() {
		// 已拼装产物(各条以\r\n\t衔接)再拆分须得到相同条目:重生成去重路径依赖这一点,否则缩进逐次累加
		String block = "@JsonIgnore\r\n// 不参与序列化\r\n@JsonFormat(shape = STRING,\r\n        pattern = \"yyyy-MM-dd\")\r\n@JsonProperty(\"st\")";
		List<String> first = AnnotationCarryOver.splitAnnotations(block);
		assertEquals(first, AnnotationCarryOver.splitAnnotations(String.join("\r\n\t", first)));
		// 行尾//注释与字符串里的括号不干扰闭合判断
		assertEquals(2, AnnotationCarryOver.splitAnnotations(
				"@Foo(url = \"http://x/(y)\", // 说明(\r\n        value = 1)\r\n@Bar").size());
	}

	@Test
	public void importWithTrailingCommentShouldStillCarry() {
		// import行带行尾注释时仍须继承:注解正则容忍尾随内容而import不容忍,
		// 会导致注解被继承但import丢失,重生成产物无法编译
		String content = "import org.sagacity.sqltoy.config.annotation.Tenant; // manual\r\npublic class X {}\r\n";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertEquals(List.of("org.sagacity.sqltoy.config.annotation.Tenant"), result.allImports);
	}

	@Test
	public void oneToManyTuningShouldHonorExplicitDeleteFalseAndNotNullField() {
		// 外键ON DELETE CASCADE推导出deleteRule=1,但旧注解显式delete=false时配置优先,
		// 不得在重生成时被外键推导结果覆盖回delete=true;notNullField手工调优同样继承
		TableConstractModel exportTable = new TableConstractModel();
		exportTable.setDeleteRule(1);
		exportTable.setLoad("OLD");
		AnnotationCarryOver.applyOneToManyTuning(exportTable,
				"@OneToMany(fields={\"customerId\"},mappedFields={\"customerId\"},load=\"QTY > 0\","
						+ "update=\"delete\",orderBy=\"PRODUCT_NAME asc\",delete=false,notNullField=\"ORDER_NO\")");
		assertEquals(0, exportTable.getDeleteRule());
		assertTrue(exportTable.isDeleteRuleExplicit());
		assertEquals("QTY > 0", exportTable.getLoad());
		assertEquals("delete", exportTable.getUpdateSql());
		assertEquals("PRODUCT_NAME asc", exportTable.getOrderBy());
		assertEquals("ORDER_NO", exportTable.getNotNullField());
	}

	@Test
	public void oneToManyTuningShouldKeepDerivedDeleteWhenAbsentAndHonorDeleteTrue() {
		// 旧版本产物不写delete=false,未出现delete时保留外键推导结果(兼容历史产物)
		TableConstractModel withoutDelete = new TableConstractModel();
		withoutDelete.setDeleteRule(1);
		AnnotationCarryOver.applyOneToManyTuning(withoutDelete, "@OneToMany(fields={\"customerId\"},load=\"STATUS=1\")");
		assertEquals(1, withoutDelete.getDeleteRule());
		assertFalse(withoutDelete.isDeleteRuleExplicit());
		assertEquals("STATUS=1", withoutDelete.getLoad());
		// 显式delete=true(允许空格写法)应覆盖RESTRICT外键推导出的false
		TableConstractModel withDeleteTrue = new TableConstractModel();
		withDeleteTrue.setDeleteRule(0);
		AnnotationCarryOver.applyOneToManyTuning(withDeleteTrue, "@OneToMany(fields={\"customerId\"}, delete = true)");
		assertEquals(1, withDeleteTrue.getDeleteRule());
		assertTrue(withDeleteTrue.isDeleteRuleExplicit());
	}

	@Test
	public void oneToManyTuningShouldPreserveEscapedStringLiterals() {
		// 注解字符串内含转义引号/反斜杠时原样保留(模板写回后仍是合法Java字面量)
		TableConstractModel exportTable = new TableConstractModel();
		AnnotationCarryOver.applyOneToManyTuning(exportTable,
				"@OneToMany(fields={\"customerId\"},load=\"NAME=\\\"x\\\" AND PATH='a\\\\b'\")");
		assertEquals("NAME=\\\"x\\\" AND PATH='a\\\\b'", exportTable.getLoad());
	}

	@Test
	public void oneToManyTuningShouldIgnoreAttributeNameSubstrings() {
		// 属性名完整匹配:overload/deleteTime 等不得被误认为 load/delete
		TableConstractModel exportTable = new TableConstractModel();
		exportTable.setDeleteRule(1);
		AnnotationCarryOver.applyOneToManyTuning(exportTable,
				"@OneToMany(fields={\"customerId\"},overload=\"X\",deleteTime=false)");
		assertEquals(1, exportTable.getDeleteRule());
		assertEquals(null, exportTable.getLoad());
	}

	@Test
	public void carryImportsShouldIncludeNestedAnnotationsAndMemberTypes() {
		String content = """
import org.sagacity.sqltoy.config.annotation.Translates;
import org.sagacity.sqltoy.config.annotation.Translate;
import org.sagacity.sqltoy.config.annotation.SecureConfig;
import org.sagacity.sqltoy.config.annotation.Secure;
import org.sagacity.sqltoy.model.SecureType;
import com.demo.Dict;

public abstract class AbstractX {
\t@Translates({@Translate(cacheName="a"), @Translate(cacheName="b")})
\t@SecureConfig(secures={@Secure(field="name", secureType=SecureType.MASK)})
\tprotected String name;
}
""";
		CarryOverResult result = AnnotationCarryOver.parse(content);
		assertTrue(result.allImports.contains("com.demo.Dict"));
		List<String> imports = new ArrayList<>();
		for (String annotation : result.fieldAnnotations.get("name")) {
			AnnotationCarryOver.addCarryImports(imports, result, annotation);
		}
		// 外层容器注解、嵌套注解、枚举成员类型都需要import
		assertTrue(imports.contains("org.sagacity.sqltoy.config.annotation.Translates"), imports.toString());
		assertTrue(imports.contains("org.sagacity.sqltoy.config.annotation.Translate"), imports.toString());
		assertTrue(imports.contains("org.sagacity.sqltoy.config.annotation.SecureConfig"), imports.toString());
		assertTrue(imports.contains("org.sagacity.sqltoy.config.annotation.Secure"), imports.toString());
		assertTrue(imports.contains("org.sagacity.sqltoy.model.SecureType"), imports.toString());
		// 仅在注解字符串中出现的同名文本不触发import
		String stringOnly = "@Secure(field=\"Dict\",sourceField=\"Dict\")";
		List<String> stringImports = new ArrayList<>();
		AnnotationCarryOver.addCarryImports(stringImports, result, stringOnly);
		assertEquals(List.of("org.sagacity.sqltoy.config.annotation.Secure"), stringImports);
	}
}
