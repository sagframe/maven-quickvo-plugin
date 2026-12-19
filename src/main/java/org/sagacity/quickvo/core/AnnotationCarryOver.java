package org.sagacity.quickvo.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.quickvo.model.TableConstractModel;

/**
 * 重新生成时的注解继承:解析已生成的实体文件,提取无法从表结构推导的sqltoy语义注解,
 * 随下次生成稳定输出,避免改表重新生成冲掉手工配置。
 *
 * 继承范围(字段级):Tenant、Translate/Translates、SqlToyFieldAlias、DataVersion、OneToOne;
 * 继承范围(类级):DataVersion、Secure、SecureConfig、Tenant;
 * 特殊规则:OneToMany/BusinessId 由quickvo.xml配置优先(cascade/business-primary-key命中时以配置为准),
 * 未配置时继承旧文件手工调优结果
 *
 * 解析容错:兼容tab/空格混合缩进(IDE重排格式化)、注解参数跨行折行书写;
 * 注解行按结构识别(行首@起始),不再依赖匹配@Column参数内容,备注含分号等特殊符号不受影响
 *
 * @author zhongxuchen
 */
public class AnnotationCarryOver {
	/** 继承白名单注解(简单名,类级+字段级);DOTALL支持跨行折行的注解参数 */
	private static final Pattern WHITELIST_ANNOTATION = Pattern.compile(
			"^@(?:org\\.sagacity\\.sqltoy\\.config\\.annotation\\.)?(DataVersion|Secure|SecureConfig|Tenant|Sharding"
					+ "|Translate|Translates|SqlToyFieldAlias|OneToOne|OneToMany|BusinessId)\\b.*",
			Pattern.DOTALL);

	/**
	 * 注解单元:行首@起始的一行 + 其后缩进的续行(折行注解参数);续行不能以@或/开头
	 * (避免吞并下一注解和javadoc),也不能以Java修饰符开头(避免把字段声明行误认为折行续文)
	 */
	private static final String ANNOTATION_UNIT = "[\\t ]*@[^\\r\\n]*(?:\\r?\\n[\\t ]+"
			+ "(?!(?:public|protected|private|static|final|transient|volatile)\\b)"
			+ "[^@/\\r\\n \\t][^\\r\\n]*)*\\r?\\n";

	/**
	 * 注解单元之间、以及注解块与字段/类声明之间允许的"间隔行":空行或单行注释(行注释//或单行的块注释)。
	 * 容忍夹注释(修复M1:此前注释行会中断匹配,导致@Tenant等手工注解在重生成时丢失);
	 * 多行块注释通常位于注解之前而非夹在中间,故此处只处理单行注释,规避跨行匹配的回溯风险
	 */
	private static final String GAP_LINES = "(?:[\\t ]*\\r?\\n|[\\t ]*(?://[^\\r\\n]*|/\\*[^\\r\\n]*\\*/)[\\t ]*\\r?\\n)*";

	/**
	 * 字段块:连续注解单元(单元间允许空行/单行注释)+字段声明(兼容带初始化赋值,如List字段=new ArrayList),
	 * 捕获组1=注解块原文、捕获组2=字段名
	 */
	private static final Pattern FIELD_BLOCK = Pattern.compile(
			"((?:" + ANNOTATION_UNIT + GAP_LINES + ")+)" + GAP_LINES
					+ "[\\t ]*(?:protected|private)\\s+[\\w.<>\\[\\],? ]+\\s+(\\w+)\\s*(?:=[^;]*)?;");

	/** 类级注解块:类声明前的注解行(兼容缩进、折行、夹注释,以及abstract/final/static修饰符) */
	private static final Pattern CLASS_ANNOTATIONS = Pattern
			.compile("((?:" + ANNOTATION_UNIT + GAP_LINES + ")+)public\\s+(?:(?:abstract|final|static)\\s+)*class\\s",
					Pattern.MULTILINE);

