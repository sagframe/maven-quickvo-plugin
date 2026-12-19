package org.sagacity.quickvo.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 字符串工具单测:驼峰转换、转义、hash稳定性(serialVersionUID依赖,值不可漂移)
 */
public class StringUtilTest {

	@Test
	public void toHumpStrShouldConvertSnakeCase() {
		assertEquals("QuickvoDemoStaff", StringUtil.toHumpStr("QUICKVO_DEMO_STAFF", true, true));
		assertEquals("QuickvoDemoStaff", StringUtil.toHumpStr("quickvo_demo_staff", true, true));
		assertEquals("quickvoDemoStaff", StringUtil.toHumpStr("quickvo_demo_staff", false, true));
		assertEquals("StaffInfo", StringUtil.toHumpStr("STAFF_INFO", true, true));
		assertEquals("staffId", StringUtil.toHumpStr("STAFF_ID", false, true));
		// 全大写单元格仅首字母大写
		assertEquals("Id", StringUtil.toHumpStr("ID", true, true));
	}

	@Test
	public void matchesShouldUseFindSemantics() {
		// 历史行为:matches内部是find(包含即命中),include正则依赖此语义
		assertTrue(StringUtil.matches("X_SAG_STAFF_INFO", "SAG_\\w+"));
		assertFalse(StringUtil.matches("SYS_USER", "^SAG_\\w+"));
		assertTrue(StringUtil.matches("SAG_STAFF", "^SAG_\\w+"));
	}

	@Test
	public void escapeCommentShouldEscapeQuotesAndBackslash() {
		assertEquals(null, StringUtil.escapeComment(null));
		assertEquals("", StringUtil.escapeComment(""));
		assertEquals("普通注释", StringUtil.escapeComment("普通注释"));
		assertEquals("带\\\"引号\\\"", StringUtil.escapeComment("带\"引号\""));
		assertEquals("单\\\\反斜杠", StringUtil.escapeComment("单\\反斜杠"));
		// 入参是原始文本:连续两个反斜杠须逐个加倍成四个(否则字面含\\的备注会丢一个)
		assertEquals("a\\\\\\\\b", StringUtil.escapeComment("a\\\\b"));
		assertEquals("\\\\\\\\", StringUtil.escapeComment("\\\\"));
	}

	@Test
	public void hashValuesMustStayStable() {
		// serialVersionUID来源,算法值不可变更(历史生成文件兼容的红线)
		assertEquals(2666769912017185456L, StringUtil.hash("com.quickvo.demo.mysql.entity.base.AbstractStaff"));
		assertEquals(7667616859969572298L, StringUtil.hash("com.quickvo.demo.pg.entity.Staff"));
		assertEquals(6517480159545499023L, StringUtil.hash("com.quickvo.demo.mysql.vo.StaffVO"));
		assertEquals(4350162337392911942L, StringUtil.hash("中文包名.测试"));
	}

	@Test
	public void subStartShouldRemoveCaseInsensitivePrefix() {
		assertEquals("Staff", StringUtil.subStart("QuickvoDemoStaff", "quickvodemo"));
		assertEquals("QuickvoDemoStaff", StringUtil.subStart("QuickvoDemoStaff", "other"));
		assertEquals("source", StringUtil.subStart("source", ""));
	}

	@Test
	public void subHumpStrShouldStripTablePrefixBeforeHumpConversion() {
		// README 约定:SAG_ 含下划线,必须在原始表名上剥离后再转驼峰
		assertEquals("StaffInfo", StringUtil.subHumpStr("SAG_STAFF_INFO", "SAG_"));
		assertEquals("StaffInfo", StringUtil.subHumpStr("SAG_STAFF_INFO", "SAG"));
		assertEquals("Order", StringUtil.subHumpStr("T_ORDER", "T_"));
		// 前缀匹配忽略大小写(数据库表名大小写形态随库而异)
		assertEquals("StaffInfo", StringUtil.subHumpStr("sag_staff_info", "SAG_"));
		assertEquals("StaffInfo", StringUtil.subHumpStr("SAG_STAFF_INFO", "sag_"));
		assertEquals("StaffInfo", StringUtil.subHumpStr("Sag_Staff_Info", "sAg_"));
		// 兼容无下划线的驼峰前缀写法(历史配置 QuickvoDemo)
		assertEquals("Staff", StringUtil.subHumpStr("QUICKVO_DEMO_STAFF", "QuickvoDemo"));
		// 前缀不匹配时保持完整驼峰名
		assertEquals("SagStaffInfo", StringUtil.subHumpStr("SAG_STAFF_INFO", "OTHER_"));
		// 未配置前缀时保持完整驼峰名
		assertEquals("SagStaffInfo", StringUtil.subHumpStr("SAG_STAFF_INFO", ""));
	}

	@Test
	public void replaceAllStrShouldReplaceAllOccurrences() {
		assertEquals("a-b-c", StringUtil.replaceAllStr("a_b_c", "_", "-"));
		assertEquals("xyz", StringUtil.replaceAllStr("abc", "abc", "xyz"));
		// 替换值包含原模板时不能死循环
		assertEquals("aa", StringUtil.replaceAllStr("a", "a", "aa"));
	}

	@Test
	public void toBooleanShouldAcceptXsdBooleanLiterals() {
		// xsd:boolean允许1/0:Boolean.parseBoolean("1")为false,曾导致active="1"任务被静默丢弃
		assertTrue(StringUtil.toBoolean("1", false));
		assertTrue(StringUtil.toBoolean(" true ", false));
		assertTrue(StringUtil.toBoolean("YES", false));
		assertTrue(StringUtil.toBoolean("on", false));
		assertFalse(StringUtil.toBoolean("0", true));
		assertFalse(StringUtil.toBoolean("false", true));
		assertFalse(StringUtil.toBoolean("no", true));
		assertFalse(StringUtil.toBoolean("off", true));
		// 未配置/空白按默认值
		assertTrue(StringUtil.toBoolean(null, true));
		assertTrue(StringUtil.toBoolean("", true));
		assertFalse(StringUtil.toBoolean("  ", false));
		// 无法识别的值必须报配置错误,而不是静默取反
		assertThrows(IllegalArgumentException.class, () -> StringUtil.toBoolean("ture", true));
	}

	@Test
	public void escapeJavaStringShouldEscapeAnnotationValues() {
		// 标识符/注解值中的引号与反斜杠必须转义,否则生成的@Index/@Column无法编译
		assertEquals("a\\\"b", StringUtil.escapeJavaString("a\"b"));
		assertEquals("a\\\\b", StringUtil.escapeJavaString("a\\b"));
		assertEquals("a\\nb", StringUtil.escapeJavaString("a\nb"));
		assertEquals("普通列名", StringUtil.escapeJavaString("普通列名"));
	}
}
