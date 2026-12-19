package org.sagacity.quickvo.datasource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.utils.Msg;

/**
 * 数据源注册表:quickvo.xml中的datasource定义按name登记,任务按名开启会话。
 * 替代原DBHelper中的static dbMaps/conn/dbConfig。
 *
 * @author zhongxuchen
 */
public class DataSourceRegistry {
	private final Map<String, DataSourceModel> dataSources = new LinkedHashMap<>();

	public void register(String name, DataSourceModel config) {
		String key = normalize(name);
		dataSources.put(key.isEmpty() ? unnamedKey() : key, config);
	}

	/** 名称统一trim:register/contains/resolveConfig口径一致,带空格名称不得validate通过却open落空 */
	private static String normalize(String name) {
		return name == null ? "" : name.trim();
	}

	/**
	 * 无名数据源键用__unnamed_前缀而非数字序号:历史用size()作键会与显式命名"0"/"1"的
	 * 数据源相互覆盖(静默连错库);前缀键避开数字名空间,循环再避开已占用的同名键
	 */
	private String unnamedKey() {
		int idx = dataSources.size();
		while (dataSources.containsKey("__unnamed_" + idx)) {
			idx++;
		}
		return "__unnamed_" + idx;
	}

	public boolean isEmpty() {
		return dataSources.isEmpty();
	}

	public boolean contains(String name) {
		return dataSources.containsKey(normalize(name));
	}

	/** 已注册数据源数量(datasource属性缺省匹配仅允许单数据源场景) */
	public int size() {
		return dataSources.size();
	}

	/**
	 * 解析任务引用的数据源配置:显式名称trim后精确匹配;未命名仅在"只定义了一个数据源"时
	 * 允许缺省匹配。不能再用硬编码"0"查表——匿名注册键是__unnamed_N,而显式命名为
	 * "0"的数据源与未命名任务没有关系,硬编码会把未命名任务静默连到名为"0"的库
	 */
	DataSourceModel resolveConfig(String name) {
		String key = normalize(name);
		if (!key.isEmpty()) {
			return dataSources.get(key);
		}
		return dataSources.size() == 1 ? dataSources.values().iterator().next() : null;
	}

	/**
	 * 打开指定数据源会话;name为空且只定义了一个数据源时允许缺省匹配
	 */
	public Optional<DbSession> open(String name, Logger logger) throws Exception {
		DataSourceModel config = resolveConfig(name);
		if (config == null) {
			logger.info(Msg.get("数据库名称:", "Database name: ") + name
					+ Msg.get("不在dataSource定义的名单中,请检查<task datasource=\"", " not in datasource definitions, check <task datasource=\"") + name
					+ Msg.get("\" 跟<datasource name=\"定义值\"> 的一致性", "\" vs <datasource name=\">"));
			return Optional.empty();
		}
		logger.info(Msg.get("开始连接数据库:","Connecting database:") + name + Msg.get(",url:",", url:") + maskUrl(config.getUrl()));
		try {
			Class.forName(config.getDriver());
			Connection conn = DriverManager.getConnection(config.getUrl(), config.getUsername(), config.getPassword());
			try {
				return Optional.of(new DbSession(conn, config));
			} catch (Exception constructFail) {
				// DbSession构造中getMetaData等失败时必须关闭连接,否则句柄泄漏直至GC
				try {
					conn.close();
				} catch (Exception ignore) {
				}
				throw constructFail;
			}
		} catch (ClassNotFoundException cnfe) {
			logger.info(Msg.get("数据库驱动未能加载,请在插件<dependencies>中配置对应数据库驱动依赖!驱动:"," JDBC driver not found, declare it in plugin <dependencies>! Driver: ") + config.getDriver());
			throw cnfe;
		} catch (SQLException se) {
			logger.info(Msg.get("获取数据库连接失败!url:"," Failed to get connection! url: ") + maskUrl(config.getUrl()));
			throw se;
		}
	}

	/**
	 * 隐去连接URL中的口令:查询参数password/pwd、userinfo(user:pass@host)以及
	 * oracle旧式thin内嵌口令(jdbc:oracle:thin:user/pass@host),避免口令随日志写入控制台与quickvo.log
	 */
	static String maskUrl(String url) {
		if (url == null) {
			return null;
		}
		String masked = url.replaceAll("(?i)([?&;](?:password|pwd)=)[^&;]*", "$1******");
		masked = masked.replaceAll("(?i)(//[^/:@\\s]+:)[^@/\\s]*@", "$1******@");
		return masked.replaceAll("(?i)(jdbc:oracle:thin:[^/@\\s]+/)[^@\\s]*@", "$1******@");
	}
}
