# quickvo-maven-plugin 2.0.9 发版说明

本版本在 2.0.8 基础上新增 Apache IoTDB 2.0 table model 支持，并加强元数据提取失败处理、类型映射匹配与重复生成稳定性。quickvo.xml 配置保持兼容，产物头注释版本号随插件版本更新为 2.0.9，重新生成即可。

## 新增数据库支持

- **Apache IoTDB 2.0 table model**：识别 `jdbc:iotdb:` 且查询参数带 `sql_dialect=table` 的表模型连接（树模型与缺参数的连接不会被误接为表模型）；新增 `IoTDBDialect`、IoTDB 类型映射及真库回归。
- **IoTDB 元数据适配**：schema 语义为数据库名，未配置时从连接回退并校验真实数据库清单；`INT32→Integer`、`INT64→Long`、`FLOAT→Float`、`DOUBLE→Double`、`STRING/TEXT→String`、`BLOB→byte[]`、`TIMESTAMP→Timestamp`、`DATE→LocalDate`；仅 TIME 列非空；主键为 `time + 全部 TAG`，不生成驱动合成的 `pk_constraint="PRIMARY"`；驱动返回的列注释与类型均可进入生成实体。
- **IoTDB 稳定性处理**：修复错误 schema/URL 未选库时驱动回显查询串被当作 schema、驱动无表/无主键/无索引时返回 `null` ResultSet 导致的 NPE；数据库数量超过 50 个时，省略 schema 的合法 URL 选库仍能命中实际数据库清单。

## 元数据错误处理

- **真实失败令构建失败**：主键、主键约束名、外键、被外键关联及索引元数据提取遇到权限、连接、驱动异常时，记为生成错误并令构建失败，不再静默按空集生成缺少 `@Id`、`@OneToMany` 或 `@Index` 的实体。
- **驱动不支持仍可降级**：`SQLFeatureNotSupportedException` 或 SQLState `0A` 类异常按能力缺失处理，告警并按空结果继续；MySQL `DESC` 兜底、Impala `DESCRIBE` 兜底的终态失败不再被吞成告警。
- **失败表不写盘**：单表在元数据提取或生成前校验中新增错误时，跳过该表全部实体/VO 写入并保留既有文件，避免失败运行覆盖原本可用的产物；最终仍统一报告错误。

## 注解与重复生成

- **类级 extra-annotations 按条去重**：一个 `<class-annotation>` 元素内写多条注解时按条拆分去重，后配置同名注解覆盖前配置；旧文件继承注解也不再与配置捆绑元素重复输出。
- **带注释注解的同名去重**：提取注解名时只读取类型标识符，不把折行参数后的注释文本计入名字，修复带注释的旧 `@FirstMark` 无法被后配置覆盖的问题；二次生成结果稳定。

## 类型映射

- **主键构造器 import 补全**：实现类仅保留主键构造器实际引用的 import，并为泛型、数组组件类型（如 `List<BigDecimal>`、`BigDecimal[]`）补齐 import，避免缺 import 导致生成物无法编译。
- **自定义 `jdbc-type` 校验**：接受方言映射目标、`java.sql.Types` 标准常量名及模板特判的 `INT` 别名；未知名称告警并兜底 `Types.OTHER`，避免产物拼出无法解析的 `JdbcTypes.*` 常量。
- **`native-types` 限定匹配不再扩散**：基础类型名（如 `INT`、`VARCHAR`）继续与归一后的类型匹配；带限定符的原始类型名（如 `INT UNSIGNED`）只匹配原始类型相同的列，不再误命中普通有符号 `INT`。长度/小数位限制请使用 `precision`/`scale` 属性。

## 文档

- 更正主键策略说明：多列真实主键的复合主键不自动推导，也不输出显式主键生成策略（按 `@Id` 默认 `assign`）；单真实主键加分区的辅助主键仍按单主键处理。
- 同步 99 个 golden 基线文件的产物版本头为 2.0.9，并更新 README 中的插件版本示例。

## 测试

- 本地维护环境完整 `mvn test`：**296 个用例，0 失败，0 错误**；IoTDB 真库 4 个用例全部执行通过，依赖外部数据库的 10 个用例因当前环境不可达自动跳过（真库用例在库不可达时均自动跳过，并非每次构建都已实测所有方言）。
- 新增回归覆盖：IoTDB 元数据/端到端生成、错误 schema 与 URL 无库回退、超过 50 个数据库的 schema 解析、MySQL/Impala 终态失败进入错误收集、失败表不覆盖既有产物、带注释类级注解去重、泛型/数组主键 import、自定义 `jdbc-type` 与 `INT` 别名、`INT UNSIGNED` 限定匹配边界。
- `mvn -B -DskipTests clean package` 通过，主 jar、sources、javadoc 均正常生成；IoTDB JDBC 驱动仅为 test scope，不进入运行时依赖。

## 升级说明

- 直接升级插件版本为 `2.0.9` 即可，无需修改 quickvo.xml 配置。
- 重新生成后产物头注释版本号变为 2.0.9；如使用自定义 `native-types` 的长度/小数位限定，请改用 `precision`/`scale` 属性。
