package org.sagacity.quickvo.metadata;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.dialect.Dialects;
import org.sagacity.quickvo.dialect.MetadataDialect;
import org.sagacity.quickvo.model.IndexModel;
import org.sagacity.quickvo.model.TableColumnMeta;
import org.sagacity.quickvo.model.TableConstractModel;
import org.sagacity.quickvo.model.TableMeta;
import org.sagacity.quickvo.utils.StringUtil;
import org.sagacity.quickvo.utils.Msg;

/**
 * 数据库元数据读取门面:组合方言完成表/列/主键/外键/索引信息提取,并按任务include/exclude过滤表。
 * 一个任务一个实例,替代原DBHelper的static连接模式。
 *
 * @author zhongxuchen
 */
public class MetadataReader {
	private final Logger logger;
	private final DbSession session;
	private final MetadataDialect dialect;
	/** 元数据提取失败的错误收集器(为null时仅告警);主键/外键/索引提取失败必须令构建失败 */
	private final java.util.function.Consumer<String> errorSink;

	/**
	 * JDBC外键行的结构化去重键:约束名/列名可包含任意字符(如"|"),字符串拼接会产生
	 * 不同外键映射到同一键的碰撞;另外导出方向必须包含子表名——JDBC约束名只要求
	 * "表内唯一",不同子表可以各有一个同名约束,缺子表名会把后一个子表静默去重丢弃
	 */
	private record FkRowKey(String fkTable, String fkName, String fkColumn, String pkTable, String pkColumn) {
	}

	private static FkRowKey fkRowKey(ResultSet rs) throws SQLException {
		return new FkRowKey(rs.getString("FKTABLE_NAME"), rs.getString("FK_NAME"), rs.getString("FKCOLUMN_NAME"),
				rs.getString("PKTABLE_NAME"), rs.getString("PKCOLUMN_NAME"));
	}

	public MetadataReader(DbSession session, Logger logger) {
		this(session, logger, null);
	}

	public MetadataReader(DbSession session, Logger logger, java.util.function.Consumer<String> errorSink) {
		this.session = session;
		this.logger = logger;
		this.dialect = Dialects.of(session);
		this.errorSink = errorSink;
	}

	/**
	 * 主键/外键/索引提取失败的处理:驱动不支持属能力缺失,按空集+告警处理;其它异常(权限、连接、
	 * 驱动缺陷)必须记为错误令构建失败——静默降级会产出缺@Id/@OneToMany/@Index的实体且构建仍成功
	 */
	private void onExtractFailure(String tableName, String what, Exception e) {
		String message = Msg.get("提取表:", "Extract table: ") + tableName + what + e.getMessage();
		if (isUnsupported(e)) {
			logger.warning(message + Msg.get("(驱动不支持,已按空处理)", " (not supported by the driver, treated as empty)"));
			return;
		}
		logger.severe(message);
		if (errorSink != null) {
			errorSink.accept(message);
		}
	}

	/** 驱动不支持该元数据能力(SQLFeatureNotSupportedException或SQLState 0A类) */
	private static boolean isUnsupported(Exception e) {
		if (e instanceof java.sql.SQLFeatureNotSupportedException) {
			return true;
		}
		if (e instanceof SQLException) {
			String state = ((SQLException) e).getSQLState();
			return state != null && state.startsWith("0A");
		}
		return false;
	}

	public DbType getDbType() {
		return session.getDbType();
	}

	/** 方言名称(类型映射第4列匹配用) */
	public String getDBDialect() {
		return session.getDbType().dialectName();
	}

	/**
	 * 获取符合include/exclude正则的表和视图
	 */
	public List<TableMeta> getTableAndView(String[] includes, String[] excludes) throws SQLException {
		// 只展示实际配置的schema/catalog,避免null段造成误导
		List<String> scopes = new ArrayList<>(2);
		if (session.getSchema() != null) {
			scopes.add("schema=" + session.getSchema());
		}
		if (session.getCatalog() != null) {
			scopes.add("catalog=" + session.getCatalog());
		}
		logger.info(Msg.get("提取数据库表,范围:{", "Listing tables in ") + String.join(", ", scopes)
				+ Msg.get("},数据库类型:", " (database: ") + session.getDbType() + ")");
		List<TableMeta> tables = new ArrayList<>();
		for (TableMeta tableMeta : dialect.listTables(session)) {
			String tableName = tableMeta.getTableName();
			boolean include = includes == null || includes.length == 0;
			if (!include) {
				for (String pattern : includes) {
					if (StringUtil.matches(tableName, pattern)) {
						include = true;
						break;
					}
				}
			}
			if (include && excludes != null && excludes.length > 0) {
				for (String pattern : excludes) {
					if (StringUtil.matches(tableName, pattern)) {
						include = false;
						break;
					}
				}
			}
			if (include) {
				tables.add(tableMeta);
			}
		}
		checkDuplicateTables(tables);
		return tables;
	}

