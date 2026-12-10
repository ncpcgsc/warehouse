package com.sunlee.bus.support;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 覆盖导入的「单据/主数据写入块」（v1.8.74 / P1-2 从
 * {@link com.sunlee.bus.service.impl.ExcelImportService} 平移）。
 *
 * <p>职责：把已解析的行数据构造为实体并批量落库，以及主数据 ID 映射查找。
 * 本类<b>不开启事务</b>：所有方法由 ExcelImportService 的编程式事务内联调用，
 * saveBatch 加入调用方事务，回滚语义与拆分前完全一致。
 *
 * <p>边界：不触碰库存唯一写入口、不调用净额重算、不生成快照、
 * 不做表名拼接；表名白名单与清库逻辑仍留在 ExcelImportService。
 */
@Component
public class ImportWriteSupport {

    @Autowired
    private IProviderService providerService;
    @Autowired
    private ICustomerService customerService;
    @Autowired
    private IGoodsService goodsService;
    @Autowired
    private IInportService inportService;
    @Autowired
    private IOutboundService outboundService;
    @Autowired
    private ExcelImportParseSupport parseSupport;

    public int writeProviders(List<Map<String, Object>> rows) {
        Map<String, Provider> byName = new LinkedHashMap<>();
        for (Map<String, Object> rec : rows) {
            String name = parseSupport.str(rec, "供应商名称", "供应商信息");
            if (name.isEmpty() || byName.containsKey(name)) continue;
            Provider p = new Provider();
            p.setProvidername(name);
            p.setConnectionperson(parseSupport.str(rec, "联系人", "供应商信息"));
            p.setPhone(parseSupport.str(rec, "联系电话", "供应商信息"));
            p.setAddress(parseSupport.str(rec, "地址", "供应商信息"));
            p.setAvailable(1);
            byName.put(name, p);
        }
        providerService.saveBatch(new ArrayList<>(byName.values()), 1000);
        return byName.size();
    }

    public int writeCustomers(List<Map<String, Object>> rows) {
        Map<String, Customer> byName = new LinkedHashMap<>();
        for (Map<String, Object> rec : rows) {
            String name = parseSupport.str(rec, "车间部门", "部门信息");
            if (name.isEmpty() || byName.containsKey(name)) continue;
            Customer c = new Customer();
            c.setCustomername(name);
            c.setConnectionperson(parseSupport.str(rec, "联系人", "部门信息"));
            c.setPhone(parseSupport.str(rec, "联系电话", "部门信息"));
            c.setAddress(parseSupport.str(rec, "地址", "部门信息"));
            c.setAvailable(1);
            byName.put(name, c);
        }
        customerService.saveBatch(new ArrayList<>(byName.values()), 1000);
        return byName.size();
    }

    public int writeGoods(List<Map<String, Object>> rows) {
        Map<String, Goods> byCode = new LinkedHashMap<>();
        for (Map<String, Object> rec : rows) {
            String code = parseSupport.str(rec, "产品编码", "产品信息");
            if (code.isEmpty() || byCode.containsKey(code)) continue;
            Goods g = new Goods();
            g.setProductcode(code);
            g.setGoodsname(parseSupport.str(rec, "产品名称", "产品信息"));
            g.setSize(parseSupport.str(rec, "规格型号", "产品信息"));
            g.setGoodspackage(parseSupport.str(rec, "单位", "产品信息"));
            g.setStocklocation(parseSupport.str(rec, "存放位置", "产品信息"));
            g.setDangernum(parseSupport.intVal(rec, "最低库存", "产品信息"));
            g.setNumber(java.math.BigDecimal.ZERO);
            g.setAvailable(1);
            g.setIsdelete(0);
            byCode.put(code, g);
        }
        goodsService.saveBatch(new ArrayList<>(byCode.values()), 1000);
        return byCode.size();
    }

