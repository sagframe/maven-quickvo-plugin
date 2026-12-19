package org.sagacity.quickvo.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * 写盘原子性回归:目标文件经临时文件+原子替换落盘,
 * 写盘/替换失败不得损毁已有文件(含用户手写代码的MERGE目标),临时文件不得残留
 */
public class TemplateRendererAtomicWriteTest {

	private static Path newDir() throws Exception {
		Path dir = Path.of(System.getProperty("user.dir"), "target", "atomic-write-" + System.nanoTime());
		Files.createDirectories(dir);
		return dir;
	}

	@Test
	public void writeShouldCreateAndOverwriteWithoutTempLeftover() throws Exception {
		Path dir = newDir();
		Path file = dir.resolve("Entity.java");
		TemplateRenderer renderer = new TemplateRenderer("UTF-8");
		renderer.writeStringToFile("v1", file.toString());
		assertEquals("v1", Files.readString(file, StandardCharsets.UTF_8));
		renderer.writeStringToFile("v2", file.toString());
		assertEquals("v2", Files.readString(file, StandardCharsets.UTF_8));
		try (Stream<Path> files = Files.list(dir)) {
			assertEquals(List.of("Entity.java"), files.map(p -> p.getFileName().toString()).toList());
		}
	}

	@Test
	public void failedReplaceShouldKeepTargetAndCleanTemp() throws Exception {
		Path dir = newDir();
		// 目标是非空目录:替换必失败,原目标不得被破坏,临时文件须清理
		Path blocked = dir.resolve("blocked");
		Files.createDirectories(blocked);
		Files.writeString(blocked.resolve("user-code.txt"), "hand written");
		TemplateRenderer renderer = new TemplateRenderer("UTF-8");
		assertThrows(IllegalStateException.class, () -> renderer.writeStringToFile("x", blocked.toString()));
		assertEquals("hand written", Files.readString(blocked.resolve("user-code.txt")));
		try (Stream<Path> files = Files.list(dir)) {
			assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "临时文件残留");
		}
	}
}