package org.sagacity.quickvo.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.DataSourceModel;

/**
 * 连接URL日志脱敏单测:口令不得随日志输出
 */
public class DataSourceRegistryTest {

	@Test
	public void passwordInQueryShouldBeMasked() {
		assertEquals("jdbc:mysql://host/db?user=u&password=******",
				DataSourceRegistry.maskUrl("jdbc:mysql://host/db?user=u&password=secret"));
		assertEquals("jdbc:mysql://host/db?PWD=******",
				DataSourceRegistry.maskUrl("jdbc:mysql://host/db?PWD=secret"));
	}

	@Test
	public void passwordInUserInfoShouldBeMasked() {
		assertEquals("jdbc:mysql://user:******@host/db",
				DataSourceRegistry.maskUrl("jdbc:mysql://user:secret@host/db"));
		assertEquals(null, DataSourceRegistry.maskUrl(null));
	}

	@Test
	public void passwordInOracleThinShouldBeMasked() {
		assertEquals("jdbc:oracle:thin:scott/******@host:1521:orcl",
				DataSourceRegistry.maskUrl("jdbc:oracle:thin:scott/tiger@host:1521:orcl"));
		assertEquals("jdbc:oracle:thin:scott/******@//host:1521/service",
				DataSourceRegistry.maskUrl("jdbc:oracle:thin:scott/tiger@//host:1521/service"));
		// 无内嵌口令的thin URL不受影响
		assertEquals("jdbc:oracle:thin:@//host:1521/service",
				DataSourceRegistry.maskUrl("jdbc:oracle:thin:@//host:1521/service"));
		assertEquals("jdbc:oracle:thin:@host:1521:orcl",
				DataSourceRegistry.maskUrl("jdbc:oracle:thin:@host:1521:orcl"));
	}

	@Test
	public void unnamedShouldNotOverwriteNumericName() {
		// 显式命名"0"在前,无名在后:两者共存不覆盖
		DataSourceRegistry registry = new DataSourceRegistry();
		registry.register("0", model("jdbc:mysql://host/named"));
		registry.register(null, model("jdbc:mysql://host/unnamed"));
		assertEquals(2, registry.size());
		assertTrue(registry.contains("0"));
		// 无名在前,显式命名"0"在后:同样不覆盖
		DataSourceRegistry reverse = new DataSourceRegistry();
		reverse.register("", model("jdbc:mysql://host/unnamed"));
		reverse.register("0", model("jdbc:mysql://host/named"));
		assertEquals(2, reverse.size());
		assertTrue(reverse.contains("0"));
	}

	private static DataSourceModel model(String url) {
		DataSourceModel model = new DataSourceModel();
		model.setUrl(url);
		return model;
	}

	@Test
	public void unnamedResolutionMustNotFallBackToNumericZero() {
		// 匿名注册键是__unnamed_N,与显式命名"0"的数据源无关;多数据源时未命名任务不得连到"0"
		DataSourceRegistry registry = new DataSourceRegistry();
		registry.register("0", model("jdbc:mysql://host/named-zero"));
		registry.register(null, model("jdbc:mysql://host/unnamed"));
		assertNull(registry.resolveConfig(""));
		assertNull(registry.resolveConfig(null));
		assertEquals("jdbc:mysql://host/named-zero", registry.resolveConfig("0").getUrl());
		assertEquals("jdbc:mysql://host/unnamed", registry.resolveConfig("__unnamed_1").getUrl());
		assertNull(registry.resolveConfig("missing"));
		// 只有单个数据源时才允许未命名缺省匹配(不论其显式名是什么)
		DataSourceRegistry single = new DataSourceRegistry();
		single.register("only", model("jdbc:mysql://host/only"));
		assertEquals("jdbc:mysql://host/only", single.resolveConfig("").getUrl());
	}

	@Test
	public void openUnnamedShouldUseTheOnlyDatasource() throws Exception {
		DataSourceRegistry registry = new DataSourceRegistry();
		DataSourceModel model = h2Model("jdbc:h2:mem:registry_single;DB_CLOSE_DELAY=-1");
		registry.register(null, model);
		try (DbSession session = registry.open("", Logger.getLogger("registry-test")).orElseThrow()) {
			assertEquals(model.getUrl(), session.getConfig().getUrl());
		}
	}

	@Test
	public void openUnnamedWithMultipleDatasourcesShouldReturnEmpty() throws Exception {
		// 正常XML配置由XmlConfigParser.validate拦截;直接API调用也必须明确失败,不能静默选"0"
		DataSourceRegistry registry = new DataSourceRegistry();
		registry.register("0", h2Model("jdbc:h2:mem:registry_zero;DB_CLOSE_DELAY=-1"));
		registry.register(null, h2Model("jdbc:h2:mem:registry_unnamed;DB_CLOSE_DELAY=-1"));
		assertTrue(registry.open("", Logger.getLogger("registry-test")).isEmpty());
	}

	@Test
	public void nameTrimmingShouldBeConsistentAcrossRegisterContainsAndResolve() throws Exception {
		// 带首尾空格的注册名与任务引用名必须同口径:不得validate(contains)通过却open落空
		DataSourceRegistry registry = new DataSourceRegistry();
		registry.register(" demo ", h2Model("jdbc:h2:mem:registry_trim;DB_CLOSE_DELAY=-1"));
		assertTrue(registry.contains("demo"));
		assertTrue(registry.contains(" demo "));
		assertEquals("jdbc:h2:mem:registry_trim;DB_CLOSE_DELAY=-1", registry.resolveConfig("demo").getUrl());
		assertEquals("jdbc:h2:mem:registry_trim;DB_CLOSE_DELAY=-1", registry.resolveConfig(" demo ").getUrl());
		try (DbSession session = registry.open("demo", Logger.getLogger("registry-test")).orElseThrow()) {
			assertEquals("jdbc:h2:mem:registry_trim;DB_CLOSE_DELAY=-1", session.getConfig().getUrl());
		}
		// 纯空白名按无名注册,单数据源时缺省匹配仍生效
		DataSourceRegistry blank = new DataSourceRegistry();
		blank.register("   ", model("jdbc:mysql://host/blank"));
		assertEquals(1, blank.size());
		assertEquals("jdbc:mysql://host/blank", blank.resolveConfig("").getUrl());
	}

	private static DataSourceModel h2Model(String url) {
		DataSourceModel model = model(url);
		model.setDriver("org.h2.Driver");
		model.setUsername("sa");
		model.setPassword("");
		return model;
	}
}