    public int writeInports(List<Map<String, Object>> rows, Map<String, Integer> providerIdByName,
                            Map<String, Integer> goodsIdByCode) {
        List<Inport> list = new ArrayList<>(rows.size());
        Map<String, Integer> seenNo = new LinkedHashMap<>();
        for (Map<String, Object> rec : rows) {
            Inport in = new Inport();
            String no = parseSupport.bizNo(rec, "入库单号", "入库明细");
            parseSupport.ensureBizNoUnique(seenNo, no, rec, "入库单号", "入库明细");
            in.setId(no);
            Date inporttime = parseSupport.dateVal(rec, "入库日期", "入库明细");
            in.setInporttime(inporttime);
            String providerName = parseSupport.str(rec, "供应商", "入库明细");
            String month = BizMonthUtils.resolveInportMonth(
                    parseSupport.str(rec, "月份", "入库明细"), inporttime, providerName);
            if (month == null) {
                throw new BusinessException("工作表「入库明细」第 " + rec.get("__row") + " 行"
                        + parseSupport.where(rec, "入库明细") + "月份不合法（应为 yyyyMM，如 202604）");
            }
            in.setMonth(month);
            // v1.8.77：Excel 覆盖导入是唯一绕过 InportServiceImpl.saveInternal 期初守卫的
            // 写入路径（save/saveMultiGoodsBatch/按月份导入都汇聚到 saveInternal）。
            // 本路径用 saveBatch 直接落库，若此处不落 paytype，期初单的 paytype 会保持 null：
            // 报表期初行 queryOpeningAmount 按 paytype='期初' 取数 → 显示 0，
            // 月度入库汇总按 IFNULL(paytype,'')<>'期初' 排除失败 → 期初金额被误计入首个自然月。
            // 判定直接复用已解析的 month（resolveInportMonth 内部按供应商名判期初），
            // 与 saveInternal 的口径同源，且不再重复解析供应商名，杜绝两处判定漂移。
            if (BizMonthUtils.isOpeningMonth(month)) {
                in.setPaytype(com.sunlee.sys.common.PayTypeConst.OPENING);
            }
            in.setOperateperson(parseSupport.str(rec, "仓管", "入库明细"));
            in.setNumber(parseSupport.decimalVal(rec, "数量", "入库明细", true));
            in.setInportprice(parseSupport.decimalVal(rec, "单价", "入库明细", false));
            in.setProviderid(lookupOrNull(providerIdByName, providerName));
            in.setGoodsid(lookup(goodsIdByCode, parseSupport.str(rec, "产品编码", "入库明细"),
                    "产品编码", "入库明细", rec));
            in.setIsdelete(0);
            list.add(in);
        }
        inportService.saveBatch(list, 1000);
        return list.size();
    }

    public int writeSales(List<Map<String, Object>> rows, Map<String, Integer> customerIdByName,
                          Map<String, Integer> goodsIdByCode) {
        List<Outbound> list = new ArrayList<>(rows.size());
        Map<String, Integer> seenNo = new LinkedHashMap<>();
        for (Map<String, Object> rec : rows) {
            Outbound s = new Outbound();
            String no = parseSupport.bizNo(rec, "出库单号", "出库明细");
            parseSupport.ensureBizNoUnique(seenNo, no, rec, "出库单号", "出库明细");
            s.setId(no);
            Date salestime = parseSupport.dateVal(rec, "出库日期", "出库明细");
            s.setSalestime(salestime);
            String month = BizMonthUtils.resolve(parseSupport.str(rec, "月份", "出库明细"), salestime);
            if (month == null) {
                throw new BusinessException("工作表「出库明细」第 " + rec.get("__row") + " 行"
                        + parseSupport.where(rec, "出库明细") + "月份不合法（应为 yyyyMM，如 202604）");
            }
            s.setMonth(month);
            s.setOperateperson(parseSupport.str(rec, "仓管", "出库明细"));
            s.setNumber(parseSupport.decimalVal(rec, "数量", "出库明细", true));
            s.setSaleprice(parseSupport.decimalVal(rec, "单价", "出库明细", false));
            Integer dept = lookupOrNull(customerIdByName, parseSupport.str(rec, "车间部门", "出库明细"));
            s.setCustomerid(dept);
            s.setDeptid(null);
            s.setGoodsid(lookup(goodsIdByCode, parseSupport.str(rec, "产品编码", "出库明细"),
                    "产品编码", "出库明细", rec));
            s.setIsdelete(0);
            list.add(s);
        }
        outboundService.saveBatch(list, 1000);
        return list.size();
    }

    private Integer lookup(Map<String, Integer> idMap, String key, String keyName, String sheet,
                           Map<String, Object> rec) {
        if (key.isEmpty()) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row") + " 行"
                    + parseSupport.where(rec, sheet) + "「" + keyName + "」为空");
        }
        Integer id = idMap.get(key);
        if (id == null) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row") + " 行根据「" + keyName
                    + "=" + key + "」未找到对应主数据，请先在对应工作表补登记后再导入");
        }
        return id;
    }

    private Integer lookupOrNull(Map<String, Integer> idMap, String key) {
        return key.isEmpty() ? null : idMap.get(key);
    }
}
