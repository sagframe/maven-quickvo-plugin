package org.sagacity.quickvo.model;

import org.sagacity.quickvo.utils.StringUtil;

/**
 * 索引信息
 * 
 * @author zhong
 *
 */
public class IndexModel {
	/**
	 * 索引名称
	 */
	private String indexName;

	/**
	 * 表名称
	 */
	private String tableName;

	/**
	 * 是否唯一索引
	 */
	private Boolean isUnique;

	/**
	 * 对应列
	 */
	private String[] columns;

	/**
	 * 排序类型
	 */
	private String[] sortTypes;

	public String getIndexName() {
		return indexName;
	}

	public void setIndexName(String indexName) {
		this.indexName = indexName;
	}

	public String getTableName() {
		return tableName;
	}

	public void setTableName(String tableName) {
		this.tableName = tableName;
	}

	public Boolean getIsUnique() {
		return isUnique;
	}

	public void setIsUnique(Boolean isUnique) {
		this.isUnique = isUnique;
	}

	public String[] getColumns() {
		return columns;
	}

	public void setColumns(String[] columns) {
		this.columns = columns;
	}

	public String[] getSortTypes() {
		return sortTypes;
	}

	public void setSortTypes(String[] sortTypes) {
		this.sortTypes = sortTypes;
	}

	public String getColumnsAry() {
		String result = "";
		if (columns == null || columns.length == 0) {
			return result;
		}
		for (int i = 0; i < columns.length; i++) {
			if (i > 0) {
				result = result.concat(",");
			}
			// 表达式索引的COLUMN_NAME可能为null(方言侧已跳过,此处防御避免columnsAry渲染NPE);
			// 列名按Java字符串字面量转义,含引号/反斜杠的标识符不得产出非法注解
			result = result.concat("\"")
					.concat(StringUtil.escapeJavaString(columns[i] == null ? "" : columns[i])).concat("\"");
		}
		return result;
	}

	public String getSortTypesAry() {
		String result = "";
		if (sortTypes == null || sortTypes.length == 0) {
			return result;
		}
		for (int i = 0; i < sortTypes.length; i++) {
			if (i > 0) {
				result = result.concat(",");
			}
			if (sortTypes[i] == null) {
				result = result.concat("null");
			} else {
				result = result.concat("\"").concat(StringUtil.escapeJavaString(sortTypes[i])).concat("\"");
			}
		}
		return result;
	}

}