	/** 旧文件中的全部普通import(非static);继承注解体内引用到的类型据此补import(见addCarryImports) */
	private static final Pattern ANY_IMPORT = Pattern.compile("^import\\s+(?!static\\b)([\\w.$]+)\\s*;");

	/** 解析结果 */
	public static class CarryOverResult {
		/** 字段级注解:字段名(小写)->注解原文列表 */
		public final Map<String, List<String>> fieldAnnotations = new LinkedHashMap<>();
		/** 类级注解原文 */
		public final List<String> classAnnotations = new ArrayList<>();
		/** 级联字段名(小写)->@OneToMany注解原文(供级联覆盖判断) */
		public final Map<String, String> oneToManyByField = new LinkedHashMap<>();
		/** BusinessId字段名(小写)->注解原文 */
		public final Map<String, String> businessIdByField = new LinkedHashMap<>();
		/**
		 * 旧文件中的全部普通import(注解体引用类型时按需补入:外层/嵌套注解、type=Dict.class的成员类、
		 * 枚举等),避免只导入外层注解导致编译失败
		 */
		public final List<String> allImports = new ArrayList<>();
	}

	/**
	 * 解析旧生成文件中的可继承注解;文件不存在或无内容返回null
	 */
	public static CarryOverResult parse(String existingContent) {
		if (existingContent == null || existingContent.trim().isEmpty()) {
			return null;
		}
		CarryOverResult result = new CarryOverResult();
		for (String line : existingContent.split("\\r\\n|\\n")) {
			// find而非matches:import行带行尾注释(; // note)时仍须收集,与注解正则的容错标准一致
			Matcher anyImportMatcher = ANY_IMPORT.matcher(line.trim());
			if (anyImportMatcher.find()) {
				result.allImports.add(anyImportMatcher.group(1));
			}
		}
		// 类级注解
		Matcher classMatcher = CLASS_ANNOTATIONS.matcher(existingContent);
		if (classMatcher.find()) {
			for (String annotation : mergeAnnotationLines(classMatcher.group(1))) {
				collect(annotation, result.classAnnotations);
			}
		}
		// 字段级注解
		Matcher fieldMatcher = FIELD_BLOCK.matcher(existingContent);
		while (fieldMatcher.find()) {
			String fieldName = fieldMatcher.group(2).toLowerCase(java.util.Locale.ROOT);
			for (String annotation : mergeAnnotationLines(fieldMatcher.group(1))) {
				if (!collect(annotation, null)) {
					continue;
				}
				result.fieldAnnotations.computeIfAbsent(fieldName, k -> new ArrayList<>()).add(annotation);
				if (annotation.startsWith("@OneToMany") || annotation.startsWith("@org.sagacity.sqltoy.config.annotation.OneToMany")) {
					result.oneToManyByField.put(fieldName, annotation);
				}
				if (annotation.startsWith("@BusinessId") || annotation.startsWith("@org.sagacity.sqltoy.config.annotation.BusinessId")) {
					result.businessIdByField.put(fieldName, annotation);
				}
			}
		}
		return result;
	}

