-- ============================================
-- 清理由缺 @RequestBody 注解失败留下的脏数据
-- ============================================

-- 1. 预览脏数据
SELECT id, goodsname, size, productcode, providerid, categoryid
FROM bus_goods
WHERE productcode = '--' OR goodsname IS NULL OR size IS NULL;

-- 2. 软删除无效商品（推荐先在系统里核对再执行）
UPDATE bus_goods
SET isdelete = 1
WHERE productcode = '--' OR (goodsname IS NULL AND productcode IS NOT NULL AND productcode = '');

-- 3. 验证
SELECT COUNT(*) AS dirty_count FROM bus_goods WHERE productcode = '--' AND isdelete = 0;