package org.sagacity.quickvo.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import org.junit.jupiter.api.Test;

/**
 * 抽象类子包配置:包名保留点分,文件系统目录需转分隔符
 */
public class ConfigModelTest {

	@Test
	public void abstractPathDirShouldUseFileSeparators() {
		ConfigModel config = new ConfigModel();
		assertEquals("base", config.getAbstractPathDir());
		config.setAbstractPath("base.entity");
		assertEquals("base" + File.separator + "entity", config.getAbstractPathDir());
		// 包名本身保持点分
		assertEquals("base.entity", config.getAbstractPath());
	}
}