	/**
	 * 把一段注解文本(可含多条注解、折行续文、夹注释)按条拆开,供同名去重与合并。
	 * 作用对象是extra-annotations配置文本及其已拼装产物,与mergeAnnotationLines(解析旧文件用)不同:
	 * 配置文本要原样输出到产物,故保留每条注解的折行/缩进与注解之间的注释行,只归一换行,不压行不丢弃。
	 * 切分仅按结构识别:行首@起始且上一条括号已闭合才开新条,其余行(续文/注释/空行)归属当前条;
	 * 首个注解之前的注释行独立成条(无注解名,不参与同名去重)。
	 * 行分隔符优先按"\r\n\t"识别:与调用方String.join("\r\n\t", ..)的拼装约定互逆,
	 * 对已拼装文本再拆分(重生成去重路径)得到相同条目,重生成结果稳定
	 */
	public static List<String> splitAnnotations(String block) {
		List<String> entries = new ArrayList<>();
		if (block == null || block.isEmpty()) {
			return entries;
		}
		List<String> current = null;
		StringBuilder brackets = new StringBuilder();
		boolean unbalanced = false;
		for (String line : block.split("\\r\\n\\t|\\r\\n|\\n")) {
			String trimmed = line.trim();
			if (current == null || (trimmed.startsWith("@") && !unbalanced)) {
				if (current != null) {
					entries.add(String.join("\r\n\t", current));
				}
				current = new ArrayList<>();
				brackets.setLength(0);
			}
			current.add(line);
			// 括号闭合只看代码:整行注释不参与,行尾//注释/行内块注释/字符串字面量剔除后再计数
			if (!trimmed.startsWith("//") && !trimmed.startsWith("/*") && !trimmed.startsWith("*")) {
				brackets.append(line.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
						.replaceAll("/\\*.*?\\*/", "").replaceAll("//.*$", ""));
				unbalanced = isUnbalanced(brackets);
			}
		}
		if (current != null) {
			entries.add(String.join("\r\n\t", current));
		}
		return entries;
	}

	/**
	 * 将旧 @OneToMany 注解中的手工调优参数回填到按最新表结构推导出的关联模型。
	 * delete 未出现在旧注解中时保留外键推导结果(兼容旧版本不输出 delete=false 的产物),
	 * 但显式 delete=false 必须覆盖数据库外键的 ON DELETE CASCADE 推导结果;
	 * notNullField 同样属于手工调优,一并继承。
	 */
	public static void applyOneToManyTuning(TableConstractModel exportTable, String annotation) {
		if (exportTable == null || annotation == null) {
			return;
		}
		String load = attributeValue(annotation, "load");
		if (load != null) {
			exportTable.setLoad(load);
		}
		String update = attributeValue(annotation, "update");
		if (update != null) {
			exportTable.setUpdateSql(update);
		}
		String orderBy = attributeValue(annotation, "orderBy");
		if (orderBy != null) {
			exportTable.setOrderBy(orderBy);
		}
		String notNullField = attributeValue(annotation, "notNullField");
		if (notNullField != null) {
			exportTable.setNotNullField(notNullField);
		}
		String delete = booleanAttributeValue(annotation, "delete");
		if (delete != null) {
			exportTable.setDeleteRule(Boolean.parseBoolean(delete) ? 1 : 0);
			// 记下"显式指定":模板据此输出delete=false,否则下一次重生成会把false当成未调优
			exportTable.setDeleteRuleExplicit(true);
		}
	}

	/**
	 * 为将被继承的注解补齐其引用的所有import:外层注解(@Translates)、嵌套注解(@Translate/@Secure)、
	 * 注解成员类(如 type=Dict.class、枚举 SecureType.MASK)。仅按注解简单名补import时,
	 * 容器注解/带Class成员的注解继承后产物会缺import无法编译。
	 */
	public static void addCarryImports(List<String> impList, CarryOverResult carried, String annotation) {
		if (impList == null || carried == null || annotation == null) {
			return;
		}
		// 去掉字符串/字符字面量,避免其中的文本被误当类型引用
		String code = annotation.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
				.replaceAll("'(?:\\\\.|[^'\\\\])*'", "''");
		for (String imp : carried.allImports) {
			int dot = imp.lastIndexOf('.');
			if (dot < 0 || impList.contains(imp)) {
				continue;
			}
			String simpleName = imp.substring(dot + 1);
			if (simpleName.isEmpty()) {
				continue;
			}
			// 前面是'.'说明注解里写的是全限定名,无需import;其余位置出现短类型名即需导入
			Pattern reference = Pattern.compile("(?<![\\w$.])" + Pattern.quote(simpleName) + "(?![\\w$])");
			if (reference.matcher(code).find()) {
				impList.add(imp);
			}
		}
	}

