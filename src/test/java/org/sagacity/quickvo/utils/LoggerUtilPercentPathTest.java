package org.sagacity.quickvo.utils;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * 日志路径回归:FileHandler把路径当pattern解析,%t/%h等占位符会重定向日志,
 * 非法%序列(如%d)直接抛IllegalArgumentException炸掉构建;路径中的%须转义为%%
 */
public class LoggerUtilPercentPathTest {

	@Test
	public void percentInBaseDirShouldNotBreakOrRedirectLogFile() {
		Path dir = Path.of(System.getProperty("user.dir"), "target", "log-%d-test-" + System.nanoTime());
		LoggerUtil.getLogger(dir).info("percent path probe");
		assertTrue(Files.exists(dir.resolve("quickvo.log")), () -> "含%目录的日志文件未落在预期位置: " + dir);
	}

	@Test
	public void patternLikePercentShouldNotRedirectToTemp() {
		Path dir = Path.of(System.getProperty("user.dir"), "target", "log-%t-test-" + System.nanoTime());
		LoggerUtil.getLogger(dir).info("pattern path probe");
		assertTrue(Files.exists(dir.resolve("quickvo.log")), () -> "%t被当占位符重定向: " + dir);
	}
}