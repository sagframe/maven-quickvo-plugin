package org.sagacity.quickvo.datasource;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.logging.Logger;

import org.sagacity.quickvo.model.DataSourceModel;
import org.sagacity.quickvo.utils.Msg;

/**
 * 单个任务的数据库会话:连接+数据源配置+识别出的数据库类型,随任务创建和关闭。
 *
 * @author zhongxuchen
 */
public class DbSession implements AutoCloseable {
	private static final Logger logger = Logger.getLogger("sagacity.quickvo");
	/** schema/catalog纠错只取前50个用于匹配;IoTDB省略schema时的回退校验必须读完整清单 */
	private static final int SCHEMA_PROBE_LIMIT = 50;
	private final Connection connection;
	private final DataSourceModel config;
	private final DbType dbType;
	/** 按数据库类型容错归一后的catalog(供元数据提取使用) */
	private final String catalog;
	/** 按数据库类型容错归一后的schema(供元数据提取使用) */
	private final String schema;

	public DbSession(Connection connection, DataSourceModel config) throws SQLException {
		this.connection = connection;
		this.config = config;
		// URL schema特征优先于产品名(衍生库产品名普遍误报母产品)
		this.dbType = DbType.resolve(config.getUrl(), connection.getMetaData().getDatabaseProductName(),
				majorVersion(connection));
		// IoTDB在URL指定库、未显式配置schema时须将connection.getSchema()与实际库清单核对;
		// 若沿用50条截断,库超过50个且目标库排在截断之外时会把合法库误判为非法并清空schema
		int schemaProbeLimit = dbType == DbType.IOTDB ? Integer.MAX_VALUE : SCHEMA_PROBE_LIMIT;
		java.util.List<String> availableSchemas = listAvailableSchemas(connection, schemaProbeLimit);
		String[] normalized = SchemaCatalogNormalizer.normalize(dbType, config.getCatalog(), config.getSchema(),
				availableSchemas);
		if (dbType == DbType.IOTDB && normalized[1] == null) {
			// URL 已选数据库时驱动 connection.getSchema() 正好返回该数据库名;不配置 schema 也能取元数据。
			// URL 未选库时驱动会回显查询串(如"?sql_dialect=table"),须命中库内实际清单才采信
			String matched = matchSchema(currentSchema(connection), availableSchemas);
			if (matched != null) {
				normalized[0] = null;
				normalized[1] = matched;
			}
		}
		this.catalog = normalized[0];
		this.schema = normalized[1];
	}

	/**
	 * 归一化后的catalog(方言语义:仅mysql系/sqlserver/db2有值,其它类型归一为null)
	 */
	public String getCatalog() {
		return catalog;
	}

	/**
	 * 归一化后的schema(方言语义:oracle/dm系大写,pg系按库内实际大小写,mysql系归一为null)
	 */
	public String getSchema() {
		return schema;
	}

	/** 数据库实际可用的schema清单(探测大小写纠错用);limit用于避免普通库清单过大 */
	private static java.util.List<String> listAvailableSchemas(Connection conn, int limit) {
		java.util.List<String> schemas = new java.util.ArrayList<>();
		try (java.sql.ResultSet rs = conn.getMetaData().getSchemas()) {
			while (rs.next() && schemas.size() < limit) {
				schemas.add(rs.getString(1));
			}
		} catch (Exception e) {
			// 部分驱动不支持,忽略(保持原样配置)
		}
		return schemas;
	}

	private static int majorVersion(Connection conn) {
		try {
			return conn.getMetaData().getDatabaseMajorVersion();
		} catch (Exception e) {
			return -1;
		}
	}

	private static String currentSchema(Connection conn) {
		try {
			String schema = conn.getSchema();
			return (schema == null || schema.trim().isEmpty()) ? null : schema.trim();
		} catch (Exception e) {
			return null;
		}
	}

	/** 驱动回显的库名须命中库内实际清单(清单探测不到时无法校验,按原样采信) */
	private static String matchSchema(String schema, java.util.List<String> availableSchemas) {
		if (schema == null) {
			return null;
		}
		if (availableSchemas.isEmpty()) {
			return schema;
		}
		for (String candidate : availableSchemas) {
			if (schema.equalsIgnoreCase(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	public Connection getConnection() {
		return connection;
	}

	public DatabaseMetaData meta() throws SQLException {
		return connection.getMetaData();
	}

	public DataSourceModel getConfig() {
		return config;
	}

	public DbType getDbType() {
		return dbType;
	}

	/** 连接url是否为polardb(polardb兼容mysql/oracle协议但缺专用系统表,需回退通用JDBC元数据) */
	public boolean isPolardb() {
		return config.getUrl() != null && config.getUrl().toLowerCase(java.util.Locale.ROOT).contains("polardb");
	}

	@Override
	public void close() {
		try {
			if (connection != null && !connection.isClosed()) {
				connection.close();
			}
		} catch (Exception e) {
			logger.warning(Msg.get("关闭数据库连接失败:", "Failed to close database connection: ") + e.getMessage());
		}
	}
}
