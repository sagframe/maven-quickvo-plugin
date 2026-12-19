package org.sagacity.quickvo.dialect;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.sagacity.quickvo.datasource.DbSession;
import org.sagacity.quickvo.datasource.DbType;
import org.sagacity.quickvo.model.TableColumnMeta;

/**
 * Apache IoTDB 2.0 表模型(table model)元数据方言。
 *
 * 已验证 iotdb-jdbc 2.0.12 在正确传入 schema(=数据库名) 时 getTables/getColumns/getPrimaryKeys
 * 可用,注释(REMARKS)也由驱动返回;但 getColumns 对非 TIME 列统一返回 NULLABLE=2(unknown),
 * 而 JdbcDialect 只认 NULLABLE==1,导致 TAG/ATTRIBUTE/FIELD 全被误判为非空。这里通过
 * information_schema.columns.category 纠正:TIME 不可空,其余列可空。
 *
 * 另外驱动 getPrimaryKeys 的 PK_NAME 返回合成值 "PRIMARY",IoTDB 实际没有该命名主键约束,
 * getPkConstraint 返回 null 避免生成 @Entity(pk_constraint="PRIMARY")。
 */
public class IoTDBDialect extends JdbcDialect {

	public IoTDBDialect(DbType dbType) {
		super(dbType);
	}

	@Override
	public List<TableColumnMeta> getColumns(DbSession db, String tableName, boolean toUpperCase)
			throws SQLException {
		List<TableColumnMeta> columns = super.getColumns(db, tableName, toUpperCase);
		if (columns == null || columns.isEmpty()) {
			return columns;
		}
		Map<String, String> categories = new HashMap<>();
		String sql = "select column_name, category from information_schema.columns where database = ? and table_name = ?";
		try (PreparedStatement pst = db.getConnection().prepareStatement(sql)) {
			pst.setString(1, db.getSchema());
			pst.setString(2, tableName);
			try (ResultSet rs = pst.executeQuery()) {
				while (rs.next()) {
					categories.put(rs.getString(1).toLowerCase(Locale.ROOT), rs.getString(2));
				}
			}
		} catch (SQLException e) {
			logger.warning("IoTDB information_schema.columns category query failed, keep JDBC nullability: table="
					+ tableName + ", " + e.getMessage());
			return columns;
		}
		for (TableColumnMeta column : columns) {
			String category = categories.get(column.getColName().toLowerCase(Locale.ROOT));
			if (category != null) {
				// TAG/ATTRIBUTE/FIELD 均可为 NULL;仅 TIME 列不可空
				column.setNullable(!"TIME".equalsIgnoreCase(category.trim()));
			}
		}
		return columns;
	}

	@Override
	public String getPkConstraint(DbSession db, String tableName) {
		return null;
	}
}