	/**
	 * 同名表检测:未配置schema/catalog时JDBC会返回多个schema的同名表;即使配置了schema,
	 * 大小写敏感的库(如PostgreSQL引号标识符)也可能存在仅大小写不同的表。两种情况下
	 * 列提取可能查错表、产物按类名落盘会互相覆盖,必须提前拦截
	 */
	static void checkDuplicateTables(List<TableMeta> tables) throws SQLException {
		java.util.Set<String> seen = new java.util.HashSet<>();
		for (TableMeta tableMeta : tables) {
			String tableName = tableMeta.getTableName();
			// 按忽略大小写判重:类名派生会把"FOO"/"foo"都折叠成Foo,不拦截会在
			// 大小写不敏感文件系统/同名类上互相覆盖(表名本身仍按原始大小写输出)
			String key = tableName == null ? null : tableName.toLowerCase(java.util.Locale.ROOT);
			if (!seen.add(key)) {
				throw new SQLException(Msg.get("匹配到同名表[", "Duplicate table name [") + tableName
						+ Msg.get("]:表名忽略大小写重复(跨schema同名或仅大小写不同的表)会导致列提取错乱与产物互相覆盖,"
								+ "请显式配置schema/catalog、收紧include或为同名表改用不同命名!",
								"]: table names duplicate ignoring case (same name across schemas or case-only variants); "
										+ "this corrupts column extraction and overwrites output; configure schema/catalog, "
										+ "narrow the include, or rename the tables!"));
			}
		}
	}

	/**
	 * 获取表字段信息
	 */
	public List<TableColumnMeta> getTableColumnMeta(String tableName, boolean toUpperCase) throws SQLException {
		return dialect.getColumns(session, tableName, toUpperCase);
	}

	/**
	 * 获取表的外键信息(当前表字段引用其它表主键);行按结构化键去重(部分驱动返回重复行)
	 */
	public List<TableConstractModel> getTableImpForeignKeys(String tableName) {
		try (ResultSet rs = session.meta().getImportedKeys(session.getCatalog(),
				session.getSchema(), tableName)) {
			List<TableConstractModel> result = new ArrayList<>();
			if (rs == null) {
				return result;
			}
			java.util.Set<FkRowKey> seen = new java.util.HashSet<>();
			while (rs.next()) {
				if (!seen.add(fkRowKey(rs))) {
					continue;
				}
				TableConstractModel constractModel = new TableConstractModel();
				constractModel.setFkName(rs.getString("FK_NAME"));
				constractModel.setFkRefTableName(rs.getString("PKTABLE_NAME"));
				constractModel.setFkColName(rs.getString("FKCOLUMN_NAME"));
				constractModel.setPkColName(rs.getString("PKCOLUMN_NAME"));
				constractModel.setUpdateRule(rs.getInt("UPDATE_RULE"));
				constractModel.setDeleteRule(rs.getInt("DELETE_RULE"));
				result.add(constractModel);
			}
			return result;
		} catch (Exception e) {
			onExtractFailure(tableName, Msg.get(" 外键信息失败:", " failed to extract foreign keys: "), e);
			return new ArrayList<>();
		}
	}

