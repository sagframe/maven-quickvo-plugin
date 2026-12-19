package org.sagacity.quickvo.dialect;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.utils.Msg;

/**
 * impala方言:主键信息通过DESCRIBE提取。
 *
 * @author zhongxuchen
 */
public class ImpalaDialect extends JdbcDialect {

	public ImpalaDialect(DbType dbType) {
		super(dbType);
	}

	@Override
	public List<String> getPrimaryKeys(DbSession db, String tableName) throws SQLException {
		try (Statement st = db.getConnection().createStatement();
				ResultSet rs = st.executeQuery("DESCRIBE " + quoteIdentifier(tableName))) {
			// DESCRIBE仅Kudu表返回primary_key列(官方文档),非Kudu表无主键概念:
			// 按列存在性静默返回空,不以异常为控制流逐表刷warning
			if (!hasColumn(rs, "primary_key")) {
				return new ArrayList<>();
			}
			List<String> result = new ArrayList<>();
			while (rs.next()) {
				if (rs.getBoolean("PRIMARY_KEY")) {
					result.add(rs.getString("NAME"));
				}
			}
			return result;
		} catch (Exception e) {
			// DESCRIBE执行失败并非"非Kudu表无主键"的正常空结果(后者在上方按列存在性返回空),
			// 交给MetadataReader按驱动不支持/真实错误分类,避免权限或连接故障被静默当作无主键
			if (e instanceof SQLException) {
				throw (SQLException) e;
			}
			throw new SQLException(Msg.get("提取表:", "Extract table: ") + tableName
					+ Msg.get(" 主键信息失败:", " failed to extract primary keys: ") + e.getMessage(), e);
		}
	}

	private static boolean hasColumn(ResultSet rs, String label) throws SQLException {
		java.sql.ResultSetMetaData meta = rs.getMetaData();
		for (int i = 1; i <= meta.getColumnCount(); i++) {
			if (label.equalsIgnoreCase(meta.getColumnLabel(i))) {
				return true;
			}
		}
		return false;
	}

	/** impala标识符反引号转义;schema.table逐段包裹 */
	private static String quoteIdentifier(String tableName) {
		String[] parts = tableName.split("\\.");
		StringBuilder quoted = new StringBuilder();
		for (String part : parts) {
			if (quoted.length() > 0) {
				quoted.append('.');
			}
			quoted.append('`').append(part.replace("`", "``")).append('`');
		}
		return quoted.toString();
	}

	@Override
	public String getPkConstraint(DbSession db, String tableName) {
		return null;
	}
}
