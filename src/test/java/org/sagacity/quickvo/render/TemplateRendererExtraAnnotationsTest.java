package org.sagacity.quickvo.render;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.QuickColMeta;
import org.sagacity.quickvo.model.QuickVO;
import org.sagacity.quickvo.render.TemplateRenderer.Template;

/**
 * DTO/VO模板的扩展注解渲染单测:extra-annotations 配置的类级/字段级注解此前只进入entity模板,
 * VO/DTO 静默丢弃(还留下未使用的import),须与entity保持一致
 */
public class TemplateRendererExtraAnnotationsTest {

	private QuickVO sampleVo() {
		QuickVO quickVO = new QuickVO();
		quickVO.setVoPackage("com.demo.vo");
		quickVO.setVoName("StaffVO");
		quickVO.setEntityName("Staff");
		quickVO.setEntityPackage("com.demo.entity");
		quickVO.setTableName("STAFF");
		quickVO.setType("TABLE");
		quickVO.setAbstractPath("base");
		quickVO.setApiDoc("none");
		quickVO.setImports(new ArrayList<String>());
		quickVO.setExtraClassAnnotations(List.of("@com.example.ClassMark"));
		quickVO.setVoSerialUID("1");
		quickVO.setVoAbstractSerialUID("1");
		QuickColMeta col = new QuickColMeta();
		col.setColName("STAFF_ID");
		col.setColJavaName("StaffId");
		col.setResultType("String");
		col.setDataType("VARCHAR");
		col.setColType("VARCHAR");
		col.setNullable("0");
		col.setExtraAnnotations("@com.example.FieldMark");
		quickVO.setColumns(new ArrayList<>(List.of(col)));
		quickVO.setColumnSize(1);
		return quickVO;
	}

	@Test
	public void dtoShouldRenderExtraAnnotations() {
		TemplateRenderer renderer = new TemplateRenderer("UTF-8");
		renderer.loadBuiltinTemplates();
		String content = renderer.render(Template.DTO, sampleVo());
		assertTrue(content.contains("@com.example.ClassMark"));
		assertTrue(content.contains("@com.example.FieldMark"));
		assertTrue(content.indexOf("@com.example.ClassMark") < content.indexOf("public class StaffVO"));
		assertTrue(content.indexOf("@com.example.FieldMark") < content.indexOf("private String staffId"));
	}

	@Test
	public void dtoAbstractShouldRenderExtraAnnotations() {
		TemplateRenderer renderer = new TemplateRenderer("UTF-8");
		renderer.loadBuiltinTemplates();
		String content = renderer.render(Template.DTO_ABSTRACT, sampleVo());
		assertTrue(content.contains("@com.example.ClassMark"));
		assertTrue(content.contains("@com.example.FieldMark"));
		assertTrue(content.indexOf("@com.example.ClassMark") < content.indexOf("public class AbstractStaffVO"));
		assertTrue(content.indexOf("@com.example.FieldMark") < content.indexOf("protected String staffId"));
	}
}