	/**
	 * 获取表主键被其他表关联的信息(作为其它表的外键);行按结构化键去重,
	 * 键包含子表名(FKTABLE_NAME),不同子表可同名约束不会互相丢弃
	 */
	public List<TableConstractModel> getTableExportKeys(String tableName) {
		try (ResultSet rs = session.meta().getExportedKeys(session.getCatalog(),
				session.getSchema(), tableName)) {
			List<TableConstractModel> result = new ArrayList<>();
			if (rs == null) {
				return result;
			}
			java.util.Set<FkRowKey> seen = new java.util.HashSet<>();
			while (rs.next()) {
				if (!seen.add(fkRowKey(rs))) {
					continue;
				}
				TableConstractModel constractModel = new TableConstractModel();
				constractModel.setPkRefTableName(rs.getString("FKTABLE_NAME"));
				constractModel.setPkColName(rs.getString("PKCOLUMN_NAME"));
				constractModel.setPkRefColName(rs.getString("FKCOLUMN_NAME"));
				constractModel.setUpdateRule(rs.getInt("UPDATE_RULE"));
				constractModel.setDeleteRule(rs.getInt("DELETE_RULE"));
				result.add(constractModel);
			}
			return result;
		} catch (Exception e) {
			onExtractFailure(tableName, Msg.get(" 被外键关联信息失败:", " failed to extract exported keys: "), e);
			return new ArrayList<>();
		}
	}

	/**
	 * 获取表的主键列
	 */
	public List<String> getTablePrimaryKeys(String tableName) {
		try {
			return dialect.getPrimaryKeys(session, tableName);
		} catch (Exception e) {
			onExtractFailure(tableName, Msg.get(" 主键信息失败:", " failed to extract primary keys: "), e);
			return new ArrayList<>();
		}
	}

	/**
	 * 获取表的主键约束名称
	 */
	public String getTablePKConstraint(String tableName) {
		try {
			return dialect.getPkConstraint(session, tableName);
		} catch (Exception e) {
			onExtractFailure(tableName, Msg.get(" 主键约束名称失败:", " failed to extract primary key constraint name: "), e);
			return null;
		}
	}

	/**
	 * 获取表注释(部分数据库JDBC不返回注释时的补充提取)
	 */
	public String getTableRemark(String tableName) {
		try {
			return dialect.getTableRemark(session, tableName);
		} catch (Exception e) {
			logger.warning(Msg.get("提取表:","Extract table: ") + tableName + Msg.get(" 注释失败:"," failed to extract comments: ") + e.getMessage());
			return null;
		}
	}

	/**
	 * 获取表分区策略(非分区表返回null)
	 */
	public org.sagacity.quickvo.dialect.TablePartition getTablePartition(String tableName) {
		try {
			return dialect.getTablePartition(session, tableName);
		} catch (Exception e) {
			logger.warning(Msg.get("提取表:","Extract table: ") + tableName + Msg.get(" 分区策略失败:"," failed to extract partition strategy: ") + e.getMessage());
			return null;
		}
	}

	/**
	 * 获取MPP表引擎元数据(ClickHouse/Doris/StarRocks;非MPP返回null)
	 */
	public org.sagacity.quickvo.dialect.MppTableInfo getMppTableInfo(String tableName) {
		try {
			return dialect.getMppTableInfo(session, tableName);
		} catch (Exception e) {
			logger.warning(Msg.get("提取表:","Extract table: ") + tableName + Msg.get(" MPP引擎元数据失败:"," failed to extract MPP engine metadata: ") + e.getMessage());
			return null;
		}
	}

	/**
	 * 获取表的索引信息(排除主键索引)
	 */
	public List<IndexModel> getIndexInfo(String tableName, String pkName) {
		try {
			return dialect.getIndexInfo(session, tableName, pkName);
		} catch (Exception e) {
			onExtractFailure(tableName, Msg.get(" 索引信息失败:", " failed to extract index info: "), e);
			return new ArrayList<>();
		}
	}

	/**
	 * 列出数据库可用的schema名称(用于配置纠错提示)
	 */
	public List<String> listSchemas() {
		List<String> schemas = new ArrayList<>();
		try (ResultSet rs = session.meta().getSchemas()) {
			while (rs.next() && schemas.size() < 50) {
				schemas.add(rs.getString(1));
			}
		} catch (Exception e) {
			// 部分驱动不支持,忽略
		}
		return schemas;
	}

	/**
	 * 列出数据库可用的catalog名称(用于配置纠错提示)
	 */
	public List<String> listCatalogs() {
		List<String> catalogs = new ArrayList<>();
		try (ResultSet rs = session.meta().getCatalogs()) {
			while (rs.next() && catalogs.size() < 50) {
				catalogs.add(rs.getString(1));
			}
		} catch (Exception e) {
			// 部分驱动不支持,忽略
		}
		return catalogs;
	}

	/** 当前连接的数据库名称 */
	public String currentCatalog() {
		try {
			return session.getConnection().getCatalog();
		} catch (Exception e) {
			return null;
		}
	}
}
