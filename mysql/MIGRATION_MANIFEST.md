# 迁移脚本登记表（v1.8.82 / P2-6）

> 本表是 `mysql/` 目录全部 SQL 脚本的**唯一登记清单**，由 `tools/verify_migrations.py`（只读校验器）强制校验。
> 目的：给 47 个手工 SQL 补上「版本追踪 + 防漏执行」层——新增/删除脚本必须同步登记，
> 且每个脚本建出的结构必须能在新装路径（`warehouse.sql` 基线 + `init_migrations.sql` 聚合增量）里找到，
> 否则新环境搭建会漏执行。校验器**只读**，不改脚本、不连现场库、不动 schema。

## 一、新装路径的两个枢纽文件（必须存在）

| 文件 | 角色 | 说明 |
|---|---|---|
| `warehouse.sql` | 空库基线 | 全新安装首先灌入，含 33 表基础结构 |
| `init_migrations.sql` | 聚合增量 | 基线之后灌入，把历史脚本的结构/权限等价重写为幂等 DDL |

脚本「新装覆盖」列的含义：
- **是** = 脚本名在 `init_migrations.sql` 中被显式引用（校验器按文件名字面匹配）。
- **等价写入** = 脚本名未在 init 出现，但其建出的表/列/索引/约束已等价写进基线或 init（校验器按 DDL 对象名在新装路径文本中核对存在性，见校验规则 R2）。
- **枢纽** = 上表两个文件自身，不适用覆盖判定。

## 二、一次性 / 增量脚本登记（45 个）

| 文件 | 版本 | 性质 | 新装覆盖 |
|---|---|---|---|
| archive_stock_flow.sql | - | 运维/归档 | 等价写入 |
| backfill_goods_location_2026.sql | - | 数据修复 | 等价写入 |
| cleanup_dirty_data.sql | - | 数据修复 | 等价写入 |
| data_recovery_menu.sql | - | 数据修复 | 等价写入 |
| update_decimal_price.sql | - | 结构 | 等价写入 |
| update_feature.sql | - | 结构 | 等价写入 |
| update_indices.sql | - | 结构 | 等价写入 |
| update_p0_money_decimal.sql | - | 结构 | 等价写入 |
| update_productcode_unique.sql | - | 结构 | 等价写入 |
| update_rbac_core.sql | - | 权限/菜单 | 等价写入 |
| update_rbac_view_codes.sql | - | 权限/菜单 | 等价写入 |
| update_requisition.sql | - | 结构 | 等价写入 |
| update_sales_to_outbound.sql | - | 权限/菜单 | 等价写入 |
| update_transfer_stocktaking.sql | - | 结构 | 等价写入 |
| update_v147_perms.sql | v147 | 权限/菜单 | 等价写入 |
| update_v147_stock_ledger.sql | v147 | 结构 | 等价写入 |
| update_v148_stock_dept.sql | v148 | 结构 | 是 |
| update_v151_unified_idx.sql | v151 | 结构 | 是 |
| update_v152_log_idx.sql | v152 | 结构 | 是 |
| update_v154_number_decimal.sql | v154 | 结构 | 是 |
| update_v155_number_decimal4.sql | v155 | 结构 | 是 |
| update_v156_money_decimal4.sql | v156 | 结构 | 等价写入 |
| update_v157_amount_decimal3.sql | v157 | 结构 | 等价写入 |
| update_v158_amount_decimal2.sql | v158 | 结构 | 是 |
| update_v161_monthly_stocktake.sql | v161 | 结构 | 是 |
| update_v170_stock_batch.sql | v170 | 结构 | 是 |
| update_v173_docno.sql | v173 | 结构 | 等价写入 |
| update_v173_stock_watermark.sql | v173 | 结构 | 等价写入 |
| update_v175_fifo_batch_backfill.sql | v175 | 数据修复 | 等价写入 |
| update_v175_perf_idx.sql | v175 | 结构 | 等价写入 |
| update_v176_remove_fifo.sql | v176 | 数据 | 是 |
| update_v1810_sales_batchno.sql | v1810 | 结构 | 等价写入 |
| update_v181_price_decimal6.sql | v181 | 结构 | 等价写入 |
| update_v1821_month_end_snapshot.sql | v1821 | 数据 | 是 |
| update_v1823_excel_backup_import.sql | v1823 | 数据 | 等价写入 |
| update_v1824_data_purge_page.sql | v1824 | 数据 | 等价写入 |
| update_v1829_category_rbac.sql | v1829 | 权限/菜单 | 等价写入 |
| update_v182_monthly_inout.sql | v182 | 结构 | 是 |
| update_v1833_month_field.sql | v1833 | 结构 | 等价写入 |
| update_v1834_goods_del_avail_idx.sql | v1834 | 结构 | 等价写入 |
| update_v183_monthly_entered.sql | v183 | 结构 | 是 |
| update_v184_batch.sql | v184 | 结构 | 是 |
| update_v1866_ledger_rebuild.sql | v1866 | 结构+数据 | 是 |
| update_v186_remove_monthly_stocktake.sql | v186 | 数据 | 是 |
| update_v189_inport_batchno.sql | v189 | 结构 | 等价写入 |

> 注：`v1810` = v1.8.10、`v1821` = v1.8.21、`v1866` = v1.8.66（扁平编码：主版本+次版本+补丁号去点拼接）。

## 三、校验规则（verify_migrations.py 实现）

| 规则 | 检查内容 | 失败含义 |
|---|---|---|
| **R0** | `warehouse.sql` / `init_migrations.sql` / 本清单三者存在 | 枢纽或清单缺失 |
| **R1** | 磁盘 `*.sql` 集合 == 登记集合（双向差集） | 漏登记新脚本 / 登记了已删除脚本 |
| **R2** | 每个脚本的 DDL 对象（表名/列名/索引名/约束名）能在新装路径文本中找到 | 新环境会漏建该结构（防漏执行核心） |
| **R3** | 「是」标记的脚本名确实出现在 `init_migrations.sql` | 覆盖标记造假 |
| **R4** | 版本号扁平编码合法（`v` + 3~4 位数字），且同一版本可有多个脚本但不重复登记同一文件 | 版本登记错误/重复行 |
| **R5** | 每个脚本非空、以 SQL 注释或语句开头（非空壳） | 空脚本占位 |

### 与 schema_diff.py 的分工

- 本校验器（**静态文本层**）：保证「脚本都登记了 + 结构意图都沉淀到新装路径」，不需要数据库。
- `schema_diff.py`（**运行实例层**）：灌入新装路径后与现场库逐表/逐列/逐索引比对，需要 DB。
- 两层互补，都不能省：静态层防「忘记登记/忘记合并」，实例层防「合并写法有错」。

## 四、变更流程（新增/修改迁移脚本时）

1. 在 `mysql/` 新增或改动 SQL 后，**必须**同步更新本表（文件名、版本、性质、新装覆盖）。
2. 若脚本建了新表/列/索引，**必须**把等价 DDL 写进 `init_migrations.sql`（或基线），否则 R2 会 FAIL。
3. 运行 `python tools/verify_migrations.py`，全部 PASS 才允许打包。
4. 新装路径变更后，另跑 `python tools/schema_diff.py --build-fresh`（需 `DB_PASSWORD`）确认实例层一致。
