/**
 * 
 */
package org.sagacity.quickvo.model;

import java.io.Serializable;
import java.util.List;

/**
 * @project sagacity-quickvo
 * @description 数据库表Meta信息
 * @author zhongxuchen
 * @version v1.0,Date:2009-2-24
 */
public class TableMeta implements Serializable {
	/**
	 * 
	 */
	private static final long serialVersionUID = 2472018681037095103L;

	/**
	 * 表名
	 */
	private String tableName;

	/**
	 * 别名
	 */
	private String tableAlias;

	/**
	 * 表名注释
	 */
	private String tableRemark;

	/**
	 * 数据库schema
	 */
	private String schema;

	/**
	 * 是视图还是table
	 */
	private String tableType;

	/**
	 * 字段信息
	 */
	private List<TableColumnMeta> colMetas;

	public String getTableAlias() {
		return tableAlias;
	}

	public void setTableAlias(String tableAlias) {
		this.tableAlias = tableAlias;
	}

	public String getTableType() {
		return tableType;
	}

	public void setTableType(String tableType) {
		this.tableType = tableType;
	}

	public List<TableColumnMeta> getColMetas() {
		return colMetas;
	}

	public void setColMetas(List<TableColumnMeta> colMetas) {
		this.colMetas = colMetas;
	}

	public String getTableName() {
		return tableName;
	}

	public void setTableName(String tableName) {
		this.tableName = tableName;
	}

	public String getTableRemark() {
		return tableRemark;
	}

	public void setTableRemark(String tableRemark) {
		// 保留数据库原始表备注(含双引号/反斜杠);注解转义由QuickVoRunner统一调用escapeComment完成。
		// 历史上在此把双引号替换成单引号,会导致表备注内容与库内不一致(字段备注却保留双引号)
		this.tableRemark = tableRemark;
	}

	public String getSchema() {
		return schema;
	}

	public void setSchema(String schema) {
		this.schema = schema;
	}
}