	/**
	 * 读取注解中的字符串属性(保留原文中的Java转义序列,写回模板后仍是合法字面量);
	 * 属性名须完整匹配,避免把 load 误命中到其它名字包含 load 的属性上。
	 */
	private static String attributeValue(String annotation, String attributeName) {
		Matcher matcher = Pattern
				.compile("(?<![\\w$])" + Pattern.quote(attributeName) + "(?![\\w$])\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
				.matcher(annotation);
		return matcher.find() ? matcher.group(1) : null;
	}

	/** 读取注解中的布尔属性(true/false);未出现返回null(区别于显式false) */
	private static String booleanAttributeValue(String annotation, String attributeName) {
		Matcher matcher = Pattern.compile(
				"(?<![\\w$])" + Pattern.quote(attributeName) + "(?![\\w$])\\s*=\\s*(true|false)\\b",
				Pattern.CASE_INSENSITIVE).matcher(annotation);
		return matcher.find() ? matcher.group(1) : null;
	}

	/**
	 * 解析旧文件用:注解块原文→注解条目列表(压成单行,跳过夹在注解间的注释行)。
	 * 以行首@起始新条目,不以@开头的缩进行视为上一注解的折行续文合并;
	 * 保证跨行书写的注解(如@Translate(key="x"\n\t,type=Y.class))完整继承而非截断。
	 * 前一注解括号未闭合时,行首@开头的续行是容器注解的折行成员(如
	 * @Translates({@Translate(..),\n\t@Translate(..)}),IDE格式化常见形态),
	 * 同样并入上一注解——切分会产生括号不完整的残缺注解,继承后无法编译
	 */
	private static List<String> mergeAnnotationLines(String block) {
		List<String> merged = new ArrayList<>();
		StringBuilder current = null;
		boolean unbalanced = false;
		for (String line : block.split("\\r\\n|\\n")) {
			String trimmed = line.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			// 跳过夹在注解间/注解与字段间的注释行(单行//、块注释/*..*/、javadoc续行*),
			// 它们是GAP_LINES放行的"间隔"而非注解折行续文,不能被并入注解原文
			if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
				continue;
			}
			if (trimmed.startsWith("@")) {
				if (current != null && unbalanced) {
					current.append(trimmed);
					unbalanced = isUnbalanced(current);
					continue;
				}
				if (current != null) {
					merged.add(current.toString());
				}
				current = new StringBuilder(trimmed);
				unbalanced = isUnbalanced(current);
			} else if (current != null) {
				current.append(trimmed);
				unbalanced = isUnbalanced(current);
			}
		}
		if (current != null) {
			merged.add(current.toString());
		}
		return merged;
	}

	/**
	 * 注解文本的圆/花/方括号是否未闭合:先剔除字符串与字符字面量,
	 * 避免字面量内的括号(如cacheName="dict(x)")干扰计数;提前多闭视为完整(保守切分)
	 */
	private static boolean isUnbalanced(CharSequence annotationText) {
		String cleaned = annotationText.toString()
				.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
				.replaceAll("'(?:\\\\.|[^'\\\\])*'", "''");
		int depth = 0;
		for (int i = 0; i < cleaned.length(); i++) {
			char c = cleaned.charAt(i);
			if (c == '(' || c == '{' || c == '[') {
				depth++;
			} else if (c == ')' || c == '}' || c == ']') {
				depth--;
				if (depth < 0) {
					return false;
				}
			}
		}
		return depth > 0;
	}

	/** 是否白名单注解;收集目标非null时同时收集 */
	private static boolean collect(String annotationText, List<String> target) {
		Matcher matcher = WHITELIST_ANNOTATION.matcher(annotationText);
		if (!matcher.matches()) {
			return false;
		}
		if (target != null) {
			target.add(annotationText);
		}
		return true;
	}
}
