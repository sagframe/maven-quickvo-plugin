package org.sagacity.quickvo.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.quickvo.model.CascadeModel;
import org.sagacity.quickvo.model.QuickModel;
import org.sagacity.quickvo.model.QuickVO;
import org.sagacity.quickvo.model.TableConstractModel;

/**
 * 级联删除语义单测:JDBC DELETE_RULE(0=CASCADE,1=RESTRICT,3=NO ACTION)必须归一为
 * 模板通道的布尔语义(1=级联删除子表),仅ON DELETE CASCADE推导delete=true;
 * cascade配置的delete为三态(null=未配置,跟随外键;true/false显式覆盖),
 * 避免"仅为配置load/orderBy"的cascade条目把RESTRICT外键误开成级联删除
 */
public class CascadeResolverTest {

	@Test
	public void restrictAndNoActionMustNotCascadeDelete() {
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyRestrict));
		exportKeys.add(exportKey("QUICKVO_TRADE", java.sql.DatabaseMetaData.importedKeyNoAction));
		exportKeys.add(exportKey("QUICKVO_BILL", java.sql.DatabaseMetaData.importedKeySetNull));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(), null);
		assertEquals(0, byTable(quickVO, "QUICKVO_ORDER").getDeleteRule());
		assertEquals(0, byTable(quickVO, "QUICKVO_TRADE").getDeleteRule());
		assertEquals(0, byTable(quickVO, "QUICKVO_BILL").getDeleteRule());
	}

	@Test
	public void onDeleteCascadeMustCascadeDelete() {
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyCascade));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(), null);
		assertEquals(1, byTable(quickVO, "QUICKVO_ORDER").getDeleteRule());
	}

	@Test
	public void cascadeConfigWithoutDeleteShouldFollowFkRule() {
		// 未写delete(如只为配置load/orderBy):保持外键推导结果,不得默认打开级联删除
		CascadeModel orderCascade = cascade("QUICKVO_ORDER", null);
		orderCascade.setLoad("STATUS=1");
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyRestrict));
		exportKeys.add(exportKey("QUICKVO_TRADE", java.sql.DatabaseMetaData.importedKeyCascade));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(),
				List.of(orderCascade, cascade("QUICKVO_TRADE", null)));
		assertEquals(0, byTable(quickVO, "QUICKVO_ORDER").getDeleteRule());
		assertEquals(1, byTable(quickVO, "QUICKVO_TRADE").getDeleteRule());
		// 未显式配置delete的条目(false/true均来自外键推导)不带显式标记
		assertEquals(false, byTable(quickVO, "QUICKVO_ORDER").isDeleteRuleExplicit());
		assertEquals(false, byTable(quickVO, "QUICKVO_TRADE").isDeleteRuleExplicit());
		// cascade条目的其它配置(load)仍正常生效
		assertEquals("STATUS=1", byTable(quickVO, "QUICKVO_ORDER").getLoad());
	}

	@Test
	public void cascadeConfigShouldOverrideFkRule() {
		// 配置显式delete=true:RESTRICT外键也级联删除(应用层主动决策)
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyRestrict));
		exportKeys.add(exportKey("QUICKVO_TRADE", java.sql.DatabaseMetaData.importedKeyCascade));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(),
				List.of(cascade("QUICKVO_ORDER", true), cascade("QUICKVO_TRADE", false)));
		assertEquals(1, byTable(quickVO, "QUICKVO_ORDER").getDeleteRule());
		// 配置显式delete=false:CASCADE外键也不级联删除
		assertEquals(0, byTable(quickVO, "QUICKVO_TRADE").getDeleteRule());
		// 显式配置要标记出来,模板才能写回delete=false供下次重生成继续继承
		assertEquals(true, byTable(quickVO, "QUICKVO_ORDER").isDeleteRuleExplicit());
		assertEquals(true, byTable(quickVO, "QUICKVO_TRADE").isDeleteRuleExplicit());
	}

	@Test
	public void multiColumnFkMergeKeepsBooleanSemantics() {
		// 同一子表多列外键合并:第二列走merge路径,布尔语义不被原始规则覆盖
		TableConstractModel first = exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyRestrict);
		first.setPkColName("STAFF_ID");
		first.setPkRefColName("STAFF_ID");
		TableConstractModel second = exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyCascade);
		second.setPkColName("STAFF_CODE");
		second.setPkRefColName("STAFF_CODE");
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(first);
		exportKeys.add(second);
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(), null);
		assertEquals(0, byTable(quickVO, "QUICKVO_ORDER").getDeleteRule());
	}

	@Test
	public void childClassNameShouldStripUnderscoreSubstr() {
		// 级联子表类名与实体命名规则一致:SAG_ 前缀必须在原始表名上剥离
		QuickModel quickModel = quickModel();
		quickModel.setEntitySubstr("SAG_");
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("SAG_STAFF_LOG", java.sql.DatabaseMetaData.importedKeyRestrict));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel, null);
		assertEquals("StaffLog", byTable(quickVO, "SAG_STAFF_LOG").getPkRefTableJavaName());
	}

	@Test
	public void exportTablesShouldBeFilteredByTaskMatchedTables() {
		// 子集生成:子表不在本任务include范围时,其实体类不会被本任务生成,
		// 若仍输出@OneToMany会import不存在的类;默认只保留本任务匹配到的子表
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyCascade));
		exportKeys.add(exportKey("QUICKVO_LOG", java.sql.DatabaseMetaData.importedKeyCascade));
		List<TableConstractModel> filtered = CascadeResolver.filterExportTablesByMatched(exportKeys,
				java.util.Set.of("quickvo_order"));
		assertEquals(1, filtered.size());
		assertEquals("QUICKVO_ORDER", filtered.get(0).getPkRefTableName());
		// matchedTables为null表示不过滤(兼容历史行为)
		assertEquals(2, CascadeResolver.filterExportTablesByMatched(exportKeys, null).size());
	}

	private static TableConstractModel exportKey(String refTable, int deleteRule) {
		TableConstractModel model = new TableConstractModel();
		model.setPkRefTableName(refTable);
		model.setPkColName("STAFF_ID");
		model.setPkRefColName("STAFF_ID");
		model.setDeleteRule(deleteRule);
		return model;
	}

	private static CascadeModel cascade(String tableName, Boolean delete) {
		CascadeModel model = new CascadeModel();
		model.setTableName(tableName);
		model.setDelete(delete);
		return model;
	}

	private static QuickModel quickModel() {
		QuickModel quickModel = new QuickModel();
		quickModel.setHasEntity(true);
		quickModel.setEntityName("#{subName}");
		return quickModel;
	}

	private static TableConstractModel byTable(QuickVO quickVO, String refTable) {
		for (Object export : quickVO.getExportTables()) {
			TableConstractModel model = (TableConstractModel) export;
			if (refTable.equalsIgnoreCase(model.getPkRefTableName())) {
				return model;
			}
		}
		throw new AssertionError("export table not found: " + refTable);
	}

	@Test
	public void nullRefTableShouldBeSkippedWithoutNpe() {
		// 个别驱动getExportedKeys返回空PKTABLE_NAME(include-external=true时不过滤):
		// null条目无法构造OneToMany,须跳过而非NPE中断任务
		List<TableConstractModel> exportKeys = new ArrayList<>();
		exportKeys.add(exportKey(null, java.sql.DatabaseMetaData.importedKeyRestrict));
		exportKeys.add(exportKey("QUICKVO_ORDER", java.sql.DatabaseMetaData.importedKeyRestrict));
		QuickVO quickVO = new QuickVO();
		CascadeResolver.processExportTables(quickVO, exportKeys, quickModel(),
				List.of(cascade("QUICKVO_ORDER", null)));
		assertEquals(1, quickVO.getExportTables().size());
		assertEquals("QUICKVO_ORDER", byTable(quickVO, "QUICKVO_ORDER").getPkRefTableName());
	}
}
