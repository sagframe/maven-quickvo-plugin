package org.sagacity.quickvo.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;

/**
 * FileUtil边界单测:空classpath路径与越过根目录的..回退不得抛裸异常
 */
public class FileUtilTest {

	@Test
	public void emptyClasspathShouldReturnNull() {
		assertNull(FileUtil.getFile("classpath:"));
		assertNull(FileUtil.getFile("classpath:   "));
	}

	@Test
	public void skipPathShouldStopAtFileSystemRoot() {
		// 根目录再回退..不能再取parent,应丢弃多余的..而不是NPE
		String root = File.listRoots()[0].getPath();
		String result = FileUtil.skipPath(root, ".." + File.separator + ".." + File.separator + "target-x");
		assertNotNull(result);
		assertTrue(result.endsWith("target-x"), result);
	}

	@Test
	public void isRootPathShouldDetectAbsoluteAndUnc() {
		assertFalse(FileUtil.isRootPath(null));
		assertFalse(FileUtil.isRootPath(""));
		// classpath:等多字母冒号前缀不得误判为绝对路径
		assertFalse(FileUtil.isRootPath("classpath:quickvo.xml"));
		boolean windows = System.getProperty("os.name").toUpperCase(java.util.Locale.ROOT).contains("WINDOWS");
		if (windows) {
			assertTrue(FileUtil.isRootPath("D:\\project"));
			assertTrue(FileUtil.isRootPath("D:/project"));
			// UNC路径(\\server\share 或 //server/share)同样是绝对根路径
			assertTrue(FileUtil.isRootPath("\\\\server\\share\\dir"));
			assertTrue(FileUtil.isRootPath("//server/share/dir"));
			assertFalse(FileUtil.isRootPath("relative\\path"));
		} else {
			assertTrue(FileUtil.isRootPath("/home/user"));
			assertFalse(FileUtil.isRootPath("relative/path"));
		}
	}
}
