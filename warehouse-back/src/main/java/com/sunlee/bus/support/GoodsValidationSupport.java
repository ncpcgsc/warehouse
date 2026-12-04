package com.sunlee.bus.support;

import com.sunlee.bus.service.ICategoryService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.vo.GoodsVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 商品新增/修改的入参校验支撑（v1.8.60 / STRUCT-01）。
 *
 * <p><b>拆分前</b>：{@code GoodsController} 里同时存在两份<b>逐字重复</b>的「产品编码生成 + 去重 +
 * 已删占用校验」代码块（新增、修改各一份），以及一个私有 {@code validateGoodsFields}。
 * 两份重复意味着任何口径调整都要改两处、极易分叉；Controller 也因此承担了本属业务校验的职责。
 *
 * <p><b>为什么校验返回「可读提示」而不是抛异常</b>（保留原设计意图）：
 * 这两个接口自带 {@code catch(Exception) → 统一返回"添加失败/修改失败"}，
 * 若改为在 Service 层抛 {@code BusinessException}，会被吞成不可读的笼统文案。
 * 因此本类沿用「返回可读提示、通过返回 null」的契约，由 Controller 包成
 * {@code ResultObj(ERROR, 提示)}。
 *
 * <p><b>行为零改动</b>：校验顺序、提示文案、编码生成规则与拆分前逐字一致。
 */
@Component
public class GoodsValidationSupport {

    private final IGoodsService goodsService;
    private final ICategoryService categoryService;
    private final IProviderService providerService;

    @Autowired
    public GoodsValidationSupport(IGoodsService goodsService,
                                  ICategoryService categoryService,
                                  IProviderService providerService) {
        this.goodsService = goodsService;
        this.categoryService = categoryService;
        this.providerService = providerService;
    }

    /**
     * 解析产品编码并做唯一性校验；通过时把最终编码写回 {@code vo}。
     *
     * <p>规则：用户输入优先（trim 后非空），未输入则自动生成
     * {@code 产品名称-规格型号-单位}；随后依次校验「编码已存在」与「编码被已删商品占用」。
     *
     * <p>v1.8.5（QA 第三轮 F8）：唯一索引 {@code uk_productcode} 含逻辑删行，已删商品会永久占用编码，
     * 命中时给出可读提示而非撞索引后的裸"添加失败"。
     *
     * @param vo        商品入参（编码会被写回）
     * @param excludeId 排除的商品 ID（新增传 null，修改传自身 ID）
     * @return 校验失败的可读提示；通过时返回 null
     */
    public String resolveAndCheckProductCode(GoodsVo vo, Integer excludeId) {
        String userCode = StringUtils.trimToNull(vo.getProductcode());
        String autoCode = StringUtils.defaultString(vo.getGoodsname())
                + "-" + StringUtils.defaultString(vo.getSize())
                + "-" + StringUtils.defaultString(vo.getGoodspackage());
        String productcode = userCode != null ? userCode : autoCode;
        if (goodsService.isProductCodeExists(productcode, excludeId)) {
            return "商品编码已存在：" + productcode + "，请更换后再保存";
        }
        if (goodsService.isProductCodeOccupiedByDeleted(productcode)) {
            return "该编码已被已删除的商品占用（删除商品仍保留编码唯一性），请更换编码或先恢复原商品";
        }
        vo.setProductcode(productcode);
        return null;
    }

    /**
     * 商品关键字段校验（新增/修改共用）。
     *
     * <ul>
     *   <li>名称为空 → 列表/单据/报表到处显示空白行（实测可落库）；</li>
     *   <li>价格为负 → 库存金额与盈利分析反向失真（实测可落库）；</li>
     *   <li>分类/供应商指向不存在的记录 → 单据/报表对应列为空（无外键约束，只能靠代码拦截）。</li>
     * </ul>
     *
     * @return 校验失败的可读提示；通过时返回 null
     */
    public String validateFields(GoodsVo vo) {
        if (StringUtils.isBlank(vo.getGoodsname())) {
            return "商品名称不能为空";
        }
        if (vo.getPrice() == null) {
            return "商品价格不能为空";
        }
        if (vo.getPrice().signum() < 0) {
            return "商品价格不能为负数";
        }
        if (vo.getCategoryid() != null && categoryService.getById(vo.getCategoryid()) == null) {
            return "商品分类不存在，请重新选择";
        }
        if (vo.getProviderid() != null && providerService.getById(vo.getProviderid()) == null) {
            return "供应商不存在，请重新选择";
        }
        return null;
    }
}
